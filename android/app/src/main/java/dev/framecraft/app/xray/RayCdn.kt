package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject

object RayCdn {
    private const val MAX_EDGES = 6
    val builtinEdges: List<String> = listOf(
        "104.21.70.21",
        "104.21.33.59",
        "188.114.97.0",
        "188.114.97.6",
    )
    private val cdnPorts = setOf(80, 8080, 8880, 2052, 2082, 2086, 2095, 443, 2053, 2083, 2087, 2096, 8443)
    private val ranges: List<LongRange> = listOf(
        "173.245.48.0/20", "103.21.244.0/22", "103.22.200.0/22", "103.31.4.0/22",
        "141.101.64.0/18", "108.162.192.0/18", "190.93.240.0/20", "188.114.96.0/20",
        "197.234.240.0/22", "198.41.128.0/17", "162.158.0.0/15", "104.16.0.0/13",
        "104.24.0.0/14", "172.64.0.0/13", "131.0.72.0/22",
    ).mapNotNull { cidrToRange(it) }

    internal fun cidrToRange(cidr: String): LongRange? {
        val address = cidr.substringBefore('/')
        val prefix = cidr.substringAfter('/', "").toIntOrNull() ?: return null
        if (prefix !in 0..32) return null
        val value = ipv4ToLong(address) ?: return null
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val start = value and mask
        val end = start or (0xFFFFFFFFL xor mask)
        return start..end
    }

    internal fun ipv4ToLong(raw: String): Long? {
        val parts = raw.trim().split('.')
        if (parts.size != 4) return null
        var value = 0L
        for (part in parts) {
            val n = part.toIntOrNull() ?: return null
            if (n !in 0..255 || part.isEmpty()) return null
            value = (value shl 8) or n.toLong()
        }
        return value
    }

    fun isCloudflareIpv4(host: String): Boolean {
        val value = ipv4ToLong(host) ?: return false
        return ranges.any { value in it }
    }

    fun parseEdges(raw: String): List<String> =
        RayConfig.cdnEdges(raw).filter { isCloudflareIpv4(it) }.distinct().take(MAX_EDGES)

    private fun isIpv4(host: String): Boolean = ipv4ToLong(host) != null

    private fun isDomainHost(host: String): Boolean =
        host.isNotBlank() && host.contains('.') && host.any { it.isLetter() } && !host.any { it.isWhitespace() }

    internal data class CdnInfo(val host: String, val port: Int, val serverField: String)

    internal fun info(node: XrayNode): CdnInfo? {
        val obj = runCatching { JSONObject(node.configJson) }.getOrNull() ?: return null
        if (node.engine == XrayCatalog.ENGINE_SINGBOX) {
            val type = obj.optString("type").lowercase()
            val server = obj.optString("server").trim()
            val port = obj.optInt("server_port", 0)
            if (type.isBlank() || (!isIpv4(server) && !isDomainHost(server)) || port !in cdnPorts) return null
            val host = singBoxHost(obj) ?: return null
            if (host.isBlank()) return null
            return CdnInfo(host, port, server)
        }
        if (node.engine != XrayCatalog.ENGINE_XRAY) return null
        val stream = obj.optJSONObject("streamSettings") ?: return null
        val network = stream.optString("network").lowercase()
        if (network != "ws" && network != "httpupgrade" && network != "http") return null
        val host = xrayHost(stream, network) ?: return null
        if (host.isBlank()) return null
        val (server, port) = xrayServer(obj) ?: return null
        if ((!isIpv4(server) && !isDomainHost(server)) || port !in cdnPorts) return null
        return CdnInfo(host, port, server)
    }

    private fun singBoxHost(obj: JSONObject): String? {
        val tr = obj.optJSONObject("transport") ?: return null
        val type = tr.optString("type").lowercase()
        if (type != "ws" && type != "httpupgrade" && type != "http") return null
        tr.optJSONObject("headers")?.optString("Host")?.takeIf { it.isNotBlank() }?.let { return it }
        tr.optString("host").takeIf { it.isNotBlank() }?.let { return it }
        tr.optJSONArray("host")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optString(i).trim()
                if (v.isNotBlank()) return v
            }
        }
        return null
    }

    private fun xrayHost(stream: JSONObject, network: String): String? {
        val direct = when (network) {
            "ws" -> stream.optJSONObject("wsSettings")
            "httpupgrade" -> stream.optJSONObject("httpupgradeSettings")
            else -> stream.optJSONObject("httpSettings")
        }
        direct?.optString("host")?.takeIf { it.isNotBlank() }?.let { return it }
        stream.optJSONObject("wsSettings")?.optJSONObject("headers")?.optJSONArray("Host")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optString(i).trim()
                if (v.isNotBlank()) return v
            }
        }
        stream.optJSONObject("wsSettings")?.optJSONObject("headers")?.optString("Host")?.takeIf { it.isNotBlank() }?.let { return it }
        stream.optJSONObject("httpSettings")?.optJSONArray("host")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optString(i).trim()
                if (v.isNotBlank()) return v
            }
        }
        return null
    }

    internal fun serverAndPort(node: XrayNode): Pair<String, Int>? {
        val obj = runCatching { JSONObject(node.configJson) }.getOrNull() ?: return null
        if (node.engine == XrayCatalog.ENGINE_SINGBOX) {
            val server = obj.optString("server").trim()
            val port = obj.optInt("server_port", 0)
            if (server.isBlank() || port !in 1..65535) return null
            return server to port
        }
        return xrayServer(obj)
    }

    private fun xrayServer(obj: JSONObject): Pair<String, Int>? {
        val settings = obj.optJSONObject("settings") ?: return null
        val protocol = obj.optString("protocol").lowercase()
        if (protocol == "vless" || protocol == "vmess" || protocol == "wireguard") {
            if (settings.has("address")) {
                val host = settings.optString("address").trim()
                val port = settings.optInt("port", 0)
                if (host.isNotBlank() && port in 1..65535) return host to port
            }
        }
        val servers = settings.optJSONArray("servers") ?: settings.optJSONArray("vnext")
        if (servers != null && servers.length() > 0) {
            val first = servers.optJSONObject(0) ?: return null
            val host = first.optString("address").trim()
            val port = first.optInt("port", 0)
            if (host.isNotBlank() && port in 1..65535) return host to port
        }
        val peers = settings.optJSONArray("peers")
        if (peers != null && peers.length() > 0) {
            val endpoint = peers.optJSONObject(0)?.optString("endpoint").orEmpty().trim()
            val colon = endpoint.lastIndexOf(':')
            if (colon > 0) {
                val host = endpoint.substring(0, colon).trim('[', ']')
                val port = endpoint.substring(colon + 1).toIntOrNull() ?: return null
                if (host.isNotBlank() && port in 1..65535) return host to port
            }
        }
        return null
    }

    internal fun withServer(node: XrayNode, server: String): XrayNode? {
        val obj = runCatching { JSONObject(node.configJson) }.getOrNull() ?: return null
        val updated = if (node.engine == XrayCatalog.ENGINE_SINGBOX) {
            if (!obj.has("server")) return null
            obj.put("server", server)
            obj
        } else {
            val settings = obj.optJSONObject("settings") ?: return null
            when {
                settings.has("address") -> settings.put("address", server)
                settings.optJSONArray("servers")?.optJSONObject(0) != null ->
                    settings.optJSONArray("servers")!!.optJSONObject(0)!!.put("address", server)
                settings.optJSONArray("vnext")?.optJSONObject(0) != null ->
                    settings.optJSONArray("vnext")!!.optJSONObject(0)!!.put("address", server)
                else -> return null
            }
            obj
        }
        val config = updated.toString()
        val fp = XrayCache.fingerprint(node.engine, config)
        return node.copy(
            fingerprint = fp,
            configJson = config,
            originFingerprint = node.originFingerprint.ifBlank { node.fingerprint },
        )
    }

    fun expand(nodes: List<XrayNode>, limit: Int = XrayConfigBuilder.MAX_MEMBERS, edges: List<String> = builtinEdges): List<XrayNode> {
        val out = ArrayList<XrayNode>()
        val seen = HashSet<String>()
        val edgeList = edges.map { it.trim() }.filter { isIpv4(it) && isCloudflareIpv4(it) }.distinct().take(MAX_EDGES)
        for (node in nodes) {
            if (out.size >= limit) break
            val base = node.originFingerprint.ifBlank { node.fingerprint }
            val first = if (node.originFingerprint.isBlank()) node.copy(originFingerprint = base) else node
            if (seen.add(first.fingerprint)) out += first
            val cdn = info(node) ?: continue
            for (edge in edgeList) {
                if (out.size >= limit) break
                if (edge == cdn.serverField) continue
                val clone = withServer(node, edge) ?: continue
                val normalized = clone.copy(name = node.name, originFingerprint = base)
                if (seen.add(normalized.fingerprint)) out += normalized
            }
        }
        return if (out.isEmpty()) nodes else out
    }
}
