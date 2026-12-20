package dev.framecraft.app.carrier

import org.json.JSONObject
import java.util.Base64

object SoarConfig {
    private val zonePattern = Regex("^[a-z0-9.-]+$")
    private val countryPattern = Regex("^[A-Z]{2}$")
    private val transports = setOf("auto", "on", "only", "off")
    private val ipv4 = Regex("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$")
    private val ipv6Chars = Regex("^[0-9A-Fa-f:.]+$")

    fun normalize(raw: JSONObject?): JSONObject {
        val source = raw ?: JSONObject()
        val maxQName = number(source, "maxQName", 253).coerceIn(101, 253)
        val safeQName = number(source, "safeQName", 101).coerceIn(101, maxQName)
        val rawCountry = if (source.has("country") && !source.isNull("country")) source.optString("country") else "IR"
        val country = rawCountry.trim().uppercase().takeIf { countryPattern.matches(it) }.orEmpty()
        return JSONObject()
            .put("transport", source.optString("transport").trim().lowercase().takeIf { it in transports } ?: "auto")
            .put("discovery", boolean(source, "discovery", true))
            .put("country", country)
            .put("discoveryWant", number(source, "discoveryWant", 2).coerceIn(1, 32))
            .put("discoveryConcurrency", number(source, "discoveryConcurrency", 2).coerceIn(1, 16))
            .put("discoveryPaceMs", number(source, "discoveryPaceMs", 1000).coerceIn(100, 5000))
            .put("safeQName", safeQName)
            .put("maxQName", maxQName)
            .put("maxAnswer", number(source, "maxAnswer", 1232).coerceIn(512, 1232))
            .put("holdMs", number(source, "holdMs", 500).coerceIn(100, 1500))
            .put("maxInflight", number(source, "maxInflight", 128).coerceIn(8, 1024))
            .put("maxPathWindow", number(source, "maxPathWindow", 32).coerceIn(2, 128))
            .put("maxStreams", number(source, "maxStreams", 128).coerceIn(8, 256))
            .put("streamWindowKiB", number(source, "streamWindowKiB", 256).coerceIn(64, 1024))
            .put("sendBufferKiB", number(source, "sendBufferKiB", 64).coerceIn(32, 1024))
            .put("sessionIdleSeconds", number(source, "sessionIdleSeconds", 90).coerceIn(15, 110))
            .put("dialTimeoutSeconds", number(source, "dialTimeoutSeconds", 90).coerceIn(5, 120))
    }

    fun normalizeZone(raw: String): String = raw.trim().trimEnd('.').lowercase()

    fun isValidZone(zone: String): Boolean {
        if (zone.length !in 3..45 || !zone.contains('.') || !zonePattern.matches(zone)) return false
        return zone.split('.').none { it.isEmpty() || it.length > 63 || it.startsWith('-') || it.endsWith('-') }
    }

    fun publicKey(raw: String): ByteArray? {
        val clean = raw.trim().trimEnd('=')
        if (clean.isEmpty()) return null
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        val bytes = runCatching { Base64.getDecoder().decode(padded) }.getOrNull()
            ?: runCatching { Base64.getUrlDecoder().decode(padded) }.getOrNull()
            ?: return null
        return bytes.takeIf { it.size == 32 }
    }

    fun normalizeResolver(raw: String): String? {
        val text = raw.trim().removePrefix("udp://").trim()
        if (text.isEmpty() || text.contains("://") || text.contains('/') || text.any { it.isWhitespace() }) return null
        if (text.startsWith("[")) {
            val end = text.indexOf(']')
            if (end <= 1) return null
            val host = text.substring(1, end)
            val rest = text.substring(end + 1)
            if (!ipv6Chars.matches(host) || !host.contains(':')) return null
            if (rest.isEmpty()) return host
            if (!rest.startsWith(":")) return null
            val port = rest.substring(1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return if (port == 53) host else "[$host]:$port"
        }
        val colons = text.count { it == ':' }
        if (colons == 0) return text.takeIf { ipv4.matches(it) }
        if (colons == 1) {
            val host = text.substringBefore(':')
            val port = text.substringAfter(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            if (!ipv4.matches(host)) return null
            return if (port == 53) host else "$host:$port"
        }
        return text.takeIf { ipv6Chars.matches(it) }
    }

    private fun number(obj: JSONObject, key: String, fallback: Int): Int {
        if (!obj.has(key) || obj.isNull(key)) return fallback
        return when (val value = obj.opt(key)) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull() ?: fallback
            else -> fallback
        }
    }

    private fun boolean(obj: JSONObject, key: String, fallback: Boolean): Boolean {
        if (!obj.has(key) || obj.isNull(key)) return fallback
        return when (val value = obj.opt(key)) {
            is Boolean -> value
            is Number -> value.toInt() != 0
            is String -> value.trim().lowercase() in setOf("true", "1", "yes", "on")
            else -> fallback
        }
    }
}
