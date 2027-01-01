package dev.framecraft.app.network
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dev.framecraft.app.data.Profile
import okhttp3.Request
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket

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


    fun createVkCallLink(vkToken: String): Result<String> = runCatching {
        require(vkToken.isNotBlank()) { UiText.get(R.string.ui_snachala_voydite_v_akkaunt_vk) }
        var lastErr = UiText.get(R.string.ui_ne_udalos_sozdat_zvonok)
        for (attempt in 0 until 3) {
            if (attempt > 0) Thread.sleep(attempt * 2000L)
            val url = "https://api.vk.ru/method/calls.start?access_token=" +
                java.net.URLEncoder.encode(vkToken, "UTF-8") + "&v=5.199"
            val req = Request.Builder().url(url).get().build()
            val body = networkHelperHttp.newCall(req).execute().use { it.body?.string().orEmpty() }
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
            return@runCatching pingDnsProfile(profile)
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

data class VkTurnCreds(val user: String, val pass: String, val urls: List<String>) {
    fun toTurnCredsLine(hash: String): String {
        val payload = JSONObject().apply {
            put("u", user); put("pass", pass); put("p", pass); put("urls", org.json.JSONArray(urls))
        }.toString()
        val b64 = android.util.Base64.encodeToString(payload.toByteArray(), android.util.Base64.NO_WRAP)
        return "TURN_CREDS|$hash|$b64"
    }
}

    fun fetchVkTurnCreds(ctx: Context, vkToken: String, hash: String): Result<VkTurnCreds> =
        fetchVkTurnCredsImpl(ctx, vkToken, hash)
}
