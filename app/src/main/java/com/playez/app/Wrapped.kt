package com.playez.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Anota lo que se escucha, agrupado por dia:
 * { "2026-12-16": { "h": [24 horas en segundos], "c": { url: {t, a, s, p, n} }, "f": { idFavorito: veces } } }
 * s = segundos, p = veces, n = segundos de madrugada (00:00 a 05:59)
 */
class Estadisticas(context: Context) {
    private val archivo = File(context.filesDir, "wrapped.json")
    val datos: JSONObject = try {
        JSONObject(archivo.readText())
    } catch (e: Exception) {
        JSONObject()
    }

    private var clave = ""
    private var ultimaPos = -1.0
    private var ultimoReloj = 0L
    private var oido = 0.0
    private var contada = false
    private var favorito = 0L
    private var sucio = false
    private var ultimoGuardado = 0L

    /** Se llama cerca de una vez por segundo. Solo suma si el audio avanzo de verdad. */
    fun tic(
        url: String, titulo: String, artista: String, pos: Double, largo: Double,
        sonando: Boolean, idFavorito: Long
    ) {
        val ahora = SystemClock.elapsedRealtime()
        if (url != clave || idFavorito != favorito) {
            clave = url
            favorito = idFavorito
            ultimaPos = -1.0
            oido = 0.0
            contada = false
        }
        val antes = ultimaPos
        val transcurrido = (ahora - ultimoReloj) / 1000.0
        ultimaPos = pos
        ultimoReloj = ahora
        if (!sonando || antes < 0 || titulo.isEmpty()) return
        val avance = pos - antes
        // Volvio atras despues de haber contado: es otra vuelta (bucle)
        if (avance < -3 && contada) {
            oido = 0.0
            contada = false
        }
        if (avance <= 0 || avance > transcurrido + 1.5) return

        val cal = Calendar.getInstance()
        val hora = cal.get(Calendar.HOUR_OF_DAY)
        val dia = dia(cal)
        val d = datos.optJSONObject(dia) ?: JSONObject().also { datos.put(dia, it) }
        val horas = d.optJSONArray("h") ?: JSONArray().also { a ->
            repeat(24) { a.put(0.0) }
            d.put("h", a)
        }
        horas.put(hora, horas.optDouble(hora, 0.0) + avance)
        val canciones = d.optJSONObject("c") ?: JSONObject().also { d.put("c", it) }
        val c = canciones.optJSONObject(url) ?: JSONObject().also { canciones.put(url, it) }
        c.put("t", titulo)
        if (artista.isNotBlank()) c.put("a", artista)
        c.put("s", c.optDouble("s", 0.0) + avance)
        if (hora < 6) c.put("n", c.optDouble("n", 0.0) + avance)

        oido += avance
        val meta = if (largo > 0) minOf(30.0, largo * 0.8) else 30.0
        if (!contada && oido >= meta) {
            contada = true
            c.put("p", c.optInt("p") + 1)
            if (idFavorito != 0L) {
                val f = d.optJSONObject("f") ?: JSONObject().also { d.put("f", it) }
                f.put(idFavorito.toString(), f.optInt(idFavorito.toString()) + 1)
            }
        }
        sucio = true
        if (ahora - ultimoGuardado > 15000) guardar()
    }

    fun guardar() {
        if (!sucio) return
        try {
            val temporal = File(archivo.path + ".tmp")
            temporal.writeText(datos.toString())
            if (temporal.renameTo(archivo)) sucio = false
            ultimoGuardado = SystemClock.elapsedRealtime()
        } catch (e: Exception) {
        }
    }

    companion object {
        fun dia(cal: Calendar): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }
}

/** 24 barritas, una por hora del dia; crecen al aparecer y la hora pico va en blanco. */
@SuppressLint("ViewConstructor")
private class GraficaHoras(context: Context, private val horas: DoubleArray) : View(context) {
    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
    private var crecimiento = 0f
    private val animador = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 900
        startDelay = 250
        interpolator = DecelerateInterpolator()
        addUpdateListener {
            crecimiento = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animador.start()
    }

    override fun onDetachedFromWindow() {
        animador.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val maximo = horas.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val pico = horas.indices.maxByOrNull { horas[it] } ?: 0
        val paso = width / 24f
        val base = height - 18 * d
        horas.forEachIndexed { i, s ->
            val alto = maxOf(4 * d, ((base - 4 * d) * (s / maximo)).toFloat() * crecimiento)
            pincel.color = Color.parseColor(if (i == pico) "#EEEEE6" else if (s > 0) "#22E05A" else "#2A2A2E")
            val x = i * paso + paso * 0.18f
            canvas.drawRoundRect(RectF(x, base - alto, x + paso * 0.64f, base), 4 * d, 4 * d, pincel)
        }
        pincel.color = Color.parseColor("#6B6B6E")
        pincel.textSize = 10 * d
        pincel.typeface = Typeface.MONOSPACE
        listOf(0, 6, 12, 18).forEach { canvas.drawText("%02d".format(it), it * paso, height - 3 * d, pincel) }
    }
}

/** Dibuja el resumen dentro del contenedor que le pasen. */
class Wrapped(
    private val ctx: Context,
    private val est: Estadisticas,
    private val miniatura: (String, ImageView) -> Unit,
    private val titulo: (String, String) -> String,
    private val partes: () -> Map<Long, String>,
    private val alTocar: (String) -> Unit
) {
    private val verde = Color.parseColor("#22E05A")
    private val blanco = Color.parseColor("#EEEEE6")
    private val gris = Color.parseColor("#8A8A8E")
    private val superficie = Color.parseColor("#1A1A1D")
    private val fondo = Color.parseColor("#0B0B0D")
    private val negrita = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private var periodo = 1 // 0 = semana, 1 = mes, 2 = siempre

    private class Cancion(val url: String) {
        var titulo = ""
        var artista = ""
        var segundos = 0.0
        var veces = 0
        var noche = 0.0
    }

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private fun texto(t: String, tam: Float, color: Int, fuerte: Boolean = false) = TextView(ctx).apply {
        text = t
        textSize = tam
        setTextColor(color)
        typeface = if (fuerte) negrita else Typeface.MONOSPACE
    }

    private fun caja(vararg colores: Int) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = if (colores.size > 1)
            GradientDrawable(GradientDrawable.Orientation.TL_BR, colores).apply { cornerRadius = dp(18).toFloat() }
        else GradientDrawable().apply {
            setColor(colores[0])
            cornerRadius = dp(18).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun imagen(url: String, lado: Int) = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setImageResource(R.mipmap.ic_launcher)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(10).toFloat())
            }
        }
        layoutParams = LinearLayout.LayoutParams(dp(lado), dp(lado))
        miniatura(url, this)
    }

    private fun duracion(s: Double): String {
        val min = (s / 60).toInt()
        return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
    }

    private fun veces(n: Int) = if (n == 1) "1 vez" else "$n veces"

    fun mostrar(destino: LinearLayout) {
        destino.removeAllViews()
        destino.addView(selector(destino))

        val desde = if (periodo == 2) "" else Estadisticas.dia(Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, if (periodo == 0) -6 else -29)
        })
        val canciones = mutableMapOf<String, Cancion>()
        val horas = DoubleArray(24)
        val favs = mutableMapOf<Long, Int>()
        for (dia in est.datos.keys()) {
            if (dia < desde) continue
            val d = est.datos.optJSONObject(dia) ?: continue
            d.optJSONArray("h")?.let { a -> for (i in 0 until 24) horas[i] += a.optDouble(i, 0.0) }
            d.optJSONObject("c")?.let { cs ->
                for (url in cs.keys()) {
                    val o = cs.getJSONObject(url)
                    val c = canciones.getOrPut(url) { Cancion(url) }
                    c.titulo = o.optString("t", c.titulo)
                    c.artista = o.optString("a", c.artista)
                    c.segundos += o.optDouble("s", 0.0)
                    c.veces += o.optInt("p")
                    c.noche += o.optDouble("n", 0.0)
                }
            }
            d.optJSONObject("f")?.let { fs ->
                for (id in fs.keys()) {
                    val k = id.toLongOrNull() ?: continue
                    favs[k] = (favs[k] ?: 0) + fs.optInt(id)
                }
            }
        }

        val total = canciones.values.sumOf { it.segundos }
        if (total < 1) {
            destino.addView(caja(superficie).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(texto("🎧", 44f, blanco))
                addView(texto("Tu Wrapped empieza hoy", 16f, blanco, true))
                addView(texto("Pon algo de musica y vuelve en un rato", 12f, gris).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(6), 0, 0)
                })
            })
            animar(destino)
            return
        }

        // Tiempo total, contando hacia arriba
        destino.addView(caja(Color.parseColor("#22E05A"), Color.parseColor("#0E8F6A")).apply {
            addView(texto("ESCUCHASTE", 11f, fondo, true))
            val numero = texto(duracion(total), 32f, fondo, true)
            addView(numero)
            val n = canciones.size
            addView(texto(if (n == 1) "de 1 cancion" else "de $n canciones distintas", 12f, fondo))
            ValueAnimator.ofFloat(0f, total.toFloat()).apply {
                duration = 1100
                interpolator = DecelerateInterpolator()
                addUpdateListener { numero.text = duracion((it.animatedValue as Float).toDouble()) }
                start()
            }
        })

        val top = canciones.values
            .sortedWith(compareByDescending<Cancion> { it.veces }.thenByDescending { it.segundos })
            .take(5)
        destino.addView(caja(superficie).apply {
            addView(texto("LO QUE MAS PUSISTE", 11f, verde, true))
            val mayor = top.maxOf { it.segundos }
            top.forEachIndexed { i, c ->
                addView(fila(i + 1, c, (c.segundos / mayor).toFloat()))
            }
        })

        canciones.values.filter { it.artista.isNotBlank() }
            .groupBy { it.artista }
            .maxByOrNull { g -> g.value.sumOf { it.segundos } }
            ?.let { g ->
                destino.addView(caja(superficie).apply {
                    addView(texto("TU ARTISTA", 11f, verde, true))
                    addView(texto(g.key, 22f, blanco, true).apply { setPadding(0, dp(6), 0, dp(2)) })
                    addView(texto(duracion(g.value.sumOf { it.segundos }) + " juntos", 12f, gris))
                })
            }

        val nombres = partes()
        favs.filterKeys { it in nombres }.maxByOrNull { it.value }?.let { f ->
            destino.addView(caja(Color.parseColor("#7A1F3D"), Color.parseColor("#2A0E18")).apply {
                addView(texto("♥ TU PARTE FAVORITA", 11f, Color.parseColor("#FF8FB1"), true))
                addView(texto(nombres.getValue(f.key), 15f, blanco, true).apply { setPadding(0, dp(8), 0, dp(4)) })
                addView(texto(veces(f.value), 12f, Color.parseColor("#FF8FB1")))
            })
        }

        val madrugada = canciones.values.filter { it.noche >= 30 }.maxByOrNull { it.noche }
        destino.addView(caja(Color.parseColor("#3B2A7A"), Color.parseColor("#0F0B24")).apply {
            val lila = Color.parseColor("#B9A8FF")
            addView(texto("🌙 TU CANCION DE LAS 3 AM", 11f, lila, true))
            if (madrugada == null) {
                addView(texto("Todavia te portas bien y duermes temprano", 13f, blanco).apply {
                    setPadding(0, dp(8), 0, 0)
                })
            } else {
                addView(LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(12), 0, 0)
                    addView(imagen(madrugada.url, 64))
                    addView(LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), 0, 0, 0)
                        addView(texto(titulo(madrugada.url, madrugada.titulo), 14f, blanco, true).apply {
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        addView(texto(duracion(madrugada.noche) + " de desvelo", 11f, lila))
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                })
                setOnClickListener { alTocar(madrugada.url) }
            }
        })

        val pico = horas.indices.maxByOrNull { horas[it] } ?: 0
        destino.addView(caja(superficie).apply {
            addView(texto("A QUE HORA ESCUCHAS", 11f, verde, true))
            val tipo = when (pico) {
                in 0..5 -> "Eres un buho"
                in 6..11 -> "Eres de mananas"
                in 12..18 -> "Eres de tardes"
                else -> "Eres de noches"
            }
            addView(texto(tipo, 20f, blanco, true).apply { setPadding(0, dp(6), 0, dp(2)) })
            addView(texto("Tu hora pico: %02d:00".format(pico), 12f, gris))
            addView(GraficaHoras(ctx, horas), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(110)
            ).apply { topMargin = dp(12) })
        })

        animar(destino)
    }

    private fun fila(puesto: Int, c: Cancion, parte: Float) = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(12), 0, 0)
        setOnClickListener { alTocar(c.url) }
        addView(texto("$puesto", if (puesto == 1) 26f else 18f, if (puesto == 1) verde else gris, true),
            LinearLayout.LayoutParams(dp(28), LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(imagen(c.url, if (puesto == 1) 60 else 46))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(texto(titulo(c.url, c.titulo), 13f, blanco, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(texto(if (c.veces > 0) veces(c.veces) + " · " + duracion(c.segundos) else duracion(c.segundos), 11f, gris))
            addView(View(ctx).apply {
                background = GradientDrawable().apply {
                    setColor(verde)
                    cornerRadius = dp(3).toFloat()
                }
                pivotX = 0f
                scaleX = 0f
                animate().scaleX(maxOf(0.04f, parte)).setStartDelay(250L + puesto * 90).setDuration(700)
                    .setInterpolator(DecelerateInterpolator()).start()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(6) })
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun selector(destino: LinearLayout) = LinearLayout(ctx).apply {
        setPadding(dp(4), dp(4), dp(4), dp(4))
        background = GradientDrawable().apply {
            setColor(superficie)
            cornerRadius = dp(22).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
        listOf("Semana", "Mes", "Siempre").forEachIndexed { i, nombre ->
            addView(texto(nombre, 13f, if (i == periodo) fondo else gris, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(9), 0, dp(9))
                if (i == periodo) background = GradientDrawable().apply {
                    setColor(verde)
                    cornerRadius = dp(18).toFloat()
                }
                setOnClickListener {
                    periodo = i
                    mostrar(destino)
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    // Las tarjetas entran una detras de otra
    private fun animar(destino: LinearLayout) {
        for (i in 1 until destino.childCount) {
            val v = destino.getChildAt(i)
            v.alpha = 0f
            v.translationY = dp(28).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay((i - 1) * 90L).setDuration(450)
                .setInterpolator(DecelerateInterpolator()).start()
        }
    }
}
