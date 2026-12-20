package dev.framecraft.app.carrier

import android.content.Context

object DnsResolverPool {
    private const val ASSET = "dns/default_resolvers.txt"
    private const val WHITE_LIMIT = 1200
    private const val TUNNEL_LIMIT = 24
    private val publicResolvers = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9", "77.88.8.8")
    private val ipv4 = Regex("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$")

    @Volatile private var cached: List<String>? = null

    fun load(context: Context): List<String> {
        cached?.let { return it }
        val list = runCatching {
            context.applicationContext.assets.open(ASSET).bufferedReader().useLines { lines ->
                lines.map { it.trim() }
                    .filter { isPublicAddress(it) }
                    .distinct()
                    .take(WHITE_LIMIT)
                    .toList()
            }
        }.getOrDefault(emptyList())
        cached = list
        return list
    }

    fun merge(
        primary: List<String>,
        system: List<String>,
        type: String,
        pool: List<String>,
    ): List<String> {
        val out = LinkedHashSet<String>()
        fun add(raw: String) {
            val normalized = (if (type == "soar") normalizeSoar(raw) else normalize(raw)) ?: return
            if (type == "slipstream" && normalized.contains("://")) return
            out.add(normalized)
        }
        primary.forEach(::add)
        system.forEach(::add)
        publicResolvers.forEach(::add)
        val white = type == "masterdns" || type == "cottendns"
        if (white) pool.forEach(::add)
        val limit = if (white) WHITE_LIMIT else TUNNEL_LIMIT
        return out.take(limit)
    }

    fun normalize(raw: String): String? {
        val trimmed = raw.trim().removePrefix("udp://").trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        if (trimmed.startsWith("https://") || trimmed.startsWith("tls://")) {
            val host = runCatching { java.net.URI(trimmed).host }.getOrNull().orEmpty()
            return if (host.isNotBlank()) trimmed else null
        }
        if (trimmed.contains("://")) return null
        val host = hostOf(trimmed)
        if (!isPublicHost(host)) return null
        return trimmed
    }

    fun normalizeSoar(raw: String): String? =
        SoarConfig.normalizeResolver(raw)

    fun normalizeForScan(raw: String): String? {
        val trimmed = raw.trim().removePrefix("udp://").trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        if (trimmed.startsWith("https://") || trimmed.startsWith("http://") || trimmed.startsWith("tls://")) {
            val host = runCatching { java.net.URI(trimmed).host }.getOrNull().orEmpty()
            return if (host.isNotBlank()) trimmed else null
        }
        if (trimmed.contains("://") || trimmed.contains('/')) return null
        val host = hostOf(trimmed)
        val port = portOf(trimmed)
        if (port != null && port !in 1..65535) return null
        if (port != null && !trimmed.startsWith("[") && trimmed.indexOf(':') != trimmed.lastIndexOf(':')) return null
        return if (isValidHost(host)) trimmed else null
    }

    private fun portOf(address: String): Int? {
        if (address.startsWith("[")) {
            val end = address.indexOf(']')
            if (end < 0) return null
            val rest = address.substring(end + 1)
            if (rest.isEmpty()) return null
            return if (rest.startsWith(":")) rest.substring(1).toIntOrNull() else null
        }
        val colon = address.indexOf(':')
        if (colon <= 0 || address.indexOf(':', colon + 1) >= 0) return null
        return address.substring(colon + 1).toIntOrNull()
    }

    private fun isValidHost(host: String): Boolean {
        if (host.isBlank()) return false
        if (ipv4.matches(host)) return true
        if (host.contains(':')) {
            return host.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' || it == ':' || it == '.' } &&
                host.count { it == ':' } >= 2
        }
        if (host.length > 253 || host.startsWith('-') || host.endsWith('-')) return false
        return host.split('.').all { label ->
            label.isNotEmpty() && label.length <= 63 && label.none { it.isWhitespace() }
        }
    }

    private fun hostOf(address: String): String {
        if (address.startsWith("[")) {
            val end = address.indexOf(']')
            return if (end > 1) address.substring(1, end) else address
        }
        val colon = address.indexOf(':')
        return if (colon > 0 && address.indexOf(':', colon + 1) < 0) address.substring(0, colon) else address
    }

    private fun isPublicAddress(value: String): Boolean {
        val host = hostOf(value)
        return ipv4.matches(host) && isPublicHost(host)
    }

    private fun isPublicHost(host: String): Boolean {
        if (ipv4.matches(host)) {
            val parts = host.split('.').map { it.toInt() }
            val a = parts[0]
            val b = parts[1]
            if (a == 0 || a == 10 || a == 127) return false
            if (a == 100 && b in 64..127) return false
            if (a == 169 && b == 254) return false
            if (a == 172 && b in 16..31) return false
            if (a == 192 && b == 168) return false
            if (a == 198 && (b == 18 || b == 19)) return false
            if (a >= 224) return false
            return true
        }
        return host.contains(':') && (host.startsWith("2") || host.startsWith("3"))
    }
}
