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
    internal lateinit var web: WebView
    internal lateinit var status: TextView
    internal var mode = "vk"
    internal var done = false
    internal var desktopUA = false
    internal var useOAuth = false
    internal var loginAttempt = 0
    internal var checkingToken = false
    internal var lastTokenAttempt = 0L
    internal val handler = Handler(Looper.getMainLooper())
    internal var poll: Runnable? = null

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

    override fun onBackPressed() {
        if (mode == "bridges") collectBridgesAndFinish() else super.onBackPressed()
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
