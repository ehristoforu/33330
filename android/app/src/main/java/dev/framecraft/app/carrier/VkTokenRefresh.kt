package dev.framecraft.app.carrier

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.Profile
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal object VkTokenRefresh {
    private const val PREFS = "vk_auth"
    private const val UA_KEY = "ua"
    private val VK_PROTOCOLS = setOf("qwdtt", "csqtt", "wdttplus", "freeturn", "mrtt")
    private val COOKIE_URLS = listOf(
        "https://login.vk.ru/", "https://vk.ru/", "https://m.vk.ru/", "https://id.vk.ru/",
        "https://login.vk.com/", "https://vk.com/", "https://m.vk.com/", "https://id.vk.com/",
    )

    fun rememberUserAgent(context: Context, userAgent: String) {
        if (userAgent.isNotBlank()) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(UA_KEY, userAgent).apply()
        }
    }

    fun parseWebToken(body: String): String? = runCatching {
        val json = JSONObject(body.ifBlank { "{}" })
        json.optJSONObject("data")?.optString("access_token").orEmpty().ifBlank { json.optString("access_token") }
    }.getOrNull()?.takeIf { it.isNotBlank() && it.length <= 4096 && it.none(Char::isWhitespace) }

    fun webToken(context: Context): String? {
        val cookies = COOKIE_URLS.mapNotNull { url ->
            runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        }.filter { it.isNotBlank() }.joinToString("; ")
        if (!cookies.contains("remixsid=")) return null
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(UA_KEY, "").orEmpty()
        val userAgent = saved.ifBlank {
            runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
        }
        for (domain in listOf("vk.ru", "vk.com")) {
            val token = runCatching {
                val connection = URL("https://login.$domain/?act=web_token").openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.connectTimeout = 4000
                connection.readTimeout = 4000
                connection.doOutput = true
                connection.setRequestProperty("Cookie", cookies)
                connection.setRequestProperty("User-Agent", userAgent)
                connection.setRequestProperty("Origin", "https://$domain")
                connection.setRequestProperty("Referer", "https://$domain/")
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.outputStream.use { it.write("version=1&app_id=6287487&access_token=".toByteArray()) }
                if (connection.responseCode !in 200..299) return@runCatching null
                parseWebToken(connection.inputStream.bufferedReader().use { it.readText() })
            }.getOrNull()
            if (!token.isNullOrBlank()) return token
        }
        return null
    }

    fun prepare(context: Context, profile: Profile): Profile {
        if (profile.protocol.lowercase() !in VK_PROTOCOLS) return profile
        if (runCatching { NativeSchema.isTeams(NativeSchema.initialConfig(profile)) }.getOrDefault(false)) return profile
        val current = profile.vkAccessToken.trim()
        if (current.isBlank()) return profile
        val fresh = webToken(context) ?: return profile
        if (fresh == current) return profile
        runCatching {
            val store = FrameCraftStore(context)
            store.updateSettings { settings ->
                if (settings.vkAccountToken.isBlank() || settings.vkAccountToken == current) {
                    settings.copy(vkAccountToken = fresh)
                } else {
                    settings
                }
            }
            val saved = store.load()
            saved.profiles
                .filter { it.id == profile.id || it.vkAccessToken == current }
                .forEach { item ->
                    if (item.vkAccessToken != fresh) store.upsertProfile(item.copy(vkAccessToken = fresh))
                }
        }
        return profile.copy(vkAccessToken = fresh)
    }

    fun clear(context: Context) {
        runCatching {
            val manager = CookieManager.getInstance()
            manager.removeAllCookies { manager.flush() }
            manager.flush()
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(UA_KEY).apply()
        }
    }
}
