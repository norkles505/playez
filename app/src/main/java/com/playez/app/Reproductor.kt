package com.playez.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Random

private val FONDO = Color.parseColor("#0B0B0D")
private val SUPERFICIE = Color.parseColor("#1A1A1D")
private val VERDE = Color.parseColor("#22E05A")
private val BLANCO = Color.parseColor("#EEEEE6")
private val GRIS = Color.parseColor("#6B6B6E")
private val NEON = Color.parseColor("#B45CFF")
private val NEON_APAGADO = Color.parseColor("#5B2A86")

// Iconos del reproductor dibujados a mano sobre una cuadricula de 24x24
@SuppressLint("ViewConstructor")
class IconoView(context: Context, tipo: Tipo, color: Int) : View(context) {
    enum class Tipo { ANTERIOR, SIGUIENTE, PLAY, PAUSA, BUCLE, BUCLE_UNA, ALEATORIO }

    var color: Int = color
        set(value) {
            field = value
            invalidate()
        }

    var tipo: Tipo = tipo
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val lado = minOf(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom)
        canvas.save()
        canvas.translate((width - lado) / 2f, (height - lado) / 2f)
        canvas.scale(lado / 24f, lado / 24f)
        pincel.color = color
        pincel.style = Paint.Style.FILL
        val p = Path()
        fun triangulo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
            p.moveTo(x1, y1)
            p.lineTo(x2, y2)
            p.lineTo(x3, y3)
            p.close()
        }
        when (tipo) {
            Tipo.PLAY -> triangulo(7f, 4f, 20f, 12f, 7f, 20f)
            Tipo.PAUSA -> {
                p.addRect(6f, 4f, 10f, 20f, Path.Direction.CW)
                p.addRect(14f, 4f, 18f, 20f, Path.Direction.CW)
            }
            Tipo.ANTERIOR -> {
                p.addRect(5f, 5f, 8f, 19f, Path.Direction.CW)
                triangulo(19f, 5f, 8f, 12f, 19f, 19f)
            }
            Tipo.SIGUIENTE -> {
                triangulo(5f, 5f, 16f, 12f, 5f, 19f)
                p.addRect(16f, 5f, 19f, 19f, Path.Direction.CW)
            }
            // Dos flechas que dan la vuelta; con un "1" en el medio para repetir una sola
            Tipo.BUCLE, Tipo.BUCLE_UNA -> {
                pincel.style = Paint.Style.STROKE
                pincel.strokeWidth = 2f
                val flechas = Path().apply {
                    moveTo(4f, 12f)
                    lineTo(4f, 10f)
                    quadTo(4f, 6f, 8f, 6f)
                    lineTo(19f, 6f)
                    moveTo(20f, 12f)
                    lineTo(20f, 14f)
                    quadTo(20f, 18f, 16f, 18f)
                    lineTo(5f, 18f)
                }
                canvas.drawPath(flechas, pincel)
                pincel.style = Paint.Style.FILL
                triangulo(17f, 2.5f, 22f, 6f, 17f, 9.5f)
                triangulo(7f, 14.5f, 2f, 18f, 7f, 21.5f)
                if (tipo == Tipo.BUCLE_UNA) {
                    pincel.textSize = 8f
                    pincel.textAlign = Paint.Align.CENTER
                    pincel.typeface = Typeface.DEFAULT_BOLD
                    canvas.drawText("1", 12f, 15f, pincel)
                }
            }
            // Dos flechas que se cruzan
            Tipo.ALEATORIO -> {
                pincel.style = Paint.Style.STROKE
                pincel.strokeWidth = 2f
                val lineas = Path().apply {
                    moveTo(3f, 6f)
                    lineTo(7f, 6f)
                    lineTo(15f, 18f)
                    lineTo(18f, 18f)
                    moveTo(3f, 18f)
                    lineTo(7f, 18f)
                    lineTo(15f, 6f)
                    lineTo(18f, 6f)
                }
                canvas.drawPath(lineas, pincel)
                pincel.style = Paint.Style.FILL
                triangulo(17f, 2.5f, 22f, 6f, 17f, 9.5f)
                triangulo(17f, 14.5f, 22f, 18f, 17f, 21.5f)
            }
        }
        canvas.drawPath(p, pincel)
        canvas.restore()
    }
}

// Onda decorativa: la parte ya escuchada se pinta en verde. Se puede tocar o arrastrar.
class OndaView(context: Context) : View(context) {
    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
    private var alturas = generar(0)

    // Tramos favoritos, en fracciones de 0 a 1
    var partes: List<Pair<Float, Float>> = emptyList()
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var progreso = 0f
    // true cuando la barra entera es tu parte (se reproduce desde el corazon)
    var soloParte = false
    private var animador: ValueAnimator? = null
    private var ignorarHasta = 0L
    var arrastrando = false
        private set
    var alArrastrar: ((Float) -> Unit)? = null
    var alElegir: ((Float) -> Unit)? = null

    private fun generar(semilla: Int): FloatArray {
        val azar = Random(semilla.toLong())
        return FloatArray(48) { 0.2f + azar.nextFloat() * 0.8f }
    }

    private fun fijar(valor: Float) {
        progreso = valor.coerceIn(0f, 1f)
        invalidate()
    }

    fun cambiarForma(semilla: Int) {
        animador?.cancel()
        ignorarHasta = 0L
        arrastrando = false
        alturas = generar(semilla)
        fijar(0f)
    }

    // Desliza el verde hasta la nueva posicion en vez de saltar
    fun mover(nuevo: Float, total: Double) {
        // Mientras se arrastra (y un instante despues) manda el dedo
        if (arrastrando || SystemClock.uptimeMillis() < ignorarHasta) return
        animador?.cancel()
        val avance = (nuevo - progreso) * total
        // Retrocesos y saltos grandes se aplican de golpe
        if (avance <= 0 || avance > 1.5) {
            fijar(nuevo)
            return
        }
        animador = ValueAnimator.ofFloat(progreso, nuevo).apply {
            duration = 500
            interpolator = LinearInterpolator()
            addUpdateListener { fijar(it.animatedValue as Float) }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        // Primero todas las barras apagadas y encima las verdes, cortadas donde va la cancion
        dibujarBarras(canvas, SUPERFICIE)
        // Partes favoritas: verde apagado, y se encienden cuando la cancion llega ahi
        partes.forEach { (a, b) ->
            canvas.save()
            canvas.clipRect(width * a, 0f, width * b, height.toFloat())
            dibujarBarras(canvas, NEON_APAGADO)
            canvas.restore()
        }
        canvas.save()
        canvas.clipRect(0f, 0f, width * progreso, height.toFloat())
        dibujarBarras(canvas, if (soloParte) NEON else VERDE)
        // Lo ya sonado de tu parte se enciende en neon
        partes.forEach { (a, b) ->
            canvas.save()
            canvas.clipRect(width * a, 0f, width * b, height.toFloat())
            dibujarBarras(canvas, NEON)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun dibujarBarras(canvas: Canvas, color: Int) {
        pincel.color = color
        val paso = width.toFloat() / alturas.size
        val grosor = paso * 0.6f
        alturas.forEachIndexed { i, a ->
            val alto = height * a
            val x = i * paso + (paso - grosor) / 2
            val y = (height - alto) / 2
            canvas.drawRoundRect(RectF(x, y, x + grosor, y + alto), grosor / 2, grosor / 2, pincel)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width <= 0) return true
        val parte = (event.x / width).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                arrastrando = true
                animador?.cancel()
                fijar(parte)
                alArrastrar?.invoke(parte)
            }
            MotionEvent.ACTION_UP -> {
                arrastrando = false
                ignorarHasta = SystemClock.uptimeMillis() + 700
                fijar(parte)
                alElegir?.invoke(parte)
            }
            MotionEvent.ACTION_CANCEL -> arrastrando = false
        }
        return true
    }
}

// Barra con dos bolitas para marcar donde empieza y donde acaba la parte favorita
class RangoView(context: Context, private val total: Double) : View(context) {
    var inicio = 0.0
        private set
    var fin = total
        private set
    var alCambiar: () -> Unit = {}
    // Se llama al soltar una bolita; true si era la del final
    var alSoltar: (Boolean) -> Unit = {}
    var actual = 0.0
        set(value) {
            field = value
            invalidate()
        }

    private val minimo = minOf(5.0, total)
    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private val radio = 12 * d
    private var moviendoFin = false

    fun ponerInicio(s: Double) {
        inicio = s.coerceIn(0.0, total - minimo)
        if (fin < inicio + minimo) fin = inicio + minimo
        invalidate()
        alCambiar()
    }

    fun ponerFin(s: Double) {
        fin = s.coerceIn(minimo, total)
        if (inicio > fin - minimo) inicio = fin - minimo
        invalidate()
        alCambiar()
    }

    private fun xDe(s: Double): Float = radio + ((width - 2 * radio) * (s / total)).toFloat()

    override fun onDraw(canvas: Canvas) {
        val y = height / 2f
        val grosor = 3 * d
        pincel.color = GRIS
        canvas.drawRoundRect(RectF(radio, y - grosor, width - radio, y + grosor), grosor, grosor, pincel)
        pincel.color = VERDE
        canvas.drawRect(xDe(inicio), y - grosor, xDe(fin), y + grosor, pincel)
        canvas.drawCircle(xDe(inicio), y, radio, pincel)
        canvas.drawCircle(xDe(fin), y, radio, pincel)
        pincel.color = BLANCO
        val x = xDe(actual.coerceIn(0.0, total))
        canvas.drawRect(x - d, y - 18 * d, x + d, y + 18 * d, pincel)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width <= 2 * radio) return true
        val s = ((event.x - radio) / (width - 2 * radio)).coerceIn(0f, 1f) * total
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                moviendoFin = kotlin.math.abs(s - fin) < kotlin.math.abs(s - inicio)
                if (moviendoFin) ponerFin(s) else ponerInicio(s)
            }
            MotionEvent.ACTION_MOVE -> if (moviendoFin) ponerFin(s) else ponerInicio(s)
            MotionEvent.ACTION_UP -> alSoltar(moviendoFin)
        }
        return true
    }
}

// Ecualizador que se dibuja encima de la miniatura de la cancion que suena.
// Solo se redibuja mientras la miniatura esta en pantalla, asi no gasta bateria de fondo.
class Ecualizador(
    private val densidad: Float,
    private val esLaQueSuena: () -> Boolean,
    private val alCambiar: (Boolean) -> Unit
) : android.graphics.drawable.Drawable() {
    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
    private var antes: Boolean? = null
    private val repintar = Runnable { invalidateSelf() }

    override fun draw(canvas: Canvas) {
        val activo = esLaQueSuena()
        if (activo != antes) {
            antes = activo
            alCambiar(activo)
        }
        unscheduleSelf(repintar)
        val moviendose = activo && !Medios.pausado
        scheduleSelf(repintar, SystemClock.uptimeMillis() + if (moviendose) 66 else 500)
        if (!activo) return
        val b = bounds
        pincel.color = Color.argb(150, 0, 0, 0)
        canvas.drawRect(b, pincel)
        pincel.color = VERDE
        val ancho = b.width() * 0.14f
        val hueco = b.width() * 0.08f
        val base = b.top + b.height() * 0.72f
        val t = SystemClock.uptimeMillis() / 1000.0
        var x = b.left + (b.width() - 3 * ancho - 2 * hueco) / 2
        for (i in 0..2) {
            val nivel = if (moviendose)
                0.6 + 0.4 * kotlin.math.sin(t * (5.3 + i * 1.7) + i * 2.1) else 0.35 + i % 2 * 0.2
            val alto = (b.height() * 0.46 * nivel).toFloat()
            canvas.drawRoundRect(RectF(x, base - alto, x + ancho, base), 2 * densidad, 2 * densidad, pincel)
            x += ancho + hueco
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

// Barra chica con lo que suena, para las pestanas que no son Inicio
class MiniReproductor(context: Context) : LinearLayout(context) {
    var alPlayPausa: () -> Unit = {}
    var alSiguiente: () -> Unit = {}

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private val avance = View(context).apply {
        setBackgroundColor(VERDE)
        pivotX = 0f
        scaleX = 0f
    }
    private val portada = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(8).toFloat())
            }
        }
    }
    private val titulo = TextView(context).apply {
        textSize = 13f
        setTextColor(BLANCO)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val autor = TextView(context).apply {
        textSize = 11f
        setTextColor(VERDE)
        typeface = Typeface.MONOSPACE
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val botonPlay = IconoView(context, IconoView.Tipo.PAUSA, BLANCO)

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            setColor(SUPERFICIE)
            cornerRadius = dp(14).toFloat()
        }
        clipToOutline = true

        botonPlay.contentDescription = "Reproducir o pausar"
        botonPlay.setPadding(dp(10), dp(10), dp(10), dp(10))
        botonPlay.setOnClickListener { alPlayPausa() }
        val siguiente = IconoView(context, IconoView.Tipo.SIGUIENTE, BLANCO).apply {
            contentDescription = "Siguiente"
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { alSiguiente() }
        }
        val textos = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(10), 0, dp(6), 0)
            addView(titulo)
            addView(autor)
        }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(portada, LayoutParams(dp(42), dp(42)))
            addView(textos, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(botonPlay, LayoutParams(dp(42), dp(42)))
            addView(siguiente, LayoutParams(dp(42), dp(42)))
        })
        addView(avance, LayoutParams(LayoutParams.MATCH_PARENT, dp(2)))
    }

    fun actualizar() {
        titulo.text = Medios.titulo
        autor.text = Medios.artista
        val imagen = Medios.portada
        if (imagen != null) portada.setImageBitmap(imagen)
        else portada.setImageResource(R.mipmap.ic_launcher)
        botonPlay.tipo = if (Medios.pausado) IconoView.Tipo.PLAY else IconoView.Tipo.PAUSA
        avance.scaleX = if (Medios.duracionMs > 0)
            (Medios.posicionMs.toFloat() / Medios.duracionMs).coerceIn(0f, 1f) else 0f
    }
}

// Imagen siempre cuadrada, del tamano que quepa
private class ImagenCuadrada(context: Context) : ImageView(context) {
    override fun onMeasure(anchoSpec: Int, altoSpec: Int) {
        val lado = minOf(MeasureSpec.getSize(anchoSpec), MeasureSpec.getSize(altoSpec))
        setMeasuredDimension(lado, lado)
    }
}

// Pantalla de reproductor de audio que tapa el video (el video sigue sonando debajo)
class ReproductorAudio(context: Context) : LinearLayout(context) {
    var alBucle: () -> Unit = {}
    var alAleatorio: () -> Unit = {}
    var alEditar: () -> Unit = {}
    var alAnterior: () -> Unit = {}
    var alPlayPausa: () -> Unit = {}
    var alSiguiente: () -> Unit = {}
    var alFavorito: () -> Unit = {}
    var alGuardarLista: () -> Unit = {}
    var alCompleta: () -> Unit = {}

    private val completa = TextView(context).apply {
        text = "Escuchar completa"
        textSize = 12f
        setTextColor(VERDE)
        typeface = Typeface.MONOSPACE
        gravity = Gravity.CENTER
        visibility = View.GONE
        setOnClickListener { alCompleta() }
    }

    // Gestos sobre la caratula
    var alDobleToque: () -> Unit = {}
    var puedeSiguiente: () -> Boolean = { false }

    // Partes favoritas de esta cancion, en segundos
    var partesFavoritas: List<Pair<Double, Double>> = emptyList()

    @SuppressLint("ClickableViewAccessibility")
    private fun activarGestos() {
        val toques = android.view.GestureDetector(context,
            object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    corazonGigante()
                    return true
                }
            })
        var inicioX = 0f
        portada.setOnTouchListener { v, ev ->
            toques.onTouchEvent(ev)
            // rawX: la caratula se mueve con el dedo, asi que x relativa no sirve
            val dx = ev.rawX - inicioX
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    inicioX = ev.rawX
                    v.animate().cancel()
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    v.translationX = dx
                    v.rotation = dx / v.width * 8
                }
                MotionEvent.ACTION_UP -> {
                    val lejos = kotlin.math.abs(dx) > v.width * 0.3f
                    val haciaIzquierda = dx < 0
                    if (lejos && (!haciaIzquierda || puedeSiguiente())) {
                        val salida = (if (haciaIzquierda) -1 else 1) * width.toFloat()
                        v.animate().translationX(salida).rotation(salida / width * 12).alpha(0f)
                            .setDuration(180).withEndAction {
                                if (haciaIzquierda) alSiguiente() else alAnterior()
                                v.translationX = -salida * 0.6f
                                v.rotation = 0f
                                v.animate().translationX(0f).alpha(1f).setDuration(260).start()
                            }.start()
                    } else volver(v)
                }
                MotionEvent.ACTION_CANCEL -> volver(v)
            }
            true
        }
    }

    private fun volver(v: View) {
        v.animate().translationX(0f).rotation(0f).alpha(1f).setDuration(320)
            .setInterpolator(android.view.animation.OvershootInterpolator()).withEndAction(null).start()
    }

    private fun corazonGigante() {
        val caja = portada.parent as? FrameLayout ?: return
        val grande = texto(150f, VERDE, Typeface.DEFAULT).apply {
            text = "♥"
            gravity = Gravity.CENTER
            elevation = dp(8).toFloat()
            outlineProvider = null
            scaleX = 0f
            scaleY = 0f
        }
        caja.addView(grande, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))
        alDobleToque()
        grande.animate().scaleX(1f).scaleY(1f).setDuration(380)
            .setInterpolator(android.view.animation.OvershootInterpolator(2.5f)).withEndAction {
                grande.animate().alpha(0f).translationY(-dp(60).toFloat()).setStartDelay(220).setDuration(300)
                    .withEndAction { caja.removeView(grande) }.start()
            }.start()
    }

    fun ponerRango(activo: Boolean) {
        completa.visibility = if (activo) View.VISIBLE else View.GONE
    }
    var alSaltar: (Float) -> Unit = {}

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private val negrita = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    private val portada = ImagenCuadrada(context)
    private val aura = Aura(resources.displayMetrics.density)
    private val marco = RectF()

    // El aura se dibuja alrededor de la caratula, siguiendola si se desliza
    override fun dispatchDraw(canvas: Canvas) {
        val caja = portada.parent as? View
        if (!aura.animando || caja == null) {
            portada.translationY = 0f
            super.dispatchDraw(canvas)
            return
        }
        val x = caja.left + portada.x
        val y = (caja.top + portada.top).toFloat()
        marco.set(x, y, x + portada.width, y + portada.height)
        aura.dibujarDetras(canvas, marco)
        // Tiembla mientras carga, justo antes de tu parte
        portada.translationY =
            if (aura.cargando) kotlin.math.sin(SystemClock.uptimeMillis() / 18.0).toFloat() * dp(2) else 0f
        super.dispatchDraw(canvas)
        aura.dibujarDelante(canvas, marco)
        postInvalidateOnAnimation()
    }
    private val titulo = texto(18f, BLANCO, negrita)
    private val autor = texto(13f, VERDE, Typeface.MONOSPACE)
    private val corazon = texto(28f, VERDE, Typeface.MONOSPACE)
    private val onda = OndaView(context)
    private var duracion = 0.0
    private val tiempoActual = texto(12f, GRIS, Typeface.MONOSPACE)
    private val tiempoTotal = texto(12f, GRIS, Typeface.MONOSPACE)
    private val botonPlay = IconoView(context, IconoView.Tipo.PAUSA, FONDO)

    private val botonBucle = IconoView(context, IconoView.Tipo.BUCLE, GRIS)

    private val botonAleatorio = IconoView(context, IconoView.Tipo.ALEATORIO, GRIS)

    fun ponerAleatorio(activo: Boolean) {
        botonAleatorio.color = if (activo) VERDE else GRIS
    }

    // 0 = sin bucle, 1 = repetir la lista, 2 = repetir solo una
    fun ponerBucle(modo: Int) {
        botonBucle.tipo = if (modo == 2) IconoView.Tipo.BUCLE_UNA else IconoView.Tipo.BUCLE
        botonBucle.color = if (modo == 0) GRIS else VERDE
    }

    private fun texto(tam: Float, color: Int, letra: Typeface): TextView = TextView(context).apply {
        textSize = tam
        setTextColor(color)
        typeface = letra
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun boton(
        tipo: IconoView.Tipo, descripcion: String, lado: Int, margen: Int, accion: () -> Unit
    ): IconoView = IconoView(context, tipo, BLANCO).apply {
        contentDescription = descripcion
        setPadding(dp(margen), dp(margen), dp(margen), dp(margen))
        layoutParams = LayoutParams(dp(lado), dp(lado))
        setOnClickListener { accion() }
    }

    private fun hueco(): View = View(context).apply { layoutParams = LayoutParams(0, 1, 1f) }

    init {
        orientation = VERTICAL
        setBackgroundColor(FONDO)
        isClickable = true
        setPadding(dp(28), dp(20), dp(28), dp(8))

        portada.scaleType = ImageView.ScaleType.CENTER_CROP
        portada.clipToOutline = true
        portada.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(24).toFloat())
            }
        }
        ponerPortada(null)
        activarGestos()
        // Tres puntitos arriba a la derecha de la caratula
        val menu = texto(26f, BLANCO, negrita).apply {
            text = "⋮"
            gravity = Gravity.CENTER
            contentDescription = "Opciones"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(SUPERFICIE)
            }
            elevation = dp(4).toFloat()
            outlineProvider = null
            setOnClickListener { alEditar() }
        }
        addView(FrameLayout(context).apply {
            addView(menu, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.END))
            addView(portada, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            ))
        }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        val textos = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(titulo)
            addView(autor)
        }
        corazon.contentDescription = "Guardar mi parte favorita"
        val mas = texto(30f, VERDE, Typeface.MONOSPACE).apply {
            text = "+"
            contentDescription = "Guardar en una lista"
            setPadding(dp(12), 0, dp(4), 0)
            setOnClickListener { alGuardarLista() }
        }
        corazon.setPadding(dp(12), 0, 0, 0)
        corazon.setOnClickListener { alFavorito() }
        ponerFavorito(false)
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(20), 0, dp(16))
            addView(textos, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(mas)
            addView(corazon)
        })

        onda.alElegir = { alSaltar(it) }
        // El tiempo sigue al dedo mientras se arrastra
        onda.alArrastrar = { tiempoActual.text = reloj(duracion * it) }
        addView(onda, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
        addView(LinearLayout(context).apply {
            addView(tiempoActual)
            addView(hueco())
            addView(tiempoTotal)
        })

        botonPlay.contentDescription = "Reproducir o pausar"
        addView(completa, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        botonPlay.setPadding(dp(20), dp(20), dp(20), dp(20))
        botonPlay.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(VERDE)
        }
        botonPlay.setOnClickListener { alPlayPausa() }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
            botonBucle.contentDescription = "Repetir"
            botonBucle.setPadding(dp(10), dp(10), dp(10), dp(10))
            botonBucle.setOnClickListener { alBucle() }
            addView(botonBucle, LayoutParams(dp(44), dp(44)))
            addView(hueco())
            addView(boton(IconoView.Tipo.ANTERIOR, "Anterior", 48, 10) { alAnterior() })
            addView(botonPlay, LayoutParams(dp(68), dp(68)).apply {
                marginStart = dp(12)
                marginEnd = dp(12)
            })
            addView(boton(IconoView.Tipo.SIGUIENTE, "Siguiente", 48, 10) { alSiguiente() })
            addView(hueco())
            botonAleatorio.contentDescription = "Aleatorio"
            botonAleatorio.setPadding(dp(10), dp(10), dp(10), dp(10))
            botonAleatorio.setOnClickListener { alAleatorio() }
            addView(botonAleatorio, LayoutParams(dp(44), dp(44)))
        })
    }

    // Vuelve al estado inicial al cambiar de cancion
    fun reiniciar(semilla: Int) {
        ponerPortada(null)
        ponerInfo("Cargando...", "")
        onda.cambiarForma(semilla)
        aura.apagar()
        actualizar(0.0, 0.0, false)
    }

    // Sin miniatura se muestra el logo de la app
    fun ponerPortada(imagen: Bitmap?) {
        if (imagen != null) portada.setImageBitmap(imagen)
        else portada.setImageResource(R.mipmap.ic_launcher)
    }

    fun ponerInfo(nombre: String, canal: String) {
        titulo.text = nombre
        autor.text = canal
    }

    fun ponerFavorito(guardado: Boolean) {
        corazon.text = if (guardado) "\u2665" else "\u2661"
    }

    fun actualizar(segundos: Double, total: Double, pausado: Boolean) {
        duracion = total
        // Con rango activo (desde el corazon) todo lo que suena es tu parte
        val enRango = completa.visibility == View.VISIBLE
        val dentro = enRango || partesFavoritas.any { segundos >= it.first && segundos < it.second }
        val porLlegar = !dentro && partesFavoritas.any { segundos >= it.first - 4 && segundos < it.first }
        // La energia se gasta en los ultimos 7 segundos (menos si la parte es cortita)
        val parte = partesFavoritas.firstOrNull { segundos >= it.first && segundos < it.second }
        val fin = if (enRango) total else parte?.second ?: total
        val largo = if (enRango) total else parte?.let { it.second - it.first } ?: total
        val descarga = (largo * 0.4f).toFloat().coerceIn(1f, 7f)
        val queda = ((fin - segundos).toFloat() / descarga).coerceIn(0f, 1f)
        aura.estado(porLlegar && !pausado, dentro && !pausado && total > 0, queda)
        onda.soloParte = enRango
        invalidate()
        onda.partes = if (total > 0) partesFavoritas.map {
            (it.first / total).toFloat().coerceIn(0f, 1f) to (it.second / total).toFloat().coerceIn(0f, 1f)
        } else emptyList()
        if (!onda.arrastrando) tiempoActual.text = reloj(segundos)
        tiempoTotal.text = reloj(total)
        onda.mover(if (total > 0) (segundos / total).toFloat() else 0f, total)
        botonPlay.tipo = if (pausado) IconoView.Tipo.PLAY else IconoView.Tipo.PAUSA
    }

    private fun reloj(segundos: Double): String {
        val s = segundos.toInt()
        return "%02d:%02d".format(s / 60, s % 60)
    }
}
