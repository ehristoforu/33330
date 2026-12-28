package dev.framecraft.app.data

import org.json.JSONArray
import org.json.JSONObject

const val TG_REMOTE_SOURCE_URL = "https://t.me/urlsources/33189/53463"
const val TG_REMOTE_EXTRA_URL_1 = "https://raw.githubusercontent.com/Argh94/Proxy-List/main/MTProto.txt"
const val TG_REMOTE_EXTRA_URL_2 = "https://raw.githubusercontent.com/Therealwh/MTPproxyLIST/refs/heads/main/verified/proxy_all_verified.txt"

data class TgRemoteProxy(
    val server: String = "",
    val port: Int = 0,
    val secret: String = "",
    val alive: Boolean = false,
    val pingMs: Long = 0L,
    val error: String = "",
    val checkedAtMs: Long = 0L,
    val country: String = "",
) {
    val checked: Boolean get() = checkedAtMs > 0L
    val key: String get() = "$server:$port:$secret"

    fun toJson(): JSONObject = JSONObject().apply {
        put("server", server)
        put("port", port)
        put("secret", secret)
        put("alive", alive)
        put("pingMs", pingMs)
        if (error.isNotBlank()) put("error", error)
        put("checkedAtMs", checkedAtMs)
        if (country.isNotBlank()) put("country", country)
    }

    companion object {
        fun fromJson(o: JSONObject) = TgRemoteProxy(
            server = o.optString("server"),
            port = o.optInt("port"),
            secret = o.optString("secret"),
            alive = o.optBoolean("alive", false),
            pingMs = o.optLong("pingMs"),
            error = o.optString("error"),
            checkedAtMs = o.optLong("checkedAtMs"),
            country = o.optString("country").trim().uppercase().take(2),
        )
    }
}

data class TgRemoteCache(
    val sourceUrl: String = "",
    val proxies: List<TgRemoteProxy> = emptyList(),
    val fetchedAtMs: Long = 0L,
    val checkedAtMs: Long = 0L,
    val updatedText: String = "",
    val lastError: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (sourceUrl.isNotBlank()) put("sourceUrl", sourceUrl)
        put("proxies", JSONArray().apply { proxies.forEach { put(it.toJson()) } })
        put("fetchedAtMs", fetchedAtMs)
        put("checkedAtMs", checkedAtMs)
        if (updatedText.isNotBlank()) put("updatedText", updatedText)
        if (lastError.isNotBlank()) put("lastError", lastError)
    }

    companion object {
        fun fromJson(o: JSONObject) = TgRemoteCache(
            sourceUrl = o.optString("sourceUrl"),
            proxies = o.optJSONArray("proxies")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { TgRemoteProxy.fromJson(it) } }
            } ?: emptyList(),
            fetchedAtMs = o.optLong("fetchedAtMs"),
            checkedAtMs = o.optLong("checkedAtMs"),
            updatedText = o.optString("updatedText"),
            lastError = o.optString("lastError"),
        )
    }
}
