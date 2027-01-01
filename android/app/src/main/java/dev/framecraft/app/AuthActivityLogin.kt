package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import android.app.Activity
import android.content.Intent
import android.webkit.CookieManager
import android.webkit.WebSettings
import dev.framecraft.app.carrier.VkTokenRefresh

internal fun AuthActivity.allowedHost(host: String): Boolean =
    host.endsWith("vk.com") || host.endsWith("vk.ru") || host.endsWith("id.vk.com") ||
        host.endsWith("id.vk.ru") || host.endsWith("okcdn.ru") ||
        host.endsWith("max.ru") || host.endsWith("oneme.ru")

internal fun AuthActivity.currentUA(): String {
    if (desktopUA || loginAttempt >= 2) {
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
    return WebSettings.getDefaultUserAgent(this)
}

internal fun AuthActivity.applyUA() {
    web.settings.userAgentString = currentUA()
}

internal fun AuthActivity.load() {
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

internal fun AuthActivity.collectBridgesAndFinish() {
    if (done) return
    val js = "(function(){var e=document.getElementById('bridgelines');" +
        "return e?e.innerText:(document.body?document.body.innerText:'');})()"
    var finished = false
    val finishWith: (String) -> Unit = { text ->
        if (!finished) {
            finished = true
            done = true
            setResult(Activity.RESULT_OK, Intent().putExtra("bridges", text))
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

internal fun AuthActivity.jsString(raw: String): String = runCatching {
    (org.json.JSONTokener(raw).nextValue() as? String).orEmpty()
}.getOrDefault("")

internal fun AuthActivity.exchangeVkCode(code: String) {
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

internal fun AuthActivity.tryWebToken() {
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

internal fun AuthActivity.checkToken(url: String) {
    if (done || mode != "vk") return
    val token = tokenFrom(url) ?: return
    deliverToken(token)
}

internal fun AuthActivity.deliverToken(token: String) {
    if (done) return
    done = true
    handler.removeCallbacksAndMessages(null)
    if (mode == "vk") VkTokenRefresh.rememberUserAgent(this, currentUA())
    runCatching { CookieManager.getInstance().flush() }
    setResult(Activity.RESULT_OK, Intent().putExtra("token", token).putExtra("mode", mode))
    finish()
}

internal fun AuthActivity.tokenFrom(url: String): String? {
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

internal fun AuthActivity.startMaxPolling() {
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

internal fun AuthActivity.readMaxToken() {
    if (done) return
    val js = "(function(){try{var r=localStorage.getItem('__oneme_auth');" +
        "if(!r)return '';var o=JSON.parse(r);return (o&&o.token)||''}catch(e){return ''}})()"
    web.evaluateJavascript(js) { result ->
        val token = result.trim().trim('"')
        if (token.length > 20) deliverToken(token)
    }
}
