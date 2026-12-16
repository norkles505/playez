package com.playez.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import kotlin.math.abs

/** Lo que suena ahora (lo llena la app) y las ordenes que llegan desde la notificacion. */
object Medios {
    var titulo = "Playez"
    var artista = ""
    var portada: Bitmap? = null
    var pausado = true
    var posicionMs = 0L
    var duracionMs = 0L

    var alPlayPausa: () -> Unit = {}
    var alAnterior: () -> Unit = {}
    var alSiguiente: () -> Unit = {}
    var alSaltar: (Float) -> Unit = {}
}

/**
 * Servicio en primer plano: muestra los controles en la notificacion y la pantalla bloqueada,
 * y mantiene la CPU y el WiFi activos para que el audio siga sonando.
 */
class ReproduccionService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private lateinit var sesion: MediaSession

    // Lo ultimo que se mostro, para no redibujar la notificacion sin necesidad
    private var mostrado: List<Any?> = emptyList()
    private var posicionMostrada = 0L
    private var momentoMostrado = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        crearCanal()
        sesion = MediaSession(this, "Playez")
        sesion.setCallback(object : MediaSession.Callback() {
            override fun onPlay() {
                if (Medios.pausado) Medios.alPlayPausa()
            }

            override fun onPause() {
                if (!Medios.pausado) Medios.alPlayPausa()
            }

            override fun onSkipToNext() = Medios.alSiguiente()

            override fun onSkipToPrevious() = Medios.alAnterior()

            override fun onSeekTo(pos: Long) {
                if (Medios.duracionMs > 0) Medios.alSaltar(pos.toFloat() / Medios.duracionMs)
            }
        })
        sesion.isActive = true
        instancia = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Botones de la notificacion (Android 12 o anterior)
        when (intent?.action) {
            ANTERIOR -> Medios.alAnterior()
            PLAY_PAUSA -> Medios.alPlayPausa()
            SIGUIENTE -> Medios.alSiguiente()
        }

        actualizarSesion()
        val notificacion = crearNotificacion()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notificacion, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notificacion)
        }

        adquirirBloqueos()
        return START_NOT_STICKY
    }

    private fun refrescar() {
        val ahora = SystemClock.elapsedRealtime()
        val datos = listOf(
            Medios.titulo, Medios.artista, Medios.portada, Medios.pausado, Medios.duracionMs
        )
        // La barra avanza sola: solo se corrige si hubo un salto
        val esperada = posicionMostrada + if (Medios.pausado) 0L else ahora - momentoMostrado
        if (datos == mostrado && abs(Medios.posicionMs - esperada) < 1500) return
        actualizarSesion()
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, crearNotificacion())
    }

    private fun actualizarSesion() {
        mostrado = listOf(
            Medios.titulo, Medios.artista, Medios.portada, Medios.pausado, Medios.duracionMs
        )
        posicionMostrada = Medios.posicionMs
        momentoMostrado = SystemClock.elapsedRealtime()

        sesion.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, Medios.titulo)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, Medios.artista)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, Medios.duracionMs)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, Medios.portada)
                .build()
        )
        val estado = if (Medios.pausado) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING
        sesion.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                            PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO
                )
                .setState(estado, Medios.posicionMs, if (Medios.pausado) 0f else 1f)
                .build()
        )
    }

    @Suppress("DEPRECATION")
    private fun crearNotificacion(): Notification {
        val abrirApp = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendiente = PendingIntent.getActivity(
            this, 0, abrirApp, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        fun boton(icono: Int, nombre: String, orden: String): Notification.Action {
            val intento = Intent(this, ReproduccionService::class.java).setAction(orden)
            val alTocar = PendingIntent.getService(this, 0, intento, PendingIntent.FLAG_IMMUTABLE)
            return Notification.Action.Builder(Icon.createWithResource(this, icono), nombre, alTocar)
                .build()
        }

        val constructor = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CANAL_ID)
        else Notification.Builder(this)

        return constructor
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(Medios.titulo)
            .setContentText(Medios.artista)
            .setLargeIcon(Medios.portada)
            .setContentIntent(pendiente)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .addAction(boton(android.R.drawable.ic_media_previous, "Anterior", ANTERIOR))
            .addAction(
                boton(
                    if (Medios.pausado) android.R.drawable.ic_media_play
                    else android.R.drawable.ic_media_pause,
                    "Reproducir o pausar", PLAY_PAUSA
                )
            )
            .addAction(boton(android.R.drawable.ic_media_next, "Siguiente", SIGUIENTE))
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(sesion.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    @Suppress("DEPRECATION")
    private fun adquirirBloqueos() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "playez:audio").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        if (wifiLock == null) {
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val modo = if (Build.VERSION.SDK_INT >= 29)
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                else
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLock = wm.createWifiLock(modo, "playez:wifi").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            } catch (_: Exception) {
                // Si el telefono no permite el bloqueo de WiFi, se sigue sin el
            }
        }
    }

    private fun crearCanal() {
        if (Build.VERSION.SDK_INT >= 26) {
            val canal = NotificationChannel(
                CANAL_ID, "Reproduccion", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(canal)
        }
    }

    // Si el usuario cierra la app desde recientes, se detiene el audio y el servicio
    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        instancia = null
        sesion.release()
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLock = null
        super.onDestroy()
    }

    companion object {
        private const val CANAL_ID = "playez_reproduccion"
        private const val NOTIF_ID = 1
        private const val ANTERIOR = "com.playez.app.ANTERIOR"
        private const val PLAY_PAUSA = "com.playez.app.PLAY_PAUSA"
        private const val SIGUIENTE = "com.playez.app.SIGUIENTE"

        private var instancia: ReproduccionService? = null

        // La app avisa que puede haber cambiado algo
        fun actualizar() {
            instancia?.refrescar()
        }
    }
}
