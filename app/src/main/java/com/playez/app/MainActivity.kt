package com.playez.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Outline
import android.view.ViewOutlineProvider
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.HttpURLConnection
import java.net.URL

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
    private val colorTabInactivo = Color.parseColor("#B4B4AE") // iconos de la barra de pestanas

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

    // YouTube: quita el aviso "Activar sonido" y deja el video con audio al cargar el link
    private val jsActivarSonido = """
        (function() {
          if (window.__unmuteFix) return;
          window.__unmuteFix = true;
          var intentos = 0;
          var t = setInterval(function() {
            intentos++;
            if (intentos > 25) { clearInterval(t); return; }
            var ad = document.querySelector('.ad-showing');
            var v = document.querySelector('video');
            if (v && !ad) {
              if (v.muted) v.muted = false;
              if (v.volume === 0) v.volume = 1;
            }
            var b = document.querySelector('.ytp-unmute, .ytp-unmute-inner, button[aria-label*="sonido" i], button[aria-label*="unmute" i]');
            if (!b) {
              var els = document.querySelectorAll('button, div[role="button"], .ytp-unmute');
              for (var i = 0; i < els.length; i++) {
                var tx = (els[i].innerText || '').trim();
                if (tx.length > 0 && tx.length < 40 && /activar sonido|unmute|tap to unmute/i.test(tx)) { b = els[i]; break; }
              }
            }
            if (b) b.click();
          }, 400);
        })();
    """.trimIndent()

    private lateinit var webView: WebView
    private var servicioIniciado = false

    // Pestanas y paneles
    private lateinit var barraLink: LinearLayout
    private lateinit var barraBusqueda: LinearLayout
    // (el historial y las listas ahora viven dentro del perfil)
    private lateinit var panelPerfil: LinearLayout
    private lateinit var listaHistorial: LinearLayout
    private lateinit var selectorSeccion: LinearLayout
    private lateinit var scrollPerfil: ScrollView
    private val iconosSeccion = mutableListOf<ImageView>()
    private lateinit var textoConteo: TextView
    private val iconosTab = mutableListOf<ImageView>()
    private var tabActual = 0
    private var tituloPendiente = false

    // Panel Historial/Listas: seccion (0 = historial, 1 = listas) y lista abierta (-1 = ninguna)
    private var seccion = 1
    private var listaAbierta = -1

    // Lista que se esta reproduciendo (-1 = ninguna) y posicion actual dentro de ella
    private var listaActiva = -1
    private var posicionActiva = -1
    private var ultimoFin = 0L

    // Reproductor de solo audio que tapa el video en Inicio
    private lateinit var reproductor: ReproductorAudio
    private val recorrido = mutableListOf<Int>() // posiciones de la lista que ya sonaron
    private var urlPedida = ""
    private var claveMostrada: String? = null
    private var tituloActual = ""

    // Datos originales de lo que suena, para poder editarlos y restaurarlos
    private var nombreOriginal = ""
    private var canalOriginal = ""
    private var imagenOriginal: Bitmap? = null
    private var alElegirImagen: ((Bitmap) -> Unit)? = null
    private val selectorImagen = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val imagen = leerImagen(uri)
            if (imagen == null) aviso("No se pudo abrir la imagen") else alElegirImagen?.invoke(imagen)
        }
    }
    private val reloj = Handler(Looper.getMainLooper())
    private val tic = object : Runnable {
        override fun run() {
            refrescarReproductor()
            reloj.postDelayed(this, 500)
        }
    }

    // Historial y listas guardados en el telefono
    private data class Entrada(val url: String, var titulo: String)
    private data class Lista(
        var nombre: String,
        val items: MutableList<Entrada>,
        val id: Long = System.nanoTime() // para que la portada siga a la lista
    )

    private val prefs by lazy { getSharedPreferences("playez", Context.MODE_PRIVATE) }

    private val estadisticas by lazy { Estadisticas(this) }
    private val wrapped by lazy {
        Wrapped(
            this, estadisticas,
            { url, img -> cargarMiniatura(url, img) },
            { url, titulo -> tituloDe(url, titulo) },
            {
                leerFavoritos().associate { f ->
                    f.id to tituloDe(f.url, f.titulo) +
                            (if (f.fin > f.ini) "\n${tiempo(f.ini)} → ${tiempo(f.fin)}" else "")
                }
            },
            { url -> abrirDesdeHistorial(url) }
        )
    }

    // Links de YouTube y TikTok
    private val regexYouTube = Regex("""(?:youtube\.com/(?:watch\?v=|shorts/|embed/)|youtu\.be/)([\w-]{11})""")
    // TikTok: tiktok.com, vm.tiktok.com, vt.tiktok.com, m.tiktok.com...
    private val regexTikTok = Regex("""https?://(?:[\w-]+\.)?tiktok\.com/\S+""")

    // User-Agent original del WebView y una version parecida a Chrome para TikTok
    private var uaOriginal = ""
    private fun uaChrome(): String = uaOriginal.replace("; wv", "").replace("Version/4.0 ", "")

    // TikTok: oculta el panel "Ver en TikTok" / banner "Abrir aplicacion" e intenta reproducir el video
    private val jsTikTok = """
        (function() {
          if (window.__ttFix) return;
          window.__ttFix = true;
          var intentos = 0;
          setInterval(function() {
            var els = document.querySelectorAll('div, section, a, button');
            for (var i = 0; i < els.length; i++) {
              var el = els[i];
              var t = (el.innerText || '').trim();
              if (t.length > 0 && t.length < 250 && /Ver en TikTok|Abrir aplicaci/i.test(t)) {
                var pos = getComputedStyle(el).position;
                if (pos === 'fixed' || pos === 'sticky' || pos === 'absolute') el.style.display = 'none';
              }
            }
            if (intentos < 20) {
              intentos++;
              var v = document.querySelector('video, audio');
              if (v && v.paused && !window.__pausaUsuario) { v.muted = false; var p = v.play(); if (p && p.catch) p.catch(function() {}); }
            }
          }, 1000);
          // Quita el aviso "Reactivar el audio" y deja el video con sonido
          var tries = 0;
          var tu = setInterval(function() {
            tries++;
            if (tries > 40) { clearInterval(tu); return; }
            var v = document.querySelector('video, audio');
            if (v) {
              if (v.muted) v.muted = false;
              if (v.volume === 0) v.volume = 1;
            }
            var els = document.querySelectorAll('button, div[role="button"], div, span');
            for (var i = 0; i < els.length; i++) {
              var tx = (els[i].innerText || '').trim();
              if (tx.length > 0 && tx.length < 40 && /reactivar el audio|activar (el )?(audio|sonido)|unmute|tap to unmute/i.test(tx)) {
                els[i].click();
                break;
              }
            }
          }, 300);
        })();
    """.trimIndent()

    // Listas: avisa a la app cuando termina el video o la musica, para pasar al siguiente de la lista.
    // Ignora el fin de los anuncios (el script de anuncios los salta al final) y en TikTok quita el
    // bucle automatico para que el video llegue a terminar.
    private val jsFinVideo = """
        (function() {
          if (window.__finFix) return;
          window.__finFix = true;
          var avisado = false;
          var ultimoAnuncio = 0;
          window.addEventListener('ended', function(e) {
            var t = e.target;
            if (!t || (t.tagName !== 'VIDEO' && t.tagName !== 'AUDIO')) return;
            if (document.querySelector('.ad-showing') || Date.now() - ultimoAnuncio < 2000) return;
            if (window.__repetirUna) { e.stopImmediatePropagation(); t.currentTime = 0; var p = t.play(); if (p && p.catch) p.catch(function() {}); return; }
            if (!window.__modoLista || avisado) return;
            avisado = true;
            e.stopImmediatePropagation(); // que YouTube no salte por su cuenta a otro video
            try { PlayezApp.terminado(); } catch (err) {}
          }, true);
          setInterval(function() {
            if (document.querySelector('.ad-showing')) ultimoAnuncio = Date.now();
          }, 250);
          setInterval(function() {
            var v = document.querySelector('video, audio');
            if (!v) return;
            // "Repetir una": el bucle nativo del video no dispara "ended", asi YouTube no salta a otro video
            if (window.__repetirUna) { if (!v.loop) v.loop = true; v.__loopNuestro = true; }
            else if (v.__loopNuestro) { v.loop = false; v.__loopNuestro = false; }
            else if (window.__modoLista && v.loop) v.loop = false;
          }, 1000);
        })();
    """.trimIndent()

    private val mono = Typeface.MONOSPACE
    private val monoNegrita = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun aviso(texto: String) {
        Toast.makeText(this, texto, Toast.LENGTH_SHORT).show()
    }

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

    // Tarjeta de lista (historial, listas, links de una lista) con accion opcional a la derecha
    private fun crearTarjeta(
        titulo: String,
        subtitulo: String?,
        accion: String?,
        alAccion: (() -> Unit)?,
        alTocar: () -> Unit
    ): LinearLayout {
        val textos = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@MainActivity).apply {
                text = titulo
                typeface = monoNegrita
                textSize = 14f
                setTextColor(colorBlanco)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            if (subtitulo != null) {
                addView(TextView(this@MainActivity).apply {
                    text = subtitulo
                    typeface = mono
                    textSize = 11f
                    setTextColor(colorGris)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(6), dp(10))
            background = GradientDrawable().apply {
                setColor(colorSuperficie)
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { alTocar() }
            addView(textos)
            if (accion != null && alAccion != null) {
                addView(TextView(this@MainActivity).apply {
                    text = accion
                    typeface = monoNegrita
                    textSize = 22f
                    setTextColor(colorVerde)
                    gravity = Gravity.CENTER
                    setPadding(dp(14), dp(4), dp(14), dp(4))
                    setOnClickListener { alAccion() }
                })
            }
        }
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

    // Convierte lo que se pega en un link reproducible (o null si no es de YouTube ni TikTok)
    private fun normalizarLink(texto: String): String? {
        val tiktok = regexTikTok.find(texto)?.value
        if (tiktok != null) return tiktok
        val id = regexYouTube.find(texto)?.groupValues?.get(1) ?: return null
        return "https://m.youtube.com/watch?v=$id"
    }

    // ---------- Historial ----------

    private fun leerHistorial(): MutableList<Entrada> {
        val lista = mutableListOf<Entrada>()
        try {
            val arr = JSONArray(prefs.getString("historial", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val u = o.getString("u")
                lista.add(Entrada(u, o.optString("t", u)))
            }
        } catch (e: Exception) {
        }
        return lista
    }

    private fun guardarHistorial(lista: List<Entrada>) {
        val arr = JSONArray()
        lista.take(50).forEach { arr.put(JSONObject().put("u", it.url).put("t", it.titulo)) }
        prefs.edit().putString("historial", arr.toString()).apply()
    }

    private fun agregarHistorial(url: String, titulo: String, pendiente: Boolean) {
        val lista = leerHistorial()
        val previo = lista.firstOrNull { it.url == url }
        lista.removeAll { it.url == url }
        lista.add(0, Entrada(url, previo?.titulo ?: titulo))
        guardarHistorial(lista)
        tituloPendiente = pendiente && previo == null
    }

    // ---------- Listas ----------

    private fun leerListas(): MutableList<Lista> {
        val res = mutableListOf<Lista>()
        var migrar = false // listas viejas sin id: se les asigna uno y se guardan
        try {
            val arr = JSONArray(prefs.getString("listas", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val items = mutableListOf<Entrada>()
                val ia = o.optJSONArray("items") ?: JSONArray()
                for (j in 0 until ia.length()) {
                    val e = ia.getJSONObject(j)
                    val u = e.getString("u")
                    items.add(Entrada(u, e.optString("t", u)))
                }
                val id = o.optLong("id", 0L)
                if (id == 0L) migrar = true
                res.add(if (id != 0L) Lista(o.getString("n"), items, id) else Lista(o.getString("n"), items))
            }
        } catch (e: Exception) {
        }
        if (migrar) guardarListas(res)
        return res
    }

    private fun guardarListas(listas: List<Lista>) {
        val arr = JSONArray()
        listas.forEach { l ->
            val ia = JSONArray()
            l.items.forEach { ia.put(JSONObject().put("u", it.url).put("t", it.titulo)) }
            arr.put(JSONObject().put("n", l.nombre).put("id", l.id).put("items", ia))
        }
        prefs.edit().putString("listas", arr.toString()).apply()
    }

    private fun guardarEnLista(indice: Int, url: String, titulo: String) {
        val listas = leerListas()
        if (indice !in listas.indices) return
        val l = listas[indice]
        if (l.items.any { it.url == url }) {
            aviso("Ya esta en \"${l.nombre}\"")
            return
        }
        l.items.add(Entrada(url, titulo))
        guardarListas(listas)
        aviso("Guardado en \"${l.nombre}\"")
        if (tabActual == 2) refrescarPanelHistorial()
    }

    // ---------- Favoritos (el corazon): canciones con su parte favorita ----------

    // fin = 0 significa la cancion completa
    private data class Favorito(val id: Long, val url: String, val titulo: String, val ini: Double, val fin: Double)

    // Los favoritos se reproducen como una lista mas, con este indice especial
    private val FAVORITOS = 1_000_000
    private var favSonando: Favorito? = null
    private var escucharCompleta = false
    private var marcandoRango = false

    private fun leerFavoritos(): MutableList<Favorito> {
        val res = mutableListOf<Favorito>()
        try {
            val arr = JSONArray(prefs.getString("favoritos", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val u = o.getString("u")
                res.add(Favorito(o.getLong("id"), u, o.optString("t", u), o.optDouble("a", 0.0), o.optDouble("b", 0.0)))
            }
        } catch (e: Exception) {
        }
        return res
    }

    private fun guardarFavoritos(favs: List<Favorito>) {
        val arr = JSONArray()
        favs.forEach {
            arr.put(JSONObject().put("id", it.id).put("u", it.url).put("t", it.titulo).put("a", it.ini).put("b", it.fin))
        }
        prefs.edit().putString("favoritos", arr.toString()).apply()
    }

    private fun listaDe(indice: Int): Lista? =
        if (indice == FAVORITOS) Lista(
            "Favoritos", leerFavoritos().map { Entrada(it.url, it.titulo) }.toMutableList(), -1L
        ) else leerListas().getOrNull(indice)

    // El rango que hay que respetar ahora mismo, o null si suena completa
    private fun rangoActivo(): Favorito? {
        if (listaActiva != FAVORITOS || escucharCompleta || marcandoRango) return null
        val f = favSonando ?: return null
        if (f.fin <= f.ini) return null
        if (!f.url.contains("tiktok.com") && claveActual() != f.url) return null
        return f
    }

    // Corta en el segundo de fin desde la misma pagina, asi funciona con la pantalla bloqueada
    private fun aplicarRango() {
        val f = rangoActivo()
        reproductor.ponerRango(f != null)
        val rango = if (f == null) "null" else
            "{a:${f.ini}, b:${f.fin}, id:'${regexYouTube.find(f.url)?.groupValues?.get(1) ?: ""}'}"
        val js = """
            (function() {
              if (window.__viejo) return;
              window.__rango = $rango;
              if (window.__rangoFix) return;
              window.__rangoFix = true;
              var avisado = false, ultimoAnuncio = 0;
              function revisar() {
                if (window.__viejo) return;
                if (document.querySelector('.ad-showing')) { ultimoAnuncio = Date.now(); return; }
                if (Date.now() - ultimoAnuncio < 2000) return;
                var v = document.querySelector('video, audio');
                if (!v || v.readyState < 1 || !isFinite(v.duration)) return;
                var p = window.__probar;
                if (p) {
                  if (v.currentTime >= p.b) { window.__probar = null; window.__pausaUsuario = true; v.pause(); }
                  return;
                }
                var r = window.__rango;
                if (!r) { avisado = false; return; }
                if (r.id && location.href.indexOf(r.id) < 0) return;
                var b = Math.min(r.b, v.duration - 0.4);
                if (v.currentTime < r.a - 1) { v.currentTime = r.a; avisado = false; return; }
                if (v.currentTime >= b) {
                  if (window.__repetirUna) { v.currentTime = r.a; return; }
                  if (avisado) return;
                  avisado = true;
                  v.pause();
                  try { PlayezApp.terminado(); } catch (e) {}
                }
              }
              document.addEventListener('timeupdate', revisar, true);
              setInterval(revisar, 300);
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    // Pone el ecualizador en la miniatura y el titulo en verde cuando esa tarjeta es la que suena
    private fun ponerEcualizador(tarjeta: LinearLayout, img: ImageView, esLaQueSuena: () -> Boolean) {
        val textos = (0 until tarjeta.childCount).map { tarjeta.getChildAt(it) }
            .filterIsInstance<LinearLayout>().firstOrNull()
        val titulo = textos?.getChildAt(0) as? TextView
        if (Build.VERSION.SDK_INT >= 23) {
            img.foreground = Ecualizador(resources.displayMetrics.density, esLaQueSuena) { activo ->
                titulo?.setTextColor(if (activo) colorVerde else colorBlanco)
            }
        }
    }

    private fun suenaLink(url: String): Boolean =
        claveMostrada?.let { it == url || urlParaGuardar(it) == url } ?: false

    private fun tiempo(s: Double): String = "%d:%02d".format(s.toInt() / 60, s.toInt() % 60)

    private fun textoRango(a: Double, b: Double): String =
        "♥ ${tiempo(a)} → ${tiempo(b)}  ·  ${tiempo(b - a)}"

    // Panel "Tu parte favorita": se marca el inicio y el final de lo que esta sonando
    private fun marcarParteFavorita(desdeAqui: Boolean = false) {
        val clave = claveMostrada ?: return
        val url = urlParaGuardar(clave)
        val titulo = tituloActual.ifEmpty { url }
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video, audio'); " +
                    "return v && isFinite(v.duration) && !document.querySelector('.ad-showing') ? [v.duration, v.currentTime] : null;})()"
        ) { res ->
            val medidas = try { JSONArray(res) } catch (e: Exception) { null }
            val total = medidas?.optDouble(0, 0.0) ?: 0.0
            val ibaEn = medidas?.optDouble(1, 0.0) ?: 0.0
            if (total <= 0 || claveMostrada != clave) {
                aviso("Espera a que cargue la cancion")
                return@evaluateJavascript
            }
            marcandoRango = true
            aplicarRango()
            var abierto = true
            val alCerrar = {
                abierto = false
                marcandoRango = false
                webView.evaluateJavascript("window.__probar = null;", null)
            }
            mostrarDialogo("Tu parte favorita", alCerrar) { caja, cerrar ->
                val barra = RangoView(this, total)
                val etiqueta = TextView(this).apply {
                    typeface = monoNegrita
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setTextColor(colorBlanco)
                    text = textoRango(0.0, total)
                }
                barra.alCambiar = { etiqueta.text = textoRango(barra.inicio, barra.fin) }
                if (desdeAqui) barra.ponerInicio(ibaEn)
                caja.addView(barra, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)))
                caja.addView(etiqueta)
                // Suena desde "desde" y se pausa al llegar al final marcado
                fun probar(desde: Double) {
                    webView.evaluateJavascript(
                        "(function(){var v=document.querySelector('video, audio'); if(!v) return;" +
                                "window.__probar={b:${minOf(barra.fin, total - 0.4)}}; window.__pausaUsuario=false;" +
                                "v.currentTime=$desde; v.play();})()", null
                    )
                }
                barra.alSoltar = { eraElFin ->
                    probar(if (eraElFin) maxOf(barra.inicio, barra.fin - 3) else barra.inicio)
                }
                caja.addView(filaBotones("Probar", "Guardar ♥", { probar(barra.inicio) }, {
                    val completa = barra.inicio < 1 && barra.fin > total - 1
                    val favs = leerFavoritos()
                    favs.add(
                        Favorito(
                            System.currentTimeMillis(), url, titulo,
                            if (completa) 0.0 else barra.inicio, if (completa) 0.0 else barra.fin
                        )
                    )
                    guardarFavoritos(favs)
                    aviso("Guardado en tu corazon")
                    cerrar()
                }))
                caja.addView(crearBoton("Cancelar", false).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                    setOnClickListener { cerrar() }
                })
                // La rayita blanca sigue a la cancion mientras el panel esta abierto
                val seguir = object : Runnable {
                    override fun run() {
                        if (!abierto) return
                        webView.evaluateJavascript(
                            "(function(){var v=document.querySelector('video, audio'); return v ? v.currentTime : 0;})()"
                        ) { t -> t?.toDoubleOrNull()?.let { barra.actual = it } }
                        reloj.postDelayed(this, 300)
                    }
                }
                reloj.post(seguir)
            }
        }
    }

    private fun mostrarFavoritos() {
        listaHistorial.removeAllViews()
        val favs = leerFavoritos()
        if (favs.isEmpty()) {
            listaHistorial.addView(textoVacio("Toca el corazon mientras suena una cancion para guardar tu parte favorita"))
            return
        }
        listaHistorial.addView(crearBoton("Reproducir mis partes", true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener { reproducirDeLista(FAVORITOS, 0, true) }
        })
        val columna = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        favs.forEachIndexed { j, f ->
            val sub = if (f.fin > f.ini) textoRango(f.ini, f.fin) else "♥ Completa"
            val tarjeta = crearTarjeta(tituloDe(f.url, f.titulo), sub, "x", {
                guardarFavoritos(leerFavoritos().filter { it.id != f.id })
                if (listaActiva == FAVORITOS) listaActiva = -1
                refrescarPanelHistorial()
            }) {
                reproducirDeLista(FAVORITOS, j, true)
            }
            val img = crearMiniatura()
            cargarMiniatura(f.url, img)
            ponerEcualizador(tarjeta, img) { listaActiva == FAVORITOS && favSonando?.id == f.id }
            tarjeta.addView(img, 0)
            tarjeta.setPadding(0, dp(10), dp(6), dp(10))
            tarjeta.addView(crearAsa(FAVORITOS, j, tarjeta, columna), 0)
            columna.addView(tarjeta)
        }
        listaHistorial.addView(columna)
    }

    private fun moverFavorito(desde: Int, hasta: Int) {
        val favs = leerFavoritos()
        if (desde == hasta || desde !in favs.indices || hasta !in favs.indices) return
        val actual = favs.getOrNull(posicionActiva)?.id
        val sonados = recorrido.mapNotNull { favs.getOrNull(it)?.id }
        favs.add(hasta, favs.removeAt(desde))
        guardarFavoritos(favs)
        if (listaActiva == FAVORITOS) {
            posicionActiva = favs.indexOfFirst { it.id == actual }
            recorrido.clear()
            sonados.forEach { id -> recorrido.add(favs.indexOfFirst { it.id == id }) }
        }
    }

    // ---------- Dialogos ----------

    // Dialogo con el estilo de la app: el contenido lo arma la funcion que se pasa
    private fun mostrarDialogo(
        titulo: String,
        alCerrar: () -> Unit = {},
        construir: (LinearLayout, () -> Unit) -> Unit
    ) {
        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(16))
        }
        val dialogo = AlertDialog.Builder(this).setView(caja).create()
        caja.addView(TextView(this).apply {
            text = titulo
            typeface = monoNegrita
            textSize = 18f
            setTextColor(colorVerde)
            setPadding(0, 0, 0, dp(12))
        })
        construir(caja) { dialogo.dismiss() }
        dialogo.window?.setBackgroundDrawable(GradientDrawable().apply {
            setColor(colorSuperficie)
            cornerRadius = dp(16).toFloat()
            setStroke(dp(2), colorVerde)
        })
        dialogo.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialogo.setOnDismissListener { alCerrar() }
        dialogo.show()
    }

    // Fila con dos botones: el de la izquierda con borde, el de la derecha relleno
    private fun filaBotones(textoNo: String, textoSi: String, no: () -> Unit, si: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
            addView(crearBoton(textoNo, false).apply {
                minimumWidth = 0
                minWidth = 0
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = dp(8) }
                setOnClickListener { no() }
            })
            addView(crearBoton(textoSi, true).apply {
                minimumWidth = 0
                minWidth = 0
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { si() }
            })
        }

    private fun pedirNombre(titulo: String, inicial: String, alAceptar: (String) -> Unit) {
        mostrarDialogo(titulo) { caja, cerrar ->
            val campo = crearCampo("Nombre de la lista")
            campo.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            campo.setText(inicial)
            campo.setSelection(campo.text.length)
            val aceptar: () -> Unit = {
                val n = campo.text.toString().trim()
                if (n.isEmpty()) {
                    aviso("Escribe un nombre")
                } else {
                    cerrar()
                    alAceptar(n)
                }
            }
            campo.setOnEditorActionListener { _, _, _ -> aceptar(); true }
            caja.addView(campo)
            caja.addView(filaBotones("Cancelar", "Aceptar", cerrar, aceptar))
        }
    }

    private fun nuevaListaYGuardar(url: String, titulo: String) {
        pedirNombre("Nueva lista", "") { n ->
            val listas = leerListas()
            listas.add(Lista(n, mutableListOf()))
            guardarListas(listas)
            guardarEnLista(listas.size - 1, url, titulo)
        }
    }

    // Pregunta en que lista guardar un link
    private fun elegirListaPara(url: String, titulo: String) {
        val listas = leerListas()
        if (listas.isEmpty()) {
            nuevaListaYGuardar(url, titulo)
            return
        }
        mostrarDialogo("Guardar en...") { caja, cerrar ->
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            listas.forEachIndexed { i, l ->
                col.addView(crearTarjeta(l.nombre, "${l.items.size} links", null, null) {
                    cerrar()
                    guardarEnLista(i, url, titulo)
                })
            }
            col.addView(crearTarjeta("+ Nueva lista", null, null, null) {
                cerrar()
                nuevaListaYGuardar(url, titulo)
            })
            val scroll = ScrollView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    if (listas.size > 5) dp(280) else LinearLayout.LayoutParams.WRAP_CONTENT
                )
                addView(col)
            }
            caja.addView(scroll)
            caja.addView(crearBoton("Cancelar", false).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                setOnClickListener { cerrar() }
            })
        }
    }

    private fun confirmarBorrarLista(indice: Int, nombre: String) {
        mostrarDialogo("Borrar lista") { caja, cerrar ->
            caja.addView(TextView(this).apply {
                text = "Se borrara \"$nombre\" con todos sus links."
                typeface = mono
                textSize = 13f
                setTextColor(colorBlanco)
            })
            caja.addView(filaBotones("Cancelar", "Borrar", cerrar) {
                cerrar()
                val listas = leerListas()
                if (indice in listas.indices) {
                    listaActiva = -1
                    archivoPortada(listas[indice]).delete()
                    listas.removeAt(indice)
                    guardarListas(listas)
                }
                listaAbierta = -1
                refrescarPanelHistorial()
            })
        }
    }

    // ---------- Panel Historial / Listas ----------

    // seccion: 0 = historial, 1 = listas, 2 = corazon (por definir). Los iconos van en este orden: listas, historial, corazon
    private fun pintarSecciones() {
        val orden = listOf(1, 0, 2, 3)
        iconosSeccion.forEachIndexed { k, img ->
            val activo = orden[k] == seccion
            img.setColorFilter(if (activo) colorVerde else colorGris)
            img.background = if (activo) GradientDrawable().apply {
                setColor(colorSuperficie)
                cornerRadius = dp(12).toFloat()
            } else null
        }
    }

    private fun refrescarPanelHistorial() {
        refrescarPerfil()
        pintarSecciones()
        when {
            seccion == 0 -> mostrarHistorial()
            seccion == 2 -> mostrarFavoritos()
            seccion == 3 -> wrapped.mostrar(listaHistorial)
            listaAbierta >= 0 -> {
                mostrarDetalleLista(listaAbierta)
                decorarDetalle(listaAbierta)
            }
            else -> {
                mostrarListas()
                decorarListas()
            }
        }
    }

    private fun textoVacio(texto: String): TextView = TextView(this).apply {
        text = texto
        typeface = mono
        textSize = 14f
        setTextColor(colorGris)
        setPadding(dp(4), dp(8), dp(4), dp(8))
    }

    private fun mostrarHistorial() {
        listaHistorial.removeAllViews()
        val lista = leerHistorial()
        if (lista.isEmpty()) {
            listaHistorial.addView(textoVacio("Aun no has reproducido nada"))
            return
        }
        listaHistorial.addView(crearBoton("Borrar historial", false).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener {
                prefs.edit().remove("historial").apply()
                aviso("Historial borrado")
                refrescarPanelHistorial()
            }
        })
        lista.forEach { e ->
            val tarjeta = crearTarjeta(tituloDe(e.url, e.titulo), e.url, "+", { elegirListaPara(e.url, e.titulo) }) {
                abrirDesdeHistorial(e.url)
            }
            if (normalizarLink(e.url) != null && !e.url.contains("/results")) {
                val img = crearMiniatura()
                cargarMiniatura(e.url, img)
                ponerEcualizador(tarjeta, img) { suenaLink(e.url) }
                tarjeta.addView(img, 0)
            }
            listaHistorial.addView(tarjeta)
        }
    }

    private fun mostrarListas() {
        listaHistorial.removeAllViews()
        listaHistorial.addView(crearBoton("Nueva lista", true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener {
                pedirNombre("Nueva lista", "") { n ->
                    val listas = leerListas()
                    listas.add(Lista(n, mutableListOf()))
                    guardarListas(listas)
                    refrescarPanelHistorial()
                }
            }
        })
        val listas = leerListas()
        if (listas.isEmpty()) {
            listaHistorial.addView(textoVacio("Aun no tienes listas. Crea una, o guarda un link con el + del historial."))
            return
        }
        listas.forEachIndexed { i, l ->
            val cuantos = if (l.items.size == 1) "1 link" else "${l.items.size} links"
            listaHistorial.addView(crearTarjeta(l.nombre, cuantos, null, null) {
                listaAbierta = i
                refrescarPanelHistorial()
            })
        }
    }

    private fun mostrarDetalleLista(indice: Int) {
        listaHistorial.removeAllViews()
        val listas = leerListas()
        if (indice !in listas.indices) {
            listaAbierta = -1
            mostrarListas()
            return
        }
        val l = listas[indice]

        listaHistorial.addView(TextView(this).apply {
            text = "< Listas"
            typeface = monoNegrita
            textSize = 14f
            setTextColor(colorVerde)
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnClickListener {
                listaAbierta = -1
                refrescarPanelHistorial()
            }
        })
        listaHistorial.addView(TextView(this).apply {
            text = l.nombre
            typeface = monoNegrita
            textSize = 18f
            setTextColor(colorBlanco)
            setPadding(dp(4), 0, dp(4), dp(8))
        })
        if (l.items.isNotEmpty()) {
            listaHistorial.addView(crearBoton("Reproducir lista", true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener { reproducirDeLista(indice, 0, true) }
            })
        }
        listaHistorial.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            addView(crearBoton("Renombrar", false).apply {
                minimumWidth = 0
                minWidth = 0
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = dp(8) }
                setOnClickListener {
                    pedirNombre("Renombrar lista", l.nombre) { n ->
                        val actuales = leerListas()
                        if (indice in actuales.indices) {
                            actuales[indice].nombre = n
                            guardarListas(actuales)
                        }
                        refrescarPanelHistorial()
                    }
                }
            })
            addView(crearBoton("Borrar lista", false).apply {
                minimumWidth = 0
                minWidth = 0
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { confirmarBorrarLista(indice, l.nombre) }
            })
        })

        if (l.items.isEmpty()) {
            listaHistorial.addView(textoVacio("Esta lista esta vacia. Guarda links con el + del historial o de Buscar."))
            return
        }
        l.items.forEachIndexed { j, e ->
            listaHistorial.addView(crearTarjeta(tituloDe(e.url, e.titulo), e.url, "x", {
                val actuales = leerListas()
                if (indice in actuales.indices && j in actuales[indice].items.indices) {
                    if (listaActiva == indice) listaActiva = -1
                    actuales[indice].items.removeAt(j)
                    guardarListas(actuales)
                }
                refrescarPanelHistorial()
            }) {
                reproducirDeLista(indice, j, true)
            })
        }
    }

    // ---------- Busqueda con tarjetas ----------

    private val uaEscritorio =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private lateinit var webBusqueda: WebView
    private lateinit var scrollResultados: ScrollView
    private lateinit var listaResultados: LinearLayout
    private var campoBusquedaRef: EditText? = null
    private var busquedaId = 0          // sube con cada busqueda, para ignorar respuestas viejas
    private var busquedaLista = false   // ya se mostraron los resultados de esta busqueda
    private var consultaActual = ""

    private data class Resultado(val id: String, val titulo: String, val canal: String, val duracion: String)

    // Saca los videos de los datos que YouTube trae dentro de la pagina de resultados (ytInitialData).
    // Entiende el formato clasico (videoRenderer...) y el nuevo (lockupViewModel).
    private val jsResultados = """
        (function() {
          var d = window.ytInitialData;
          if (!d) return null;
          var out = [], vistos = {};
          var saltar = { adSlotRenderer: 1, promotedSparklesWebRenderer: 1, searchPyvRenderer: 1,
                         promotedVideoRenderer: 1, displayAdRenderer: 1, promotedSparklesTextSearchRenderer: 1 };
          function txt(x) {
            if (!x) return '';
            if (typeof x === 'string') return x;
            if (x.simpleText) return x.simpleText;
            if (x.runs) return x.runs.map(function(r) { return r.text; }).join('');
            return '';
          }
          function g(o, p) {
            for (var i = 0; i < p.length; i++) { if (o == null) return null; o = o[p[i]]; }
            return o;
          }
          function recorre(n, prof) {
            if (!n || typeof n !== 'object' || prof > 40 || out.length >= 30) return;
            if (Array.isArray(n)) { for (var i = 0; i < n.length; i++) recorre(n[i], prof + 1); return; }
            var id = n.videoId;
            var tit = txt(n.title) || txt(n.headline);
            if (typeof id === 'string' && id.length === 11 && tit && !vistos[id] &&
                (n.lengthText || n.thumbnail || n.thumbnailOverlays)) {
              vistos[id] = 1;
              out.push({ i: id, t: tit,
                         c: txt(n.ownerText) || txt(n.longBylineText) || txt(n.shortBylineText),
                         d: txt(n.lengthText) });
              return;
            }
            var cid = n.contentId;
            if (typeof cid === 'string' && cid.length === 11 && !vistos[cid] &&
                (!n.contentType || String(n.contentType).indexOf('VIDEO') >= 0)) {
              var t2 = g(n, ['metadata', 'lockupMetadataViewModel', 'title', 'content']);
              if (t2) {
                var canal = '', dur = '';
                try { canal = g(n, ['metadata', 'lockupMetadataViewModel', 'metadata', 'contentMetadataViewModel',
                                    'metadataRows', 0, 'metadataParts', 0, 'text', 'content']) || ''; } catch (e) {}
                try {
                  var ov = g(n, ['contentImage', 'thumbnailViewModel', 'overlays']) || [];
                  for (var j = 0; j < ov.length; j++) {
                    var b = g(ov[j], ['thumbnailOverlayBadgeViewModel', 'thumbnailBadges', 0,
                                      'thumbnailBadgeViewModel', 'text']);
                    if (b) { dur = b; break; }
                  }
                } catch (e) {}
                vistos[cid] = 1;
                out.push({ i: cid, t: t2, c: canal, d: dur });
                return;
              }
            }
            for (var k in n) { if (saltar[k]) continue; recorre(n[k], prof + 1); }
          }
          recorre(d, 0);
          return JSON.stringify(out);
        })();
    """.trimIndent()

    @SuppressLint("SetJavaScriptEnabled")
    private fun crearBusqueda() {
        webBusqueda = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.blockNetworkImage = true // solo se leen datos, no hace falta bajar imagenes
            settings.mediaPlaybackRequiresUserGesture = true
            settings.userAgentString = uaEscritorio
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView, request: WebResourceRequest
                ): WebResourceResponse? {
                    val host = request.url.host ?: ""
                    val bloquear = hostsBloqueados.any { host.endsWith(it) } || host.endsWith("googlevideo.com")
                    return if (bloquear) WebResourceResponse("text/plain", "utf-8", "".byteInputStream()) else null
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView, request: WebResourceRequest
                ): Boolean {
                    val esquema = request.url.scheme
                    return esquema != "http" && esquema != "https"
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    leerResultados(busquedaId, 0)
                }
            }
        }
        listaResultados = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }
        scrollResultados = ScrollView(this).apply {
            setBackgroundColor(colorFondo)
            visibility = View.GONE
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            addView(listaResultados)
        }
        mostrarEstadoBusqueda("Busca una cancion o un artista")
    }

    private fun mostrarEstadoBusqueda(texto: String, reintentar: Boolean = false) {
        listaResultados.removeAllViews()
        listaResultados.addView(textoVacio(texto))
        if (reintentar) {
            listaResultados.addView(crearBoton("Reintentar", false).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
                setOnClickListener { if (consultaActual.isNotEmpty()) buscarTexto(consultaActual) }
            })
        }
    }

    private fun buscarTexto(consulta: String) {
        consultaActual = consulta
        busquedaLista = false
        val mia = ++busquedaId
        mostrarEstadoBusqueda("Buscando...")
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(scrollResultados.windowToken, 0)
        webBusqueda.loadUrl("https://www.youtube.com/results?search_query=" + Uri.encode(consulta))
        // Si en 15 segundos no llego nada, se avisa
        reloj.postDelayed({
            if (mia == busquedaId && !busquedaLista) {
                mostrarEstadoBusqueda("No se pudo cargar la busqueda. Revisa tu internet.", true)
            }
        }, 15000)
    }

    // Lee los resultados de la pagina; si todavia no estan, reintenta unos segundos
    private fun leerResultados(mia: Int, intento: Int) {
        if (mia != busquedaId || busquedaLista || mia == 0) return
        webBusqueda.evaluateJavascript(jsResultados) { res ->
            if (mia != busquedaId || busquedaLista) return@evaluateJavascript
            val lista = parsearResultados(res)
            if (lista.isNotEmpty()) {
                busquedaLista = true
                mostrarResultados(lista)
            } else if (intento < 12) {
                reloj.postDelayed({ leerResultados(mia, intento + 1) }, 500)
            } else {
                busquedaLista = true
                mostrarEstadoBusqueda("No se encontraron resultados, o YouTube cambio su pagina.", true)
            }
        }
    }

    private fun parsearResultados(res: String?): List<Resultado> {
        if (res == null || res == "null") return emptyList()
        return try {
            val texto = JSONTokener(res).nextValue() as? String ?: return emptyList()
            val arr = JSONArray(texto)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Resultado(o.getString("i"), o.getString("t"), o.optString("c"), o.optString("d"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun mostrarResultados(lista: List<Resultado>) {
        listaResultados.removeAllViews()
        lista.forEach { r ->
            val url = "https://m.youtube.com/watch?v=${r.id}"
            val subtitulo = listOf(r.canal, r.duracion).filter { it.isNotBlank() }.joinToString(" · ")
            val tarjeta = crearTarjeta(r.titulo, subtitulo.ifEmpty { null }, "+", {
                elegirListaPara(url, r.titulo)
            }) {
                reproducirResultado(r)
            }
            val img = crearMiniatura()
            cargarMiniatura(url, img)
            tarjeta.addView(img, 0)
            listaResultados.addView(tarjeta)
        }
        scrollResultados.scrollTo(0, 0)
    }

    private fun reproducirResultado(r: Resultado) {
        val url = "https://m.youtube.com/watch?v=${r.id}"
        listaActiva = -1
        agregarHistorial(url, r.titulo, false)
        tituloPendiente = false
        cargarUrl(url, uaOriginal)
        seleccionarTab(0)
    }

    // ---------- Portadas y orden de las listas ----------

    private val descargas = java.util.concurrent.Executors.newFixedThreadPool(3)

    private fun archivoPortada(lista: Lista) = File(filesDir, "lista_${lista.id}.jpg")

    private fun crearMiniatura(): ImageView = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setImageResource(R.mipmap.ic_launcher)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(8).toFloat())
            }
        }
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) }
    }

    // Caratula elegida por el usuario, o la miniatura del video (se guarda para no bajarla otra vez)
    private fun cargarMiniatura(url: String, img: ImageView) {
        val propia = archivoCaratula(url)
        val guardada = File(cacheDir, "mini_${url.hashCode()}.jpg")
        val archivo = if (propia.exists()) propia else guardada
        if (archivo.exists()) {
            val medidas = BitmapFactory.Options().apply { inSampleSize = if (archivo == propia) 4 else 1 }
            img.setImageBitmap(BitmapFactory.decodeFile(archivo.path, medidas))
            return
        }
        descargas.execute {
            val id = regexYouTube.find(url)?.groupValues?.get(1)
            val direccion = if (id != null) "https://i.ytimg.com/vi/$id/mqdefault.jpg"
            else descargar("https://www.tiktok.com/oembed?url=" + Uri.encode(url))?.let {
                try { JSONObject(String(it)).optString("thumbnail_url") } catch (e: Exception) { null }
            }
            val bytes = direccion.takeUnless { it.isNullOrBlank() }?.let { descargar(it) }
                ?: return@execute
            val imagen = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@execute
            try { guardada.writeBytes(bytes) } catch (e: Exception) { }
            runOnUiThread { img.setImageBitmap(imagen) }
        }
    }

    // En "Listas": pone la portada a cada tarjeta (la primera vista es el boton "Nueva lista")
    private fun decorarListas() {
        leerListas().forEachIndexed { i, l ->
            val tarjeta = listaHistorial.getChildAt(i + 1) as? LinearLayout ?: return@forEachIndexed
            val img = crearMiniatura()
            val portada = archivoPortada(l)
            if (portada.exists()) img.setImageBitmap(BitmapFactory.decodeFile(portada.path))
            else l.items.firstOrNull()?.let { cargarMiniatura(it.url, img) }
            tarjeta.addView(img, 0)
        }
    }

    // Dentro de una lista: boton de portada, miniaturas y el asa para arrastrar
    private fun decorarDetalle(indice: Int) {
        val lista = leerListas().getOrNull(indice) ?: return
        val cuantas = lista.items.size
        val primera = listaHistorial.childCount - maxOf(cuantas, 1)
        val tarjetas = (0 until cuantas).map { listaHistorial.getChildAt(primera + it) as LinearLayout }
        val columna = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tarjetas.forEachIndexed { j, tarjeta ->
            listaHistorial.removeView(tarjeta)
            columna.addView(tarjeta)
            val img = crearMiniatura()
            cargarMiniatura(lista.items[j].url, img)
            ponerEcualizador(tarjeta, img) {
                if (listaActiva >= 0) listaActiva == indice && posicionActiva == j
                else suenaLink(lista.items[j].url)
            }
            tarjeta.addView(img, 0)
            tarjeta.setPadding(0, dp(10), dp(6), dp(10))
            tarjeta.addView(crearAsa(indice, j, tarjeta, columna), 0)
        }
        listaHistorial.addView(crearBoton("Portada de la lista", false).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener {
                cambiarFoto("Portada de la lista", archivoPortada(lista)) {
                    // Se guarda para que la lista conserve su identificador
                    refrescarPanelHistorial()
                }
            }
        }, primera)
        if (cuantas > 0) listaHistorial.addView(columna)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun crearAsa(indice: Int, j: Int, tarjeta: View, columna: LinearLayout): TextView {
        var inicio = 0f
        var destino = j
        return TextView(this).apply {
            text = "≡"
            textSize = 22f
            setTextColor(colorGris)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            contentDescription = "Arrastrar para ordenar"
            setOnTouchListener { asa, ev ->
                val scroll = scrollPerfil
                val y = ev.rawY + scroll.scrollY
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        asa.parent.requestDisallowInterceptTouchEvent(true)
                        inicio = y
                        destino = j
                        tarjeta.elevation = dp(8).toFloat()
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dy = y - inicio
                        tarjeta.translationY = dy
                        val centro = tarjeta.top + tarjeta.height / 2 + dy
                        val vistas = (0 until columna.childCount).map { columna.getChildAt(it) }
                        destino = vistas.count { it !== tarjeta && it.top + it.height / 2 < centro }
                        val paso = (tarjeta.height + dp(8)).toFloat()
                        vistas.forEachIndexed { k, v ->
                            if (v !== tarjeta) v.translationY =
                                if (k > j && k <= destino) -paso
                                else if (k < j && k >= destino) paso else 0f
                        }
                        // Cerca del borde, la pantalla se desplaza sola
                        val lugar = IntArray(2)
                        scroll.getLocationOnScreen(lugar)
                        if (ev.rawY < lugar[1] + dp(60)) scroll.scrollBy(0, -dp(10))
                        else if (ev.rawY > lugar[1] + scroll.height - dp(60)) scroll.scrollBy(0, dp(10))
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        if (ev.actionMasked == android.view.MotionEvent.ACTION_UP) moverEnLista(indice, j, destino)
                        scroll.post { refrescarPanelHistorial() }
                    }
                }
                true
            }
        }
    }

    private fun moverEnLista(indice: Int, desde: Int, hasta: Int) {
        if (indice == FAVORITOS) {
            moverFavorito(desde, hasta)
            return
        }
        val listas = leerListas()
        val items = listas.getOrNull(indice)?.items ?: return
        if (desde == hasta || desde !in items.indices || hasta !in items.indices) return
        // Si esta sonando, se recuerda cual era cada una para no perder el lugar
        val actual = items.getOrNull(posicionActiva)?.url
        val sonadas = recorrido.mapNotNull { items.getOrNull(it)?.url }
        items.add(hasta, items.removeAt(desde))
        guardarListas(listas)
        if (listaActiva == indice) {
            posicionActiva = items.indexOfFirst { it.url == actual }
            recorrido.clear()
            sonadas.forEach { u -> recorrido.add(items.indexOfFirst { it.url == u }) }
        }
    }

    // ---------- Seguir donde te quedaste ----------

    // Segundo al que hay que volver cuando cargue lo ultimo que sonaba
    private var reanudarEn: Double? = null
    private var cargaMs = 0L

    private fun seguirDonde() {
        // Justo despues de cargar, la pagina anterior aun puede estar viva: no se guarda ni se mueve nada
        if (System.currentTimeMillis() - cargaMs < 2500) return
        if (claveActual() == null) return
        val js = "(function(){var v=document.querySelector('video, audio'); " +
                "if(!v || v.readyState < 1 || !isFinite(v.duration) || document.querySelector('.ad-showing')) return null; " +
                "return JSON.stringify({t:v.currentTime, d:v.duration});})()"
        webView.evaluateJavascript(js) { res ->
            try {
                val texto = JSONTokener(res).nextValue() as? String ?: return@evaluateJavascript
                val o = JSONObject(texto)
                val segundo = reanudarEn
                if (segundo != null) {
                    reanudarEn = null
                    // Queda en pausa en el mismo punto, para que no suene solo al abrir
                    val destino = if (segundo < o.getDouble("d") - 5) segundo else 0.0
                    webView.evaluateJavascript(
                        "(function(){var v=document.querySelector('video, audio'); " +
                                "window.__pausaUsuario=true; v.currentTime=$destino; v.pause();})()", null
                    )
                } else {
                    prefs.edit()
                        .putString("ultimo_url", urlPedida)
                        .putFloat("ultimo_segundo", o.getDouble("t").toFloat())
                        .putLong("ultimo_lista", listaDe(listaActiva)?.id ?: 0L)
                        .putLong("ultimo_fav", if (listaActiva == FAVORITOS) favSonando?.id ?: 0L else 0L)
                        .apply()
                }
            } catch (e: Exception) {
            }
        }
    }

    private fun reanudar() {
        val url = prefs.getString("ultimo_url", null) ?: return
        if (normalizarLink(url) == null || url.contains("/results")) return
        val segundo = prefs.getFloat("ultimo_segundo", 0f).toDouble()
        val idLista = prefs.getLong("ultimo_lista", 0L)
        val listas = leerListas()
        val indice = listas.indexOfFirst { it.id == idLista }
        val posicion = listas.getOrNull(indice)?.items?.indexOfFirst { it.url == url } ?: -1
        if (posicion >= 0) {
            listaActiva = indice
            posicionActiva = posicion
            recorrido.clear()
            recorrido.add(posicion)
        }
        if (idLista == -1L) {
            val favs = leerFavoritos()
            val k = favs.indexOfFirst { it.id == prefs.getLong("ultimo_fav", 0L) }
            if (k >= 0) {
                listaActiva = FAVORITOS
                posicionActiva = k
                favSonando = favs[k]
                recorrido.clear()
                recorrido.add(k)
            }
        }
        cargarUrl(url, uaPara(url))
        reanudarEn = segundo
    }

    private fun refrescarPerfil() {
        val n = leerHistorial().size
        val m = leerListas().size
        val a = if (n == 1) "1 elemento en el historial" else "$n elementos en el historial"
        val b = if (m == 1) "1 lista" else "$m listas"
        textoConteo.text = b
    }

    private fun abrirDesdeHistorial(url: String) {
        // Las busquedas viejas del historial se vuelven a hacer con las tarjetas
        if (url.contains("/results?search_query=")) {
            val q = Uri.parse(url).getQueryParameter("search_query") ?: return
            seleccionarTab(1)
            campoBusquedaRef?.setText(q)
            buscarTexto(q)
            return
        }
        listaActiva = -1
        seleccionarTab(0)
        tituloPendiente = false
        cargarUrl(url, if (url.contains("tiktok.com")) uaChrome() else uaOriginal)
    }

    private fun uaPara(url: String): String = if (url.contains("tiktok.com")) uaChrome() else uaOriginal

    // Reproduce un link de una lista y deja esa lista activa para seguir con el siguiente
    private fun reproducirDeLista(indiceLista: Int, posicion: Int, irAInicio: Boolean) {
        val lista = listaDe(indiceLista) ?: return
        val items = lista.items
        if (posicion !in items.indices) return
        favSonando = if (indiceLista == FAVORITOS) leerFavoritos().getOrNull(posicion) else null
        escucharCompleta = false
        listaActiva = indiceLista
        posicionActiva = posicion
        if (irAInicio) {
            recorrido.clear()
            seleccionarTab(0)
        }
        if (recorrido.lastOrNull() != posicion) recorrido.add(posicion)
        tituloPendiente = false
        val url = items[posicion].url
        aviso("${lista.nombre}: ${posicion + 1} de ${items.size}")
        cargarUrl(url, uaPara(url))
    }

    // Que posicion de la lista toca despues (null si ya no queda ninguna)
    private fun posicionSiguiente(total: Int): Int? {
        if (total == 0) return null
        val repetir = bucleEfectivo() == 1
        if (!prefs.getBoolean("aleatorio", false)) {
            val n = posicionActiva + 1
            return if (n < total) n else if (repetir) 0 else null
        }
        var pendientes = (0 until total).filter { it !in recorrido }
        if (pendientes.isEmpty()) {
            if (!repetir) return null
            recorrido.clear()
            pendientes = (0 until total).filter { total == 1 || it != posicionActiva }
        }
        return pendientes.random()
    }

    // Cuando termina un video de la lista, pasa al siguiente
    private fun reproducirSiguiente() {
        if (listaActiva < 0) return
        val ahora = System.currentTimeMillis()
        if (ahora - ultimoFin < 3000) return
        ultimoFin = ahora
        val lista = listaDe(listaActiva)
        if (lista == null || lista.items.isEmpty()) {
            listaActiva = -1
            return
        }
        val siguiente = posicionSiguiente(lista.items.size)
        if (siguiente == null) {
            aviso("Fin de la lista")
            listaActiva = -1
            posicionActiva = -1
            return
        }
        reproducirDeLista(listaActiva, siguiente, false)
    }

    // La pagina avisa por aqui cuando termina el video o la musica
    private inner class PuenteJs {
        @JavascriptInterface
        fun terminado() {
            runOnUiThread { reproducirSiguiente() }
        }
    }

    private fun cargarUrl(url: String, ua: String) {
        iniciarServicio()
        urlPedida = url
        reanudarEn = null
        cargaMs = System.currentTimeMillis()
        // La pagina que se va ya no debe cortar ni saltar nada
        webView.evaluateJavascript("window.__viejo = true;", null)
        webView.settings.userAgentString = ua
        webView.loadUrl(url)
    }

    // ---------- Reproductor de audio ----------

    // Identifica lo que hay cargado; null si no es un video (por ejemplo, resultados de busqueda)
    private fun claveActual(): String? {
        val url = webView.url ?: return null
        val id = regexYouTube.find(url)?.groupValues?.get(1)
        if (id != null) return "https://m.youtube.com/watch?v=$id"
        return if (url.contains("tiktok.com/")) url.substringBefore('?') else null
    }

    // Link que se guarda en las listas
    private fun urlParaGuardar(clave: String): String =
        if (clave.contains("tiktok.com") && urlPedida.contains("tiktok.com")) urlPedida else clave

    private fun mostrarSegunEstado(clave: String?) {
        val enInicio = tabActual == 0 && clave != null
        reproductor.visibility = if (enInicio) View.VISIBLE else View.GONE
    }

    private fun refrescarReproductor() {
        val clave = claveActual()
        mostrarSegunEstado(clave)
        if (clave == null) {
            claveMostrada = null
            return
        }
        if (clave != claveMostrada) {
            claveMostrada = clave
            tituloActual = ""
            nombreOriginal = ""
            canalOriginal = ""
            imagenOriginal = null
            reproductor.reiniciar(clave.hashCode())
            cargarInfo(clave)
        }
        aplicarBucle()
        if (reproductor.visibility != View.VISIBLE) return
        val guardar = urlParaGuardar(clave)
        val misPartes = leerFavoritos().filter { it.url == guardar }
        reproductor.ponerFavorito(misPartes.isNotEmpty())
        reproductor.partesFavoritas = if (rangoActivo() != null) emptyList()
        else misPartes.filter { it.fin > it.ini }.map { it.ini to it.fin }
        val js = "(function(){var v=document.querySelector('video, audio'); if(!v) return null; " +
                "return JSON.stringify({t:v.currentTime, d:isFinite(v.duration)?v.duration:0, p:v.paused});})()"
        webView.evaluateJavascript(js) { res ->
            try {
                val texto = JSONTokener(res).nextValue() as? String ?: return@evaluateJavascript
                val o = JSONObject(texto)
                val r = rangoActivo()
                if (r == null) reproductor.actualizar(o.optDouble("t", 0.0), o.optDouble("d", 0.0), o.optBoolean("p"))
                else reproductor.actualizar(
                    (o.optDouble("t", 0.0) - r.ini).coerceIn(0.0, r.fin - r.ini), r.fin - r.ini, o.optBoolean("p")
                )
            } catch (e: Exception) {
            }
        }
    }

    private fun descargar(direccion: String): ByteArray? = try {
        val con = URL(direccion).openConnection() as HttpURLConnection
        con.connectTimeout = 6000
        con.readTimeout = 6000
        con.inputStream.use { it.readBytes() }
    } catch (e: Exception) {
        null
    }

    // Pide titulo, canal y miniatura (oEmbed) sin trabar la pantalla
    private fun cargarInfo(clave: String) {
        val esTikTok = clave.contains("tiktok.com")
        val respaldo = leerHistorial().firstOrNull { it.url == clave || it.url == urlPedida }?.titulo
        Thread {
            val base = if (esTikTok) "https://www.tiktok.com/oembed?url="
            else "https://www.youtube.com/oembed?format=json&url="
            val datos = descargar(base + Uri.encode(clave))?.let {
                try { JSONObject(String(it)) } catch (e: Exception) { null }
            }
            val nombre = datos?.optString("title").takeUnless { it.isNullOrBlank() }
                ?: respaldo ?: "Sin titulo"
            val canal = datos?.optString("author_name").takeUnless { it.isNullOrBlank() }
                ?: if (esTikTok) "TikTok" else "YouTube"
            val grande = regexYouTube.find(clave)?.let {
                descargar("https://i.ytimg.com/vi/${it.groupValues[1]}/maxresdefault.jpg")
            }
            val bytes = grande ?: datos?.optString("thumbnail_url")
                .takeUnless { it.isNullOrBlank() }?.let { descargar(it) }
            val imagen = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            runOnUiThread {
                if (clave == claveMostrada) {
                    nombreOriginal = nombre
                    canalOriginal = canal
                    imagenOriginal = imagen
                    mostrarInfo(clave)
                }
            }
        }.start()
    }

    // Modo de bucle guardado; "repetir lista" no aplica si no hay una lista sonando
    private fun bucleEfectivo(): Int {
        val modo = prefs.getInt("bucle", 0)
        return if (modo == 1 && listaActiva < 0) 0 else modo
    }

    // Le avisa a la pagina si debe repetir el video actual
    private fun aplicarBucle() {
        val modo = bucleEfectivo()
        reproductor.ponerBucle(modo)
        webView.evaluateJavascript("window.__repetirUna = ${modo == 2};", null)
        aplicarRango()
    }

    // ---------- Editar titulo, artista y caratula ----------

    private fun leerEdiciones(): JSONObject = try {
        JSONObject(prefs.getString("ediciones", null) ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    // Titulo editado por el usuario, o el que ya tenia
    private fun tituloDe(url: String, titulo: String): String =
        leerEdiciones().optJSONObject(url)?.optString("t").takeUnless { it.isNullOrBlank() } ?: titulo

    private fun archivoCaratula(clave: String) = File(filesDir, "caratula_${clave.hashCode()}.jpg")

    // Muestra lo que suena aplicando los cambios guardados
    private fun mostrarInfo(clave: String) {
        val e = leerEdiciones().optJSONObject(clave)
        val nombre = e?.optString("t").takeUnless { it.isNullOrBlank() } ?: nombreOriginal
        val canal = e?.optString("a").takeUnless { it.isNullOrBlank() } ?: canalOriginal
        val archivo = archivoCaratula(clave)
        val propia = if (archivo.exists()) BitmapFactory.decodeFile(archivo.path) else null
        tituloActual = nombre
        reproductor.ponerInfo(nombre, canal)
        reproductor.ponerPortada(propia ?: imagenOriginal)
        Medios.artista = canal
        Medios.portada = reducir(propia ?: imagenOriginal)
    }

    // Lee una imagen de la galeria reducida para que no ocupe mucho
    private fun leerImagen(uri: Uri): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                val mayor = maxOf(info.size.width, info.size.height)
                d.setTargetSampleSize(maxOf(1, mayor / 1000))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val medidas = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, medidas) }
            val opciones = BitmapFactory.Options().apply {
                inSampleSize = maxOf(1, maxOf(medidas.outWidth, medidas.outHeight) / 1000)
            }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opciones) }
        }
    } catch (e: Exception) {
        null
    }

    private fun editarActual() {
        val clave = claveMostrada ?: return
        if (nombreOriginal.isEmpty()) {
            aviso("Espera a que cargue")
            return
        }
        // Se guarda tambien con el link pegado, para que se vea en el historial y las listas
        val claves = setOf(clave, urlParaGuardar(clave))
        val actual = leerEdiciones().optJSONObject(clave)
        var nueva: Bitmap? = null

        fun terminar() {
            alElegirImagen = null
            if (claveMostrada == clave) mostrarInfo(clave)
            if (tabActual == 2) refrescarPanelHistorial()
        }

        mostrarDialogo("Editar") { caja, cerrar ->
            fun campo(pista: String, valor: String) = crearCampo(pista).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setText(valor)
            }
            fun ancho() = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }

            val campoTitulo = campo("Titulo", tituloActual)
            val campoArtista = campo(
                "Artista", actual?.optString("a").takeUnless { it.isNullOrBlank() } ?: canalOriginal
            )
            caja.addView(campoTitulo)
            caja.addView(campoArtista)

            val elegir = crearBoton("Elegir caratula de la galeria", false)
            elegir.layoutParams = ancho()
            elegir.setOnClickListener {
                alElegirImagen = { imagen ->
                    nueva = imagen
                    elegir.text = "Caratula elegida ✓"
                }
                selectorImagen.launch("image/*")
            }
            caja.addView(elegir)

            caja.addView(crearBoton("Restaurar original", false).apply {
                layoutParams = ancho()
                setOnClickListener {
                    val todas = leerEdiciones()
                    claves.forEach {
                        todas.remove(it)
                        archivoCaratula(it).delete()
                    }
                    prefs.edit().putString("ediciones", todas.toString()).apply()
                    cerrar()
                    terminar()
                }
            })

            caja.addView(filaBotones("Cancelar", "Guardar", {
                alElegirImagen = null
                cerrar()
            }) {
                val t = campoTitulo.text.toString().trim()
                val a = campoArtista.text.toString().trim()
                val todas = leerEdiciones()
                claves.forEach { c ->
                    val o = JSONObject()
                    if (t != nombreOriginal) o.put("t", t)
                    if (a != canalOriginal) o.put("a", a)
                    todas.put(c, o)
                    nueva?.let { imagen ->
                        try {
                            archivoCaratula(c).outputStream().use {
                                imagen.compress(Bitmap.CompressFormat.JPEG, 90, it)
                            }
                        } catch (e: Exception) {
                            aviso("No se pudo guardar la caratula")
                        }
                    }
                }
                prefs.edit().putString("ediciones", todas.toString()).apply()
                cerrar()
                terminar()
            })
        }
    }

    private fun construirReproductor() {
        reproductor = ReproductorAudio(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            // Cambia entre apagado, repetir lista y repetir una (sin lista se salta "repetir lista")
            alBucle = {
                val nuevo = when (bucleEfectivo()) {
                    0 -> if (listaActiva >= 0) 1 else 2
                    1 -> 2
                    else -> 0
                }
                prefs.edit().putInt("bucle", nuevo).apply()
                aplicarBucle()
                aviso(listOf("Bucle desactivado", "Repitiendo la lista", "Repitiendo una")[nuevo])
            }
            alAleatorio = {
                val activo = !prefs.getBoolean("aleatorio", false)
                prefs.edit().putBoolean("aleatorio", activo).apply()
                ponerAleatorio(activo)
                aviso(
                    if (!activo) "Aleatorio desactivado"
                    else if (listaActiva >= 0) "Aleatorio activado"
                    else "Aleatorio activado (se usa en las listas)"
                )
            }
            ponerAleatorio(prefs.getBoolean("aleatorio", false))
            alEditar = { editarActual() }
            alPlayPausa = {
                webView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video, audio'); if(!v) return;" +
                            "if(v.paused){window.__pausaUsuario=false; v.play();}" +
                            "else{window.__pausaUsuario=true; v.pause();}})()", null
                )
            }
            alSaltar = { parte ->
                webView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video, audio'); " +
                            "if(v && isFinite(v.duration)) v.currentTime = " +
                            (rangoActivo()?.let { "${it.ini} + ${(it.fin - it.ini - 1) * parte}" }
                                ?: "v.duration * $parte") + ";})()", null
                )
            }
            // Dentro de una lista cambia de link; fuera de ella, "anterior" empieza de nuevo
            alAnterior = {
                if (listaActiva >= 0 && prefs.getBoolean("aleatorio", false) && recorrido.size > 1) {
                    // En aleatorio vuelve a la que sono antes
                    recorrido.removeAt(recorrido.lastIndex)
                    reproducirDeLista(listaActiva, recorrido.last(), false)
                } else if (listaActiva >= 0 && !prefs.getBoolean("aleatorio", false) && posicionActiva > 0) {
                    reproducirDeLista(listaActiva, posicionActiva - 1, false)
                } else {
                    alSaltar(0f)
                }
            }
            alSiguiente = {
                val cuantos = listaDe(listaActiva)?.items?.size ?: 0
                val n = if (listaActiva >= 0) posicionSiguiente(cuantos) else null
                if (n != null) {
                    reproducirDeLista(listaActiva, n, false)
                } else {
                    aviso("No hay siguiente en una lista")
                }
            }
            alFavorito = { marcarParteFavorita() }
            alDobleToque = { marcarParteFavorita(desdeAqui = true) }
            // Se revisa sin tocar nada, para que la caratula rebote si no hay a donde ir
            puedeSiguiente = {
                val total = listaDe(listaActiva)?.items?.size ?: 0
                listaActiva >= 0 && total > 0 && (bucleEfectivo() == 1 ||
                        if (prefs.getBoolean("aleatorio", false)) (0 until total).any { it !in recorrido }
                        else posicionActiva + 1 < total)
            }
            alGuardarLista = {
                claveMostrada?.let {
                    val url = urlParaGuardar(it)
                    elegirListaPara(url, tituloActual.ifEmpty { url })
                }
            }
            alCompleta = {
                escucharCompleta = true
                aplicarRango()
                aviso("Escuchando la cancion completa")
            }
        }
    }

    // ---------- Barra de pestanas ----------

    private fun crearTab(icono: Int, descripcion: String, indice: Int): FrameLayout {
        val img = ImageView(this).apply {
            setImageResource(icono)
            contentDescription = descripcion
            setPadding(dp(9), dp(9), dp(9), dp(9))
            layoutParams = FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER)
        }
        iconosTab.add(img)
        return FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            addView(img)
            setOnClickListener { seleccionarTab(indice) }
        }
    }

    private fun pintarTabs() {
        iconosTab.forEachIndexed { i, img ->
            if (i == tabActual) {
                img.background = GradientDrawable().apply {
                    setColor(colorVerde)
                    cornerRadius = dp(14).toFloat()
                }
                img.setColorFilter(colorFondo)
            } else {
                img.background = null
                img.setColorFilter(colorTabInactivo)
            }
        }
    }

    private fun seleccionarTab(i: Int) {
        tabActual = i
        barraLink.visibility = if (i == 1) View.VISIBLE else View.GONE
        barraBusqueda.visibility = if (i == 1) View.VISIBLE else View.GONE
        panelPerfil.visibility = if (i == 2) View.VISIBLE else View.GONE
        scrollResultados.visibility = if (i == 1) View.VISIBLE else View.GONE
        if (i == 2) refrescarPanelHistorial()
        pintarTabs()
        refrescarMini()
        mostrarSegunEstado(claveActual())
        webView.windowToken?.let {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(it, 0)
        }
    }

    private fun crearSeccion(texto: String, alTocar: () -> Unit): TextView = TextView(this).apply {
        text = texto
        typeface = monoNegrita
        textSize = 14f
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(10), dp(8), dp(10))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        setOnClickListener { alTocar() }
    }

    // Biblioteca dentro del perfil: tres iconos (listas, historial, corazon) y debajo su contenido
    private fun construirPanelHistorial() {
        listaHistorial = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(12))
        }
        fun icono(recurso: Int, descripcion: String, valor: Int): ImageView = ImageView(this).apply {
            setImageResource(recurso)
            contentDescription = descripcion
            setPadding(dp(11), dp(11), dp(11), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            setOnClickListener {
                seccion = valor
                listaAbierta = -1
                refrescarPanelHistorial()
            }
        }
        iconosSeccion.clear()
        iconosSeccion.add(icono(R.drawable.ic_sec_lista, "Listas", 1))
        iconosSeccion.add(icono(R.drawable.ic_tab_history, "Historial", 0))
        iconosSeccion.add(icono(R.drawable.ic_sec_corazon, "Favoritos", 2))
        iconosSeccion.add(icono(R.drawable.ic_sec_wrapped, "Wrapped", 3))
        selectorSeccion = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(12), dp(4), dp(12), dp(8)) }
            iconosSeccion.forEach { addView(it) }
        }
    }

    // Banner o foto de perfil: elegir una imagen de la galeria o quitarla
    private fun cambiarFoto(titulo: String, archivo: File, alCambiar: () -> Unit) {
        mostrarDialogo(titulo) { caja, cerrar ->
            fun opcion(texto: String, relleno: Boolean, accion: () -> Unit) =
                crearBoton(texto, relleno).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                    setOnClickListener {
                        cerrar()
                        accion()
                    }
                }
            caja.addView(opcion("Elegir de la galeria", true) {
                alElegirImagen = { imagen ->
                    try {
                        archivo.outputStream().use { imagen.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    } catch (e: Exception) {
                        aviso("No se pudo guardar la imagen")
                    }
                    alCambiar()
                }
                selectorImagen.launch("image/*")
            })
            if (archivo.exists()) {
                caja.addView(opcion("Quitar imagen", false) {
                    archivo.delete()
                    alCambiar()
                })
            }
            caja.addView(opcion("Cancelar", false) {})
        }
    }

    private fun construirPanelPerfil() {
        textoConteo = TextView(this).apply {
            typeface = mono
            textSize = 13f
            setTextColor(colorGris)
            setPadding(dp(16), dp(4), dp(16), 0)
        }

        // Cabecera: banner a todo el ancho y la foto redonda encima, a la derecha
        val archivoBanner = File(filesDir, "perfil_banner.jpg")
        val archivoFoto = File(filesDir, "perfil_foto.jpg")
        val banner = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(colorSuperficie)
            contentDescription = "Banner"
        }
        val pistaBanner = TextView(this).apply {
            text = "Toca para poner un banner"
            typeface = mono
            textSize = 12f
            setTextColor(colorGris)
            gravity = Gravity.CENTER
        }
        val letra = TextView(this).apply {
            text = "P"
            typeface = monoNegrita
            textSize = 38f
            setTextColor(colorVerde)
            gravity = Gravity.CENTER
        }
        val foto = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }
        fun pintarFotos() {
            val b = if (archivoBanner.exists()) BitmapFactory.decodeFile(archivoBanner.path) else null
            banner.setImageBitmap(b)
            pistaBanner.visibility = if (b == null) View.VISIBLE else View.GONE
            val f = if (archivoFoto.exists()) BitmapFactory.decodeFile(archivoFoto.path) else null
            foto.setImageBitmap(f)
            letra.visibility = if (f == null) View.VISIBLE else View.GONE
        }
        banner.setOnClickListener { cambiarFoto("Banner", archivoBanner) { pintarFotos() } }
        val avatar = FrameLayout(this).apply {
            contentDescription = "Foto de perfil"
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorSuperficie)
                setStroke(dp(3), colorVerde)
            }
            addView(letra, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
            addView(foto, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
            setOnClickListener { cambiarFoto("Foto de perfil", archivoFoto) { pintarFotos() } }
        }
        val cabecera = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(205))
            addView(banner, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(150)))
            addView(pistaBanner, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(150)))
            // Degradado que desvanece el borde de abajo del banner hacia el fondo
            addView(View(this@MainActivity).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.TRANSPARENT, colorFondo)
                )
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(70)).apply {
                topMargin = dp(80)
            })
            addView(avatar, FrameLayout.LayoutParams(dp(110), dp(110), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(95)
                marginEnd = dp(16)
            })
        }
        pintarFotos()

        val nombre = TextView(this).apply {
            text = "Playez"
            typeface = monoNegrita
            textSize = 20f
            setTextColor(colorBlanco)
            setPadding(dp(16), 0, dp(16), 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            // Sube el nombre (y todo lo que va debajo) para que quede al lado de la foto
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(-42)
                marginEnd = dp(130) // deja libre el lugar de la foto
            }
        }
        // (el boton "Borrar historial" ahora esta dentro de la seccion Historial)
        panelPerfil = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorFondo)
            visibility = View.GONE
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            val contenido = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(cabecera)
                addView(nombre)
                addView(textoConteo)
                addView(selectorSeccion)
                addView(listaHistorial)
            }
            scrollPerfil = ScrollView(this@MainActivity).apply { addView(contenido) }
            addView(scrollPerfil, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT
            ))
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

        // Pestana Buscar (arriba): pegar link de YouTube o TikTok, con "x" para borrarlo,
        // boton + para guardarlo en una lista y boton de play para reproducirlo
        barraLink = crearFila(12, 10)
        val campo = crearCampo("Pega un link de YouTube o TikTok").apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(14), dp(10), dp(40), dp(10))
        }
        val botonLimpiar = ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            setColorFilter(colorGris)
            contentDescription = "Borrar lo pegado"
            setPadding(dp(6), dp(6), dp(6), dp(6))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                dp(32), dp(32), Gravity.END or Gravity.CENTER_VERTICAL
            ).apply { marginEnd = dp(6) }
            setOnClickListener { campo.setText("") }
        }
        campo.doAfterTextChanged {
            botonLimpiar.visibility = if (it.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        val contenedorCampo = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = dp(10) }
            addView(campo)
            addView(botonLimpiar)
        }
        val botonGuardar = crearBoton("+", false).apply {
            minimumWidth = dp(44)
            minWidth = dp(44)
            textSize = 20f
            setPadding(0, 0, 0, 0)
            contentDescription = "Guardar en una lista"
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) }
        }
        val boton = ImageView(this).apply {
            setImageResource(R.drawable.ic_play)
            setColorFilter(colorFondo)
            contentDescription = "Reproducir"
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                setColor(colorVerde)
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        barraLink.addView(contenedorCampo)
        barraLink.addView(botonGuardar)
        barraLink.addView(boton)

        // Pestana Buscar (abajo)
        barraBusqueda = crearFila(12, 10)
        val campoBusqueda = crearCampo("Buscar en YouTube")
        campoBusquedaRef = campoBusqueda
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
            addJavascriptInterface(this@MainActivity.PuenteJs(), "PlayezApp")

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

                // Evita que TikTok intente abrir su app con esquemas propios (tiktok://, snssdk...)
                override fun shouldOverrideUrlLoading(
                    view: WebView, request: WebResourceRequest
                ): Boolean {
                    val esquema = request.url.scheme
                    return esquema != "http" && esquema != "https"
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    view.evaluateJavascript(jsSiempreVisible, null)
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    view.evaluateJavascript(jsSiempreVisible, null)
                    view.evaluateJavascript(jsSaltaAnuncios, null)
                    view.evaluateJavascript("window.__modoLista = " + (listaActiva >= 0) + ";", null)
                    view.evaluateJavascript(jsFinVideo, null)
                    aplicarBucle()
                    if (url?.contains("tiktok.com") == true) view.evaluateJavascript(jsTikTok, null)
                    if (url?.contains("youtube.com") == true) view.evaluateJavascript(jsActivarSonido, null)
                }
            }

            // Guarda el titulo de la pagina en el historial
            webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!tituloPendiente) return
                    val t = title?.trim() ?: return
                    if (t.isEmpty() || t.startsWith("http") || t == "YouTube" ||
                        t.contains("Make Your Day", true)
                    ) return
                    val lista = leerHistorial()
                    if (lista.isNotEmpty()) {
                        lista[0].titulo = t.removeSuffix(" - YouTube").trim()
                        guardarHistorial(lista)
                        tituloPendiente = false
                    }
                }
            }
        }

        uaOriginal = webView.settings.userAgentString

        // Resultados de busqueda con el estilo de la app: se leen con un WebView aparte y escondido,
        // asi el que reproduce no se toca y la musica no se corta al buscar
        crearBusqueda()
        val zonaWeb = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            webView.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            addView(webView)
            addView(scrollResultados)
        }

        // Panel del reproductor (barras de arriba + WebView)
        val panelWeb = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            addView(barraLink)
            addView(barraBusqueda)
            addView(zonaWeb)
        }

        construirPanelHistorial()
        construirPanelPerfil()
        construirReproductor()

        // El WebView siempre queda visible debajo: los paneles de Historial y Perfil lo tapan
        // sin ocultarlo, para que el audio no se corte al cambiar de pestana.
        val contenedor = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(webBusqueda, FrameLayout.LayoutParams(1, 1))
            addView(panelWeb)
            addView(reproductor)
            addView(panelPerfil)
        }

        // Barra de pestanas: Inicio, Buscar, Historial, Perfil
        val barraTabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            background = GradientDrawable().apply {
                setColor(colorSuperficie)
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.parseColor("#2A2A2E"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56)
            ).apply { setMargins(dp(32), dp(8), dp(32), dp(10)) }
            addView(crearTab(R.drawable.ic_tab_home, "Inicio", 0))
            addView(crearTab(R.drawable.ic_tab_search, "Buscar", 1))
            addView(crearTab(R.drawable.ic_tab_person, "Perfil", 2))
        }

        raiz.addView(contenedor)
        mini = MiniReproductor(this).apply {
            visibility = View.GONE
            alPlayPausa = { reproductor.alPlayPausa() }
            alSiguiente = { reproductor.alSiguiente() }
            setOnClickListener { seleccionarTab(0) }
        }
        raiz.addView(mini, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(16), dp(6), dp(16), 0) })
        raiz.addView(barraTabs)
        setContentView(raiz)

        // Reproducir un link
        val reproducir = {
            val url = normalizarLink(campo.text.toString().trim())
            if (url == null) {
                aviso("Link no valido")
            } else {
                listaActiva = -1
                agregarHistorial(url, url, true)
                cargarUrl(url, if (url.contains("tiktok.com")) uaChrome() else uaOriginal)
                seleccionarTab(0)
            }
        }
        boton.setOnClickListener { reproducir() }
        campo.setOnEditorActionListener { _, _, _ -> reproducir(); true }

        // Guardar el link pegado en una lista (sin reproducirlo)
        botonGuardar.setOnClickListener {
            val url = normalizarLink(campo.text.toString().trim())
            if (url == null) {
                aviso("Pega primero un link valido")
            } else {
                val titulo = leerHistorial().firstOrNull { it.url == url }?.titulo ?: url
                elegirListaPara(url, titulo)
            }
        }

        // Buscar por texto
        val buscar = {
            val consulta = campoBusqueda.text.toString().trim()
            if (consulta.isEmpty()) {
                aviso("Escribe algo para buscar")
            } else {
                buscarTexto(consulta)
            }
        }
        botonBuscar.setOnClickListener { buscar() }
        campoBusqueda.setOnEditorActionListener { _, _, _ -> buscar(); true }

        seleccionarTab(0)
    }

    // ---------- Controles de la notificacion y "Compartir" ----------

    // Mantiene la notificacion al dia, tambien con la app en segundo plano
    private val ticMedios = object : Runnable {
        override fun run() {
            actualizarMedios()
            reloj.postDelayed(this, 1000)
        }
    }

    private lateinit var mini: MiniReproductor

    // El mini reproductor solo sale fuera de Inicio y cuando hay algo cargado
    private fun refrescarMini() {
        val visible = tabActual != 0 && claveActual() != null
        mini.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) mini.actualizar()
    }

    private fun actualizarMedios() {
        refrescarMini()
        // Fuera de pantalla el otro reloj esta detenido: aqui se detecta el cambio de cancion
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            refrescarReproductor()
        }
        if (claveActual() == null) return
        val js = "(function(){var v=document.querySelector('video, audio'); if(!v) return null; " +
                "return JSON.stringify({t:v.currentTime, d:isFinite(v.duration)?v.duration:0, p:v.paused, " +
                "ad:!!document.querySelector('.ad-showing')});})()"
        webView.evaluateJavascript(js) { res ->
            try {
                val texto = JSONTokener(res).nextValue() as? String ?: return@evaluateJavascript
                val o = JSONObject(texto)
                // Wrapped: se anota lo que suena de verdad (sin anuncios ni la carga de otra pagina)
                val sonandoAhora = claveActual()
                if (sonandoAhora != null && sonandoAhora == claveMostrada &&
                    System.currentTimeMillis() - cargaMs > 2500
                ) {
                    val parte = rangoActivo()
                    estadisticas.tic(
                        urlParaGuardar(sonandoAhora), nombreOriginal, Medios.artista,
                        o.optDouble("t", 0.0),
                        parte?.let { it.fin - it.ini } ?: o.optDouble("d", 0.0),
                        !o.optBoolean("p") && !o.optBoolean("ad"),
                        if (listaActiva == FAVORITOS && !escucharCompleta) favSonando?.id ?: 0L else 0L
                    )
                }
                if (tituloActual.isEmpty()) {
                    Medios.titulo = "Cargando..."
                    Medios.artista = ""
                    Medios.portada = null
                } else {
                    Medios.titulo = tituloActual
                }
                Medios.pausado = o.optBoolean("p")
                val r = rangoActivo()
                val largo = if (r != null) r.fin - r.ini else o.optDouble("d", 0.0)
                val va = if (r != null) (o.optDouble("t", 0.0) - r.ini).coerceIn(0.0, largo) else o.optDouble("t", 0.0)
                Medios.posicionMs = (va * 1000).toLong()
                Medios.duracionMs = (largo * 1000).toLong()
                ReproduccionService.actualizar()
                seguirDonde()
                refrescarMini()
            } catch (e: Exception) {
            }
        }
    }

    // Imagen reducida para la notificacion
    private fun reducir(imagen: Bitmap?): Bitmap? {
        if (imagen == null) return null
        val mayor = maxOf(imagen.width, imagen.height)
        if (mayor <= 512) return imagen
        return Bitmap.createScaledBitmap(
            imagen, imagen.width * 512 / mayor, imagen.height * 512 / mayor, true
        )
    }

    // Link que llega desde "Compartir" en YouTube o TikTok
    private fun abrirCompartido(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        // Al volver desde recientes no se repite el link
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val url = normalizarLink(intent.getStringExtra(Intent.EXTRA_TEXT) ?: "")
        if (url == null) {
            aviso("Solo links de YouTube o TikTok")
            return
        }
        listaActiva = -1
        agregarHistorial(url, url, true)
        cargarUrl(url, uaPara(url))
        seleccionarTab(0)
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        Medios.alPlayPausa = { reproductor.alPlayPausa() }
        Medios.alAnterior = { reproductor.alAnterior() }
        Medios.alSiguiente = { reproductor.alSiguiente() }
        Medios.alSaltar = { reproductor.alSaltar(it) }
        reloj.post(ticMedios)
        if (savedInstanceState == null) {
            if (intent?.action == Intent.ACTION_SEND) abrirCompartido(intent) else reanudar()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        abrirCompartido(intent)
    }

    // Al pasar a segundo plano o bloquear: mantener el WebView y sus temporizadores activos
    override fun onStart() {
        super.onStart()
        reloj.removeCallbacks(tic)
        reloj.post(tic)
    }

    override fun onStop() {
        super.onStop()
        reloj.removeCallbacks(tic)
        estadisticas.guardar()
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
        reloj.removeCallbacksAndMessages(null)
        estadisticas.guardar()
        webBusqueda.destroy()
        webView.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated")
    override fun onBackPressed() {
        if (tabActual == 2 && seccion == 1 && listaAbierta >= 0) {
            listaAbierta = -1
            refrescarPanelHistorial()
        } else if (tabActual >= 1) {
            seleccionarTab(0)
        } else if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
