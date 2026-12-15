package com.playez.app

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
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

class MainActivity : AppCompatActivity() {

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

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        val barra = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#222222"))
            setPadding(16, 16, 16, 16)
        }
        val campo = EditText(this).apply {
            hint = "Pega el link de YouTube"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val boton = Button(this).apply { text = "Reproducir" }
        barra.addView(campo)
        barra.addView(boton)

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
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

                override fun onPageFinished(view: WebView, url: String?) {
                    view.evaluateJavascript(jsSaltaAnuncios, null)
                }
            }
            webChromeClient = WebChromeClient()
        }

        raiz.addView(barra)
        raiz.addView(webView)
        setContentView(raiz)

        val regex = Regex("""(?:youtube\.com/(?:watch\?v=|shorts/|embed/)|youtu\.be/)([\w-]{11})""")
        val reproducir = {
            val id = regex.find(campo.text.toString().trim())?.groupValues?.get(1)
            if (id == null) {
                Toast.makeText(this, "Link no valido", Toast.LENGTH_SHORT).show()
            } else {
                webView.loadUrl("https://m.youtube.com/watch?v=$id")
            }
        }
        boton.setOnClickListener { reproducir() }
        campo.setOnEditorActionListener { _, _, _ -> reproducir(); true }
    }

    @Deprecated("Deprecated")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }
}