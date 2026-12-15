package com.playez.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * WebView que nunca se declara oculto: Chromium pausa el audio cuando la ventana deja de ser
 * visible (app en segundo plano o pantalla bloqueada). Siempre avisamos "visible" al WebView.
 */
@SuppressLint("ViewConstructor")
class WebViewVisible(context: Context) : WebView(context) {
    override fun onWindowVisibilityChanged(visibility: Int) {
        if (visibility != View.GONE) super.onWindowVisibilityChanged(View.VISIBLE)
    }
}

class MainActivity : AppCompatActivity() {

    // Paleta de la app
    private val colorFondo = Color.parseColor("#0B0B0D")     // casi negro
    private val colorSuperficie = Color.parseColor("#1A1A1D") // campos y barra
    private val colorVerde = Color.parseColor("#22E05A")     // acento neon
    private val colorBlanco = Color.parseColor("#EEEEE6")    // texto principal
    private val colorGris = Color.parseColor("#6B6B6E")      // texto secundario

    // Capa 1: bloqueo de peticiones de red (equivale a webRequest en Electron)
    private val hostsBloqueados = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "google-analytics.com", "adservice.google.com"
    )
    private val rutasBloqueadas = listOf(
        "/pagead/", "/api/stats/ads", "/ptracking", "/get_midroll_info"
    )

    // Capa 2: CSS cosmetico para ocultar elementos de anuncios
    private val cssAnuncios = """
        .ytp-ad-module, .ytp-ad-overlay-container, ytd-ad-slot-renderer,
        #masthead-ad, ytd-promoted-sparkles-web-renderer, ytd-display-ad-renderer,
        ytm-promoted-sparkles-web-renderer, .ad-showing .ytp-ad-player-overlay
        { display: none !important; }
    """.trimIndent()

    // Capa 3: script que salta los anuncios de video
    private val jsSaltaAnuncios = """
        (function() {
          if (window.__adSkipper) return;
          var st = document.createElement('style');
          st.textContent = `$cssAnuncios`;
          document.head.appendChild(st);
          window.__adSkipper = setInterval(function() {
            var v = document.querySelector('video');
            var ad = document.querySelector('.ad-showing');
            if (ad && v && isFinite(v.duration)) { v.muted = true; v.currentTime = v.duration; }
            var b = document.querySelector('.ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-skip-button-modern');
            if (b) b.click();
          }, 300);
        })();
    """.trimIndent()

    // Segundo plano: hace creer a la pagina que sigue visible para que no pause el video
    private val jsSiempreVisible = """
        (function() {
          if (window.__siempreVisible) return;
          window.__siempreVisible = true;
          try {
            Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true });
            Object.defineProperty(document, 'webkitHidden', { get: function() { return false; }, configurable: true });
            Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
            Object.defineProperty(document, 'webkitVisibilityState', { get: function() { return 'visible'; }, configurable: true });
          } catch (e) {}
          ['visibilitychange', 'webkitvisibilitychange', 'blur', 'pagehide'].forEach(function(ev) {
            window.addEventListener(ev, function(e) { e.stopImmediatePropagation(); }, true);
            document.addEventListener(ev, function(e) { e.stopImmediatePropagation(); }, true);
          });
        })();
    """.trimIndent()

    private lateinit var webView: WebView
    private var servicioIniciado = false

    private val mono = Typeface.MONOSPACE
    private val monoNegrita = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // Campo de texto con el estilo de la app
    private fun crearCampo(pista: String): EditText = EditText(this).apply {
        hint = pista
        setHintTextColor(colorGris)
        setTextColor(colorBlanco)
        typeface = mono
        textSize = 14f
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_GO
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = GradientDrawable().apply {
            setColor(colorSuperficie)
            cornerRadius = dp(10).toFloat()
            setStroke(dp(2), colorVerde)
        }
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            .apply { marginEnd = dp(10) }
    }

    // Boton: relleno verde (principal) o solo borde verde (secundario)
    private fun crearBoton(texto: String, relleno: Boolean): Button = Button(this).apply {
        this.text = texto
        isAllCaps = false
        typeface = monoNegrita
        textSize = 14f
        setTextColor(if (relleno) colorFondo else colorVerde)
        stateListAnimator = null
        minimumHeight = 0
        minHeight = 0
        minimumWidth = dp(110)
        minWidth = dp(110)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = GradientDrawable().apply {
            setColor(if (relleno) colorVerde else colorFondo)
            cornerRadius = dp(10).toFloat()
            if (!relleno) setStroke(dp(2), colorVerde)
        }
    }

    private fun crearFila(arriba: Int, abajo: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(colorFondo)
        setPadding(dp(12), dp(arriba), dp(12), dp(abajo))
    }

    // Arranca el servicio que mantiene el audio vivo en segundo plano
    private fun iniciarServicio() {
        if (servicioIniciado) return
        try {
            ContextCompat.startForegroundService(this, Intent(this, ReproduccionService::class.java))
            servicioIniciado = true
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo iniciar el modo segundo plano", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Barras del sistema con el mismo color de fondo
        window.statusBarColor = colorFondo
        window.navigationBarColor = colorFondo

        // Android 13+: permiso para mostrar la notificacion del servicio
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorFondo)
            fitsSystemWindows = true
        }

        // Fila 1: pegar link de YouTube
        val barraLink = crearFila(12, 6)
        val campo = crearCampo("Pega el link de YouTube")
        val boton = crearBoton("Reproducir", true)
        barraLink.addView(campo)
        barraLink.addView(boton)

        // Fila 2: buscador aparte
        val barraBusqueda = crearFila(6, 12)
        val campoBusqueda = crearCampo("Buscar en YouTube")
        val botonBuscar = crearBoton("Buscar", false)
        barraBusqueda.addView(campoBusqueda)
        barraBusqueda.addView(botonBuscar)

        webView = WebViewVisible(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            setBackgroundColor(colorFondo)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView, request: WebResourceRequest
                ): WebResourceResponse? {
                    val u = request.url
                    val host = u.host ?: ""
                    val path = u.path ?: ""
                    val bloquear = hostsBloqueados.any { host.endsWith(it) } ||
                            (host.endsWith("youtube.com") && rutasBloqueadas.any { path.contains(it) })
                    return if (bloquear)
                        WebResourceResponse("text/plain", "utf-8", "".byteInputStream())
                    else null
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    view.evaluateJavascript(jsSiempreVisible, null)
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    view.evaluateJavascript(jsSiempreVisible, null)
                    view.evaluateJavascript(jsSaltaAnuncios, null)
                }
            }
            webChromeClient = WebChromeClient()
        }

        raiz.addView(barraLink)
        raiz.addView(barraBusqueda)
        raiz.addView(webView)
        setContentView(raiz)

        // Reproducir un link
        val regex = Regex("""(?:youtube\.com/(?:watch\?v=|shorts/|embed/)|youtu\.be/)([\w-]{11})""")
        val reproducir = {
            val id = regex.find(campo.text.toString().trim())?.groupValues?.get(1)
            if (id == null) {
                Toast.makeText(this, "Link no valido", Toast.LENGTH_SHORT).show()
            } else {
                iniciarServicio()
                webView.loadUrl("https://m.youtube.com/watch?v=$id")
            }
        }
        boton.setOnClickListener { reproducir() }
        campo.setOnEditorActionListener { _, _, _ -> reproducir(); true }

        // Buscar por texto
        val buscar = {
            val consulta = campoBusqueda.text.toString().trim()
            if (consulta.isEmpty()) {
                Toast.makeText(this, "Escribe algo para buscar", Toast.LENGTH_SHORT).show()
            } else {
                iniciarServicio()
                webView.loadUrl("https://m.youtube.com/results?search_query=" + Uri.encode(consulta))
            }
        }
        botonBuscar.setOnClickListener { buscar() }
        campoBusqueda.setOnEditorActionListener { _, _, _ -> buscar(); true }
    }

    // Al pasar a segundo plano o bloquear: mantener el WebView y sus temporizadores activos
    override fun onStop() {
        super.onStop()
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onPause() {
        super.onPause()
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onDestroy() {
        // Al cerrar la app se detiene el servicio y con el la notificacion
        stopService(Intent(this, ReproduccionService::class.java))
        webView.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }
}
