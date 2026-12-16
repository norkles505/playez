package com.playez.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// Aura "Super Saiyajin" en toda la pantalla mientras suena una parte favorita.
// cargando: faltan pocos segundos. activa: esta sonando la parte.
class Aura(private val d: Float) {
    var cargando = false
        private set
    private var activa = false
    private var intensidad = 0f
    private var antes = 0L
    // Energia: de 1 (a tope) a 0, se gasta en los ultimos segundos de la parte
    private var energia = 1f
    private var energiaMeta = 1f
    private var parpadeo = 1f
    private var inicioCarga = 0L
    private var explosion = 0L

    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
    // Suma luz: donde se enciman las llamas se ponen casi blancas
    private val brillo = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val camino = Path()
    // Borde redondeado de la caratula, de donde nacen las llamas
    private val contorno = Path()
    private val medida = PathMeasure()
    private val punto = FloatArray(2)
    private val tangente = FloatArray(2)
    private val semillas = Random(7).let { azar -> FloatArray(270) { azar.nextFloat() } }

    private val meta: Float
        get() = if (activa) 1f else if (cargando) 0.35f else 0f

    val animando: Boolean
        get() = meta > 0f || intensidad > 0f

    fun estado(porLlegar: Boolean, sonando: Boolean, queda: Float) {
        // Se transforma al entrar en la parte, y otra vez si se repite en bucle
        val recarga = activa && energiaMeta < 0.35f && queda > 0.8f
        if (sonando && (!activa || recarga)) explosion = SystemClock.uptimeMillis()
        if (sonando && !activa) energia = queda
        if (sonando) energiaMeta = queda
        if (porLlegar) {
            energiaMeta = 1f
            energia = 1f
        }
        if (porLlegar && !cargando) inicioCarga = SystemClock.uptimeMillis()
        cargando = porLlegar
        activa = sonando
    }

    fun apagar() {
        cargando = false
        activa = false
        intensidad = 0f
        explosion = 0L
    }

    private fun morado(alfa: Int, r: Int = 160, g: Int = 60, b: Int = 255): Int =
        Color.argb((alfa * intensidad * (0.3f + 0.7f * energia) * parpadeo).toInt().coerceIn(0, 255), r, g, b)

    // Milisegundos desde la transformacion, en fraccion de "dura" (1 o mas = ya paso)
    private fun edad(dura: Int): Float =
        if (explosion == 0L) 1f else (SystemClock.uptimeMillis() - explosion) / dura.toFloat()

    // Fondo, particulas y llamas: van detras de la caratula y de los botones
    fun dibujarDetras(canvas: Canvas, r: RectF) {
        val ahora = SystemClock.uptimeMillis()
        val paso = if (antes == 0L) 0f else (ahora - antes).coerceAtMost(50L) / 300f
        antes = ahora
        // Sube rapido y se apaga despacio (unos 2,6 segundos)
        intensidad = if (intensidad < meta) minOf(meta, intensidad + paso) else maxOf(meta, intensidad - paso * 300f / 2600f)
        energia += (energiaMeta - energia) * (paso * 300f / 450f).coerceAtMost(1f)
        // Con poca energia titila, como si ya no aguantara
        parpadeo = if (energia < 0.6f && sin(ahora / 55.0) * sin(ahora / 137.0) > energia * 0.7) 0.5f else 1f
        if (intensidad <= 0f) return
        val t = (ahora % 100000L) / 1000f
        val ancho = canvas.width.toFloat()
        val alto = canvas.height.toFloat()
        // Antes de tu parte solo hay rayitas, sin resplandor ni llamas
        val esperando = cargando && !activa

        // Temblor de toda la pantalla al transformarse
        val golpe = 1 - edad(600)
        if (activa && golpe > 0f) canvas.translate(sin(t * 90) * 9 * d * golpe, cos(t * 77) * 7 * d * golpe)

        // Resplandor morado que late
        if (!esperando) {
            val radio = r.width() * (1.15f + 0.08f * sin(t * 7))
            brillo.style = Paint.Style.FILL
            brillo.color = Color.WHITE
            brillo.shader = RadialGradient(
                r.centerX(), r.centerY(), radio,
                intArrayOf(morado(200), morado(90, 110, 20, 210), Color.TRANSPARENT),
                floatArrayOf(0.3f, 0.65f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawCircle(r.centerX(), r.centerY(), radio, brillo)
            brillo.shader = null
        }

        // Chispas: al cargar entran hacia la caratula, ya transformado suben como fuego
        // Las rayitas del inicio aparecen de a poco durante los 4 segundos de espera
        val carga = ((ahora - inicioCarga) / 4000f).coerceIn(0f, 1f)
        for (i in 0 until (90 * (0.2f + 0.8f * energia)).toInt()) {
            val a = semillas[i * 3]
            val b = semillas[i * 3 + 1]
            val c = semillas[i * 3 + 2]
            val fase = (t * (0.35f + c * 0.7f) + b) % 1f
            val x: Float
            val y: Float
            val dx: Float
            val dy: Float
            if (esperando) {
                val angulo = a * 6.283f
                val lejos = r.width() * (1.3f - fase * 0.8f)
                x = r.centerX() + cos(angulo) * lejos
                y = r.centerY() + sin(angulo) * lejos
                dx = cos(angulo) * 16 * d
                dy = sin(angulo) * 16 * d
            } else {
                x = a * ancho + sin(t * 3 + i) * 10 * d
                y = alto * (1 - fase)
                dx = 0f
                dy = (12 + c * 26) * d
            }
            brillo.style = Paint.Style.STROKE
            brillo.strokeCap = Paint.Cap.ROUND
            brillo.strokeWidth = (1.5f + c * 2.5f) * d
            brillo.color = if (esperando) Color.argb((230 * (1 - fase * 0.6f) * carga).toInt(), 190, 120, 255)
                else morado((230 * (1 - fase * 0.6f)).toInt(), 190, 120, 255)
            canvas.drawLine(x, y, x + dx, y + dy, brillo)
        }

        if (esperando) return
        // Tres capas de llamas: morado hondo, violeta y el centro casi blanco
        brillo.style = Paint.Style.FILL
        contorno.reset()
        contorno.addRoundRect(r, 24 * d, 24 * d, Path.Direction.CW)
        medida.setPath(contorno, true)
        llamas(canvas, r, t, 90 * d, morado(120, 110, 20, 220))
        llamas(canvas, r, t * 1.3f + 2f, 55 * d, morado(160))
        llamas(canvas, r, t * 1.7f + 5f, 28 * d, morado(200, 215, 160, 255))
    }

    // Las lenguas van repartidas por el borde redondeado, asi las esquinas siguen curvas
    private fun llamas(canvas: Canvas, r: RectF, t: Float, largo: Float, color: Int) {
        brillo.color = color
        val total = 48
        val adentro = 8 * d
        val ancho = 18 * d
        for (k in 0 until total) {
            medida.getPosTan(medida.length * k / total, punto, tangente)
            // Direccion hacia afuera del borde
            val nx = tangente[1]
            val ny = -tangente[0]
            // Arriba mas altas (sobre todo al centro, como el pelo), abajo cortitas
            val escala = if (ny < 0) 0.75f - ny * (0.55f - 0.65f * abs(punto[0] - r.centerX()) / r.width())
                else 0.75f - 0.45f * ny
            val alto = adentro + largo * escala * (0.25f + 0.75f * energia) *
                (0.6f + 0.3f * sin(t * 11 + k * 2.3f) + 0.25f * sin(t * 23 + k * 5.1f))
            // La base queda un poco adentro, tapada por la caratula
            val x = punto[0] - nx * adentro
            val y = punto[1] - ny * adentro
            val tx = tangente[0] * ancho
            val ty = tangente[1] * ancho
            val px = x + nx * alto + sin(t * 9 + k) * 9 * d
            val py = y + ny * alto - (alto - adentro) * 0.8f
            camino.reset()
            camino.moveTo(x - tx, y - ty)
            camino.quadTo(x - tx * 0.3f + nx * alto * 0.8f, y - ty * 0.3f + ny * alto * 0.8f, px, py)
            camino.quadTo(x + tx * 0.3f + nx * alto * 0.35f, y + ty * 0.3f + ny * alto * 0.35f, x + tx, y + ty)
            camino.close()
            canvas.drawPath(camino, brillo)
        }
    }

    // Rayos, ondas y destello: van encima de todo
    fun dibujarDelante(canvas: Canvas, r: RectF) {
        if (intensidad <= 0f) return
        val ahora = SystemClock.uptimeMillis()
        pincel.style = Paint.Style.STROKE
        pincel.strokeJoin = Paint.Join.ROUND

        // Los rayos salen cada vez menos cuando se acaba la energia
        if (activa && ahora % 450 < 170 && semillas[((ahora / 450) % 270).toInt()] < energia) {
            val azar = Random(ahora / 450)
            repeat(3) {
                val angulo = azar.nextFloat() * 6.283f
                var x = r.centerX() + cos(angulo) * r.width() * 0.48f
                var y = r.centerY() + sin(angulo) * r.height() * 0.48f
                camino.reset()
                camino.moveTo(x, y)
                repeat(6) {
                    x += cos(angulo) * 13 * d + (azar.nextFloat() - 0.5f) * 30 * d
                    y += sin(angulo) * 13 * d + (azar.nextFloat() - 0.5f) * 30 * d
                    camino.lineTo(x, y)
                }
                pincel.strokeWidth = 8 * d
                pincel.color = morado(130)
                canvas.drawPath(camino, pincel)
                pincel.strokeWidth = 2 * d
                pincel.color = Color.WHITE
                canvas.drawPath(camino, pincel)
            }
        }

        // Ondas de energia: tres grandes al transformarse y despues una suave cada tanto
        for (i in 0..2) {
            val e = edad(900) - i * 0.22f
            if (activa && e > 0f && e < 1f) {
                pincel.strokeWidth = (1 - e) * 34 * d
                pincel.color = Color.argb(((1 - e) * 220).toInt(), 190, 110, 255)
                canvas.drawCircle(r.centerX(), r.centerY(), r.width() * (0.35f + e * 2f), pincel)
            }
        }
        if (activa && edad(900) > 1.5f) {
            val e = (ahora % 1600) / 1600f
            pincel.strokeWidth = (1 - e) * 8 * d
            pincel.color = morado(((1 - e) * 110).toInt(), 200, 140, 255)
            canvas.drawCircle(r.centerX(), r.centerY(), r.width() * (0.5f + e), pincel)
        }

        // Destello unico al transformarse
        val destello = 1 - edad(280)
        if (activa && destello > 0f) canvas.drawColor(Color.argb((destello * 190).toInt(), 235, 215, 255))
    }
}
