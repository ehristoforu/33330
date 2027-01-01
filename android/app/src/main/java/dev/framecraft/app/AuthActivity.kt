package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.framecraft.app.carrier.VkTokenRefresh

class AuthActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private var mode = "vk"
    private var done = false
    private var desktopUA = false
    private var useOAuth = false
    private var loginAttempt = 0
    private var checkingToken = false
    private var lastTokenAttempt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var poll: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getStringExtra("mode") ?: "vk"
        CookieManager.getInstance().setAcceptCookie(true)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(8, 8, 8, 8)
            setBackgroundColor(Color.WHITE)
        }
        status = TextView(this).apply {
            text = when (mode) {
                "bridges" -> UiText.get(R.string.ui_mosty_tor)
                "max" -> UiText.get(R.string.ui_vhod_v_max)
                else -> UiText.get(R.string.ui_vhod_v_vk)
            }
            setTextColor(Color.BLACK)
            textSize = 16f
            setPadding(12, 8, 12, 8)
        }
        val iconSize = (32 * resources.displayMetrics.density).toInt()
        val iconPad = (4 * resources.displayMetrics.density).toInt()
        bar.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_framecraft_large)
            setPadding(iconPad, iconPad, iconPad, iconPad)
        }, LinearLayout.LayoutParams(iconSize, iconSize))
        bar.addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(Button(this).apply {
            text = UiText.get(R.string.ui_povtor)
            setOnClickListener {
                loginAttempt++
                load()
            }
        })
        bar.addView(Button(this).apply {
            text = "OAuth"
            setOnClickListener {
                useOAuth = !useOAuth
                load()
            }
        })
        bar.addView(Button(this).apply {
            text = "UA"
            setOnClickListener {
                desktopUA = !desktopUA
                applyUA()
                load()
            }
        })
        if (mode == "bridges") {
            bar.addView(Button(this).apply {
                text = UiText.get(R.string.ui_gotovo)
                setOnClickListener { collectBridgesAndFinish() }
            })
        }
        bar.addView(Button(this).apply {
            text = UiText.get(R.string.ui_zakryt)
            setOnClickListener {
                if (mode == "bridges") collectBridgesAndFinish() else finish()
            }
        })
        root.addView(bar)

        web = WebView(this)
        web.setBackgroundColor(Color.WHITE)
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        root.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        configure()
        load()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure() {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            loadWithOverviewMode = true
            useWideViewPort = true
            blockNetworkLoads = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webChromeClient = WebChromeClient()
        if (mode == "bridges") {
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    status.text = UiText.get(R.string.ui_skopiruyte_mosty_ili_nazhmite_gotovo)
                }
            }
            return
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageCommitVisible(view: WebView, url: String?) {
                if (mode == "vk") checkToken(url.orEmpty())
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                checkToken(url.orEmpty())
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (mode == "max") {
                    readMaxToken()
                } else {
                    checkToken(url.orEmpty())
                    view.evaluateJavascript("(function(){try{return location.href}catch(e){return ''}})()") { r ->
                        checkToken(r.trim().trim('"'))
                    }
                    if (!useOAuth) {
                        status.text = UiText.get(R.string.ui_proveryayu_sessiyu_vk)
                        tryWebToken()
                    } else {
                        status.text = UiText.get(R.string.ui_vhod_v_vk_oauth)
                    }
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url.toString()
                if (mode == "vk") {
                    if (u.startsWith("vk://") || u.startsWith("intent://")) {
                        val code = runCatching {
                            val q = Uri.parse(u).getQueryParameter("auth_code")
                                ?: Uri.parse(u).getQueryParameter("code")
                            q.orEmpty()
                        }.getOrDefault("")
                        if (code.isNotBlank()) {
                            status.text = UiText.get(R.string.ui_obmen_koda_vk_na_token)
                            exchangeVkCode(code)
                        } else {
                            status.text = UiText.get(R.string.ui_vk_ne_vydal_ni_token_ni_kod_poprobuyte_ua)
                        }
                        return true
                    }
                    checkToken(u)
                }
                if (mode == "max") {
                    val h = request.url.host.orEmpty()
                    return !(h.endsWith("max.ru") || h.endsWith("oneme.ru") || h.endsWith("okcdn.ru"))
                }
                return false
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                if (mode == "vk") checkToken(url.orEmpty())
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                val host = runCatching { Uri.parse(error.url).host.orEmpty() }.getOrDefault("")
                if (allowedHost(host)) handler.proceed() else handler.cancel()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && !error.description.contains("UNKNOWN_URL_SCHEME")) {
                    status.text = UiText.get(R.string.ui_oshibka_seti, error.description)
                }
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: android.webkit.WebResourceResponse) {
                if (request.isForMainFrame) {
                    status.text = "HTTP ${response.statusCode}: ${response.reasonPhrase.orEmpty()}"
                }
            }
        }
    }

    private fun allowedHost(host: String): Boolean =
        host.endsWith("vk.com") || host.endsWith("vk.ru") || host.endsWith("id.vk.com") ||
            host.endsWith("id.vk.ru") || host.endsWith("okcdn.ru") ||
            host.endsWith("max.ru") || host.endsWith("oneme.ru")

    private fun currentUA(): String {
        if (desktopUA || loginAttempt >= 2) {
            return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        }
        return WebSettings.getDefaultUserAgent(this)
    }

    private fun applyUA() {
        web.settings.userAgentString = currentUA()
    }

    private fun load() {
        applyUA()
        web.clearCache(true)
        web.clearFormData()
        val ua = currentUA()
        val headers = mapOf(
            "User-Agent" to ua,
            "Accept-Language" to "ru-RU,ru;q=0.9,en;q=0.8",
        )
        if (mode == "bridges") {
            web.loadUrl(dev.framecraft.app.tor.TorBridges.PAGE, headers)
            return
        }
        if (mode == "max") {
            web.loadUrl("https://web.max.ru/", headers)
            startMaxPolling()
        } else if (useOAuth) {
            val url = "https://oauth.vk.ru/authorize?client_id=6287487&display=mobile" +
                "&redirect_uri=https%3A%2F%2Foauth.vk.ru%2Fblank.html&response_type=token" +
                "&scope=messages&state=framecraft&v=5.199"
            web.loadUrl(url, headers)
        } else {
            val url = when (loginAttempt) {
                0 -> "https://m.vk.ru/login"
                1 -> "https://m.vk.ru/"
                else -> "https://vk.ru/login"
            }
            web.loadUrl(url, headers)
        }
    }

    private fun collectBridgesAndFinish() {
        if (done) return
        val js = "(function(){var e=document.getElementById('bridgelines');" +
            "return e?e.innerText:(document.body?document.body.innerText:'');})()"
        var finished = false
        val finishWith: (String) -> Unit = { text ->
            if (!finished) {
                finished = true
                done = true
                setResult(RESULT_OK, Intent().putExtra("bridges", text))
                finish()
            }
        }
        runCatching {
            web.evaluateJavascript(js) { result ->
                finishWith(jsString(result))
            }
        }
        handler.postDelayed({ finishWith("") }, 1500)
    }

    private fun jsString(raw: String): String = runCatching {
        (org.json.JSONTokener(raw).nextValue() as? String).orEmpty()
    }.getOrDefault("")

    override fun onBackPressed() {
        if (mode == "bridges") collectBridgesAndFinish() else super.onBackPressed()
    }

    private fun exchangeVkCode(code: String) {
        Thread {
            val enc = java.net.URLEncoder.encode(code, "UTF-8")
            val redirect = java.net.URLEncoder.encode("https://oauth.vk.com/blank.html", "UTF-8")
            val attempts = listOf(
                "https://oauth.vk.com/access_token?client_id=6287487&client_secret=MuAxFaKDYDOICzGnEOhp&redirect_uri=$redirect&code=$enc&v=5.199",
                "https://oauth.vk.com/access_token?client_id=8202606&client_secret=lMRsTiMCyPnp5vfoldmn&redirect_uri=$redirect&code=$enc&v=5.199",
                "https://api.vk.com/oauth/access_token?client_id=6287487&client_secret=MuAxFaKDYDOICzGnEOhp&redirect_uri=$redirect&code=$enc&v=5.199",
            )
            var token = ""
            var last = ""
            for (url in attempts) {
                try {
                    val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    c.connectTimeout = 10000
                    c.readTimeout = 10000
                    c.setRequestProperty("User-Agent", currentUA())
                    val body = c.inputStream.bufferedReader().readText()
                    last = body.take(160)
                    val o = org.json.JSONObject(body)
                    token = o.optString("access_token")
                    if (token.isBlank() && o.has("response")) {
                        token = o.optJSONObject("response")?.optString("access_token").orEmpty()
                    }
                    if (token.isNotBlank()) break
                } catch (e: Exception) {
                    last = e.message.orEmpty()
                }
            }
            runOnUiThread {
                if (token.isNotBlank()) {
                    deliverToken(token)
                } else {
                    status.text = UiText.get(R.string.ui_vk_kod_ne_obmenyalsya, last.take(80))
                }
            }
        }.start()
    }

    private fun tryWebToken() {
        if (done || checkingToken || mode != "vk") return
        val now = System.currentTimeMillis()
        if (now - lastTokenAttempt < 1500) return
        lastTokenAttempt = now
        val cm = CookieManager.getInstance()
        val cookies = listOf(
            "https://login.vk.ru/", "https://vk.ru/", "https://m.vk.ru/", "https://id.vk.ru/",
            "https://login.vk.com/", "https://vk.com/", "https://m.vk.com/", "https://id.vk.com/",
        ).mapNotNull { cm.getCookie(it) }.joinToString("; ")
        if (!cookies.contains("remixsid=")) return
        checkingToken = true
        val ua = currentUA()
        Thread {
            var token = ""
            var last = ""
            for (domain in listOf("vk.ru", "vk.com")) {
                try {
                    val c = java.net.URL("https://login.$domain/?act=web_token").openConnection() as java.net.HttpURLConnection
                    c.requestMethod = "POST"
                    c.connectTimeout = 10000
                    c.readTimeout = 10000
                    c.doOutput = true
                    c.setRequestProperty("Cookie", cookies)
                    c.setRequestProperty("User-Agent", ua)
                    c.setRequestProperty("Origin", "https://$domain")
                    c.setRequestProperty("Referer", "https://$domain/")
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    val body = "version=1&app_id=6287487&access_token="
                    c.outputStream.use { it.write(body.toByteArray()) }
                    val code = c.responseCode
                    val stream = if (code in 200..299) c.inputStream else c.errorStream
                    val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    last = text.take(160)
                    val o = org.json.JSONObject(text.ifBlank { "{}" })
                    token = VkTokenRefresh.parseWebToken(text).orEmpty()
                    if (token.isBlank()) {
                        val err = o.optJSONObject("error")
                        val msg = err?.optString("error_msg").orEmpty().ifBlank { o.optString("error_msg") }
                        if (msg.isNotBlank()) last = msg
                    }
                    if (token.isNotBlank()) break
                } catch (e: Exception) {
                    last = e.message.orEmpty()
                }
            }
            runOnUiThread {
                checkingToken = false
                if (token.isNotBlank()) {
                    deliverToken(token)
                } else {
                    status.text = UiText.get(R.string.ui_vhod_v_vk_889f8a, last.take(80))
                }
            }
        }.start()
    }

    private fun checkToken(url: String) {
        if (done || mode != "vk") return
        val token = tokenFrom(url) ?: return
        deliverToken(token)
    }

    private fun deliverToken(token: String) {
        if (done) return
        done = true
        handler.removeCallbacksAndMessages(null)
        if (mode == "vk") VkTokenRefresh.rememberUserAgent(this, currentUA())
        runCatching { CookieManager.getInstance().flush() }
        setResult(RESULT_OK, Intent().putExtra("token", token).putExtra("mode", mode))
        finish()
    }

    private fun tokenFrom(url: String): String? {
        if (!url.contains("access_token=")) return null
        val part = when {
            url.contains('#') -> url.substringAfter('#')
            url.contains('?') -> url.substringAfter('?')
            else -> url
        }
        return part.split('&')
            .firstOrNull { it.startsWith("access_token=") }
            ?.substringAfter('=')
            ?.takeIf { it.isNotBlank() }
    }

    private fun startMaxPolling() {
        poll?.let { handler.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (done || isFinishing) return
                readMaxToken()
                handler.postDelayed(this, 1200)
            }
        }
        poll = r
        handler.postDelayed(r, 1200)
    }

    private fun readMaxToken() {
        if (done) return
        val js = "(function(){try{var r=localStorage.getItem('__oneme_auth');" +
            "if(!r)return '';var o=JSON.parse(r);return (o&&o.token)||''}catch(e){return ''}})()"
        web.evaluateJavascript(js) { result ->
            val token = result.trim().trim('"')
            if (token.length > 20) deliverToken(token)
        }
    }

    override fun onPause() {
        super.onPause()
        runCatching { CookieManager.getInstance().flush() }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        runCatching { web.stopLoading() }
        runCatching { (web.parent as? ViewGroup)?.removeView(web) }
        runCatching { web.destroy() }
        super.onDestroy()
    }
}
