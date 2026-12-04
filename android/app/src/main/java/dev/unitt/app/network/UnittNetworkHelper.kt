package dev.unitt.app.network

import android.content.Context
import android.net.ConnectivityManager
import dev.unitt.app.data.Profile
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

object UnittNetworkHelper {
    /** DNS servers of the currently active network (Wi-Fi/mobile), loopback filtered. */
    fun dnsServers(ctx: Context): List<String> {
        return runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val network = cm?.activeNetwork ?: return emptyList()
            cm.getLinkProperties(network)?.dnsServers
                ?.mapNotNull { it.hostAddress }
                ?.filter { it.isNotBlank() && it != "::1" && it != "127.0.0.1" }
                ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /** Creates a fresh VK call link using the saved VK OAuth token. */
    fun createVkCallLink(vkToken: String): Result<String> = runCatching {
        require(vkToken.isNotBlank()) { "Сначала войдите в аккаунт VK" }
        var lastErr = "Не удалось создать звонок"
        for (attempt in 0 until 3) {
            if (attempt > 0) Thread.sleep(attempt * 2000L)
            val url = "https://api.vk.ru/method/calls.start?access_token=" +
                java.net.URLEncoder.encode(vkToken, "UTF-8") + "&v=5.199"
            val req = Request.Builder().url(url).get().build()
            val body = http.newCall(req).execute().use { it.body?.string().orEmpty() }
            val json = JSONObject(body)
            if (json.has("error")) {
                val err = json.getJSONObject("error")
                val code = err.optInt("error_code")
                lastErr = err.optString("error_msg", "VK error $code")
                if (code == 10) continue
                error(lastErr)
            }
            val link = json.optJSONObject("response")?.optString("join_link").orEmpty()
            if (link.isNotBlank()) return@runCatching link
        }
        error(lastErr)
    }

    /** Measures TCP/TLS/endpoint reachability latency in ms (or error message). */
    fun pingProfile(profile: Profile): Result<Long> = runCatching {
        val host = profile.server.host.trim()
        require(host.isNotBlank()) { "Сервер не задан" }
        val start = System.currentTimeMillis()
        when (profile.carrier) {
            "s3" -> {
                val ep = profile.s3.endpoint.trim().ifBlank { error("S3 endpoint не задан") }
                val u = java.net.URI(ep)
                Socket().use { s ->
                    s.connect(InetSocketAddress(u.host, if (u.port > 0) u.port else 443), 5000)
                }
            }
            "room-yadocs", "room-volga", "room-boards", "room-mailru", "room-cups", "room-avito", "telemost" -> {
                val raw = profile.room.url.ifBlank { profile.invite }
                val u = java.net.URI(raw)
                val p = if (u.port > 0) u.port else if (u.scheme == "http" || u.scheme == "ws") 80 else 443
                Socket().use { s -> s.connect(InetSocketAddress(u.host, p), 5000) }
            }
            else -> {
                // Probe admin/TCP port or SSH port/UDP fallback via TCP connect timing
                val port = if (profile.transport == "tcp" || profile.transport == "tls") profile.server.port else profile.server.port
                runCatching {
                    Socket().use { s -> s.connect(InetSocketAddress(host, port), 3500) }
                }.getOrElse {
                    // UDP-only VPS often closes TCP 56000 with RST immediately — RTT of RST still proves host reachability!
                    if (it.message?.contains("ECONNREFUSED", ignoreCase = true) == true ||
                        it.message?.contains("refused", ignoreCase = true) == true
                    ) {
                        return@runCatching (System.currentTimeMillis() - start).coerceAtLeast(1L)
                    }
                    throw it
                }
            }
        }
        (System.currentTimeMillis() - start).coerceAtLeast(1L)
    }
}
