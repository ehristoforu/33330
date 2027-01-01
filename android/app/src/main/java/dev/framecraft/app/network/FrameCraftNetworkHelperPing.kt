package dev.framecraft.app.network
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import java.net.InetSocketAddress
import java.net.Socket
import org.json.JSONObject

internal fun pingDnsProfile(profile: Profile): Long {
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
