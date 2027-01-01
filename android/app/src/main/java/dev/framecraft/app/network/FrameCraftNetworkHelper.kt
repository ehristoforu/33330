package dev.framecraft.app.network
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dev.framecraft.app.data.Profile
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

object FrameCraftNetworkHelper {
    fun dnsServers(ctx: Context): List<String> {
        return runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
            val network = physicalNetwork(cm) ?: return emptyList()
            cm.getLinkProperties(network)?.dnsServers
                ?.mapNotNull { it.hostAddress }
                ?.filter { it.isNotBlank() && it != "::1" && it != "127.0.0.1" && !it.startsWith("198.18.") }
                ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun physicalNetwork(ctx: Context): Network? = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        physicalNetwork(cm)
    }.getOrNull()

    private fun physicalNetwork(cm: ConnectivityManager): Network? {
        val active = cm.activeNetwork
        if (active != null && cm.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) {
            return active
        }
        return cm.allNetworks.filter { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@filter false
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.maxByOrNull { n ->
            val c = cm.getNetworkCapabilities(n)
            var score = 0
            if (c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) score += 100
            when {
                c?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> score += 40
                c?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> score += 30
                c?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> score += 20
            }
            score
        } ?: active
    }

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun createVkCallLink(vkToken: String): Result<String> = runCatching {
        require(vkToken.isNotBlank()) { UiText.get(R.string.ui_snachala_voydite_v_akkaunt_vk) }
        var lastErr = UiText.get(R.string.ui_ne_udalos_sozdat_zvonok)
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

    fun pingProfile(profile: Profile): Result<Long> = runCatching {
        if (dev.framecraft.app.carrier.NativeCarrierRegistry.isDnsProtocol(profile.protocol)) {
            return@runCatching pingDns(profile)
        }
        val host = profile.server.host.trim()
        require(host.isNotBlank()) { UiText.get(R.string.ui_server_ne_zadan_aa3150) }
        val start = System.currentTimeMillis()
        when (profile.carrier) {
            "s3" -> {
                val ep = profile.s3.endpoint.trim().ifBlank { error(UiText.get(R.string.ui_s3_endpoint_ne_zadan)) }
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
                val port = if (profile.transport == "tcp" || profile.transport == "tls") profile.server.port else profile.server.port
                runCatching {
                    Socket().use { s -> s.connect(InetSocketAddress(host, port), 3500) }
                }.getOrElse {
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

    private fun pingDns(profile: Profile): Long {
        val resolvers = runCatching {
            val cfg = JSONObject(profile.carrierConfig)
            val arr = cfg.optJSONArray("resolvers")
            if (arr != null) (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.isNotEmpty() } else emptyList()
        }.getOrDefault(emptyList()).ifEmpty { profile.dns }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val query = ByteArray(29).apply {
            this[0] = 0x12; this[1] = 0x34; this[2] = 0x01; this[3] = 0x00
            this[4] = 0x00; this[5] = 0x01
            val name = "example.com"
            this[12] = name.length.toByte()
            var offset = 13
            for (ch in name) this[offset++] = ch.code.toByte()
            this[offset] = 0; this[offset + 1] = 0; this[offset + 2] = 1; this[offset + 3] = 0; this[offset + 4] = 1
        }
        var lastError = UiText.get(R.string.ui_net_otveta_dns)
        for (raw in resolvers.take(4)) {
            val cleaned = raw.removePrefix("udp://").trim()
            if (cleaned.startsWith("https://") || cleaned.startsWith("http://")) {
                val started = System.currentTimeMillis()
                val ok = runCatching {
                    val url = java.net.URI(cleaned)
                    val host = url.host ?: return@runCatching false
                    val port = if (url.port > 0) url.port else if (url.scheme == "https") 443 else 80
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(host, port), 2500)
                    }
                    true
                }.getOrDefault(false)
                if (ok) return (System.currentTimeMillis() - started).coerceAtLeast(1L)
                lastError = UiText.get(R.string.ui_rezolver_nedostupen)
                continue
            }
            if (cleaned.contains("://")) continue
            val host: String
            val port: Int
            if (cleaned.startsWith("[")) {
                val end = cleaned.indexOf(']')
                if (end <= 1) continue
                host = cleaned.substring(1, end)
                port = cleaned.substring(end + 1).removePrefix(":").toIntOrNull() ?: 53
            } else {
                val colon = cleaned.lastIndexOf(':')
                if (colon > 0 && cleaned.indexOf(':') == colon) {
                    host = cleaned.substring(0, colon)
                    port = cleaned.substring(colon + 1).toIntOrNull() ?: continue
                } else {
                    host = cleaned
                    port = 53
                }
            }
            if (host.isBlank() || port !in 1..65535) continue
            val start = System.currentTimeMillis()
            val ok = runCatching {
                val addr = java.net.InetAddress.getByName(host)
                java.net.DatagramSocket().use { socket ->
                    socket.soTimeout = 900
                    socket.connect(addr, port)
                    socket.send(java.net.DatagramPacket(query, query.size))
                    val buffer = ByteArray(512)
                    val response = java.net.DatagramPacket(buffer, buffer.size)
                    socket.receive(response)
                    response.length >= 12 && response.data[0] == query[0] && response.data[1] == query[1] &&
                        (response.data[3].toInt() and 0x0f) in setOf(0, 3)
                }
            }.getOrDefault(false)
            if (ok) return (System.currentTimeMillis() - start).coerceAtLeast(1L)
            lastError = UiText.get(R.string.ui_rezolver_ne_otvetil, host)
        }
        val host = profile.server.host.trim()
        if (host.isNotBlank()) {
            val start = System.currentTimeMillis()
            val reachable = runCatching {
                Socket().use { s -> s.connect(InetSocketAddress(host, 443), 2000) }
            }.fold(onSuccess = { true }, onFailure = { err ->
                err.message?.contains("refused", ignoreCase = true) == true ||
                    err.message?.contains("ECONNREFUSED", ignoreCase = true) == true
            })
            if (reachable) return (System.currentTimeMillis() - start).coerceAtLeast(1L)
        }
        error(lastError)
    }

data class VkTurnCreds(val user: String, val pass: String, val urls: List<String>) {
    fun toTurnCredsLine(hash: String): String {
        val payload = JSONObject().apply {
            put("u", user); put("pass", pass); put("p", pass); put("urls", org.json.JSONArray(urls))
        }.toString()
        val b64 = android.util.Base64.encodeToString(payload.toByteArray(), android.util.Base64.NO_WRAP)
        return "TURN_CREDS|$hash|$b64"
    }
}

private const val VK_API_VERSION = "5.275"
private const val VK_APP_ID = "6287487"
private const val OK_APP_KEY_TURN = "CGMMEJLGDIHBABABA"
private const val OK_DEFAULT_BASE = "https://calls.okcdn.ru/"

fun fetchVkTurnCreds(ctx: Context, vkToken: String, hash: String): Result<VkTurnCreds> = runCatching {
    val clean = hash.substringAfter("/call/join/").substringBefore("?").substringBefore("#").trim().trim('/')
    require(clean.isNotBlank()) { UiText.get(R.string.ui_pustoy_hesh_zvonka) }
    require(vkToken.isNotBlank()) { UiText.get(R.string.ui_net_tokena_vk) }
    val ua = android.webkit.WebSettings.getDefaultUserAgent(ctx)
    val deviceId = stableDeviceId(ctx, clean)

    val callResp = postVkForm(
        "https://api.vk.ru/method/messages.getCallToken?v=$VK_API_VERSION&client_id=$VK_APP_ID",
        mapOf("access_token" to vkToken, "env" to "production"), ua,
    )
    vkApiErr(callResp)?.let { error("getCallToken: $it") }
    val callObj = callResp.optJSONObject("response") ?: error(UiText.get(R.string.ui_getcalltoken_net_response))
    val callToken = callObj.optString("token").takeIf { it.isNotBlank() } ?: error(UiText.get(R.string.ui_getcalltoken_net_token))
    val endpoint = okEndpoint(callObj.optString("api_base_url"))

    val sessionData = JSONObject().apply {
        put("version", 3); put("device_id", deviceId)
        put("client_version", "1.0.1"); put("client_type", "SDK_JS")
        put("auth_token", callToken)
    }.toString()
    val login = postVkForm(
        endpoint,
        mapOf(
            "session_data" to sessionData, "method" to "auth.anonymLogin",
            "format" to "JSON", "application_key" to OK_APP_KEY_TURN,
            "device_id" to deviceId, "verification_supported" to "true",
            "verification_supported_v" to "1", "client" to "test",
            "gen_token" to "true",
        ), ua,
    )
    vkApiErr(login)?.let { error("anonymLogin: $it") }
    val sessionKey = login.optString("session_key").takeIf { it.isNotBlank() }
        ?: error(UiText.get(R.string.ui_anonymlogin_net_session_key))

    val joined = postVkForm(
        endpoint,
        mapOf(
            "joinLink" to clean, "isVideo" to "false", "protocolVersion" to "5",
            "capabilities" to "2F7F", "method" to "vchat.joinConversationByLink",
            "format" to "JSON", "application_key" to OK_APP_KEY_TURN,
            "session_key" to sessionKey,
        ), ua,
    )
    vkApiErr(joined)?.let { error("join: $it") }
    val ts = joined.optJSONObject("turn_server") ?: error(UiText.get(R.string.ui_join_net_turn_server))
    val user = ts.optString("username")
    val pass = ts.optString("credential").ifBlank { ts.optString("password") }
    val urls = buildList {
        ts.optJSONArray("urls")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let(::add) }
        ts.optString("url").takeIf { it.isNotBlank() }?.let(::add)
    }
    require(user.isNotBlank() && pass.isNotBlank() && urls.isNotEmpty()) { UiText.get(R.string.ui_join_nepolnyy_turn_server) }
    VkTurnCreds(user, pass, urls)
}

private fun stableDeviceId(ctx: Context, hash: String): String {
    val androidId = android.provider.Settings.Secure.getString(
        ctx.contentResolver, android.provider.Settings.Secure.ANDROID_ID,
    ) ?: "unknown"
    return java.util.UUID.nameUUIDFromBytes("framecraft:$androidId:$hash".toByteArray()).toString()
}

private fun okEndpoint(apiBaseUrl: String): String {
    val host = runCatching { java.net.URI(apiBaseUrl).host }.getOrNull().orEmpty()
    val base = if (apiBaseUrl.startsWith("https://") &&
        (host.endsWith(".okcdn.ru") || host.endsWith(".ok.ru") || host == "ok.ru")
    ) apiBaseUrl else OK_DEFAULT_BASE
    return base.trimEnd('/') + "/fb.do"
}

private fun postVkForm(url: String, form: Map<String, String>, ua: String): JSONObject {
    val body = okhttp3.FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
    val req = Request.Builder().url(url)
        .header("User-Agent", ua)
        .header("Origin", "https://vk.ru")
        .header("Referer", "https://vk.ru/")
        .post(body).build()
    val text = http.newCall(req).execute().use { it.body?.string().orEmpty() }
    return runCatching { JSONObject(text) }.getOrElse { error(UiText.get(R.string.ui_ne_json_simv, text.length)) }
}

private fun vkApiErr(json: JSONObject): String? {
    val raw = json.optJSONObject("error")?.let { "${it.optInt("error_code")} ${it.optString("error_msg")}" }
        ?: if (json.has("error_code")) "${json.optInt("error_code")} ${json.optString("error_msg")}" else null
    return raw?.replace(Regex("[A-Za-z0-9_$-]{32,}"), "<…>")?.take(120)
}

}
