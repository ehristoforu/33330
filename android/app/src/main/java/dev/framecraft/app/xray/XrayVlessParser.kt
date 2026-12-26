package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject

object XrayVlessParser {
    private val supportedNetworks = setOf("raw", "ws", "grpc", "http", "xhttp", "httpupgrade", "kcp", "xdrive")
    private val xhttpModes = setOf("auto", "packet-up", "stream-up", "stream-one")

    private fun normalizeNetwork(raw: String): String = when (raw.trim().lowercase()) {
        "", "tcp", "raw" -> "raw"
        "splithttp", "xhttp" -> "xhttp"
        "websocket", "ws" -> "ws"
        "mkcp", "kcp" -> "kcp"
        "h2", "http" -> "http"
        "grpc", "httpupgrade", "xdrive" -> raw.trim().lowercase()
        else -> raw.trim().lowercase()
    }

    private fun isIp(host: String): Boolean =
        host.contains(':') || host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))

    private fun truthy(value: String): Boolean =
        value.trim().lowercase() in setOf("1", "true", "yes", "on")

    private fun splitAlpn(raw: String): List<String> =
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun buildTls(parts: XrayLinkParts, serverName: String): JSONObject {
        val q = parts.query
        val tls = JSONObject()
        if (serverName.isNotEmpty()) tls.put("serverName", serverName)
        val alpn = splitAlpn(q["alpn"].orEmpty())
        if (alpn.isNotEmpty()) tls.put("alpn", JSONArray(alpn))
        val fingerprint = q["fp"].orEmpty().trim()
        if (fingerprint.isNotEmpty() && fingerprint != "unsafe") tls.put("fingerprint", fingerprint)
        if (truthy(q["allowInsecure"].orEmpty()) || truthy(q["insecure"].orEmpty())) tls.put("allowInsecure", true)
        val pin = q["pinnedPeerCertSha256"].orEmpty().trim()
        if (pin.isNotEmpty()) tls.put("pinnedPeerCertSha256", pin)
        val echo = q["ech"].orEmpty().trim()
        if (echo.isNotEmpty()) tls.put("echConfigList", echo)
        return tls
    }

    private fun buildReality(parts: XrayLinkParts, serverName: String): JSONObject? {
        val q = parts.query
        val publicKey = q["pbk"].orEmpty().trim()
        if (publicKey.isEmpty()) return null
        val reality = JSONObject()
        reality.put("serverName", serverName.ifBlank { parts.host })
        reality.put("password", publicKey)
        reality.put("fingerprint", q["fp"].orEmpty().trim().ifBlank { "chrome" })
        val shortId = q["sid"].orEmpty().trim()
        if (shortId.isNotEmpty()) reality.put("shortId", shortId)
        val spiderX = q["spx"].orEmpty()
        if (spiderX.isNotEmpty()) reality.put("spiderX", spiderX)
        val pqv = q["pqv"].orEmpty().trim()
        if (pqv.isNotEmpty()) reality.put("mldsa65Verify", pqv)
        return reality
    }

    private fun stripEarlyData(path: String): Pair<String, Int> {
        val idx = path.indexOf('?')
        if (idx < 0) return path to 0
        val base = path.substring(0, idx)
        val query = XrayLinks.parseQuery(path.substring(idx + 1))
        val ed = query["ed"]?.toIntOrNull()?.takeIf { it > 0 } ?: 0
        if (ed <= 0) return path to 0
        val remaining = query.filterKeys { it != "ed" }.entries.joinToString("&") { "${it.key}=${it.value}" }
        return (if (remaining.isEmpty()) base else "$base?$remaining") to ed
    }

    private fun normalizePath(raw: String): String {
        val value = raw.trim()
        return if (value.isEmpty()) "/" else value
    }

    private fun putStream(stream: JSONObject, parts: XrayLinkParts, network: String) {
        val q = parts.query
        when (network) {
            "raw" -> {
                if (q["headerType"].orEmpty().equals("http", ignoreCase = true)) {
                    val request = JSONObject()
                    request.put("version", "1.1")
                    request.put("method", q["method"].orEmpty().ifBlank { "GET" })
                    request.put("path", JSONArray(listOf(normalizePath(parts.path.ifBlank { q["path"].orEmpty() }))))
                    val host = q["host"].orEmpty()
                    if (host.isNotEmpty()) request.put("headers", JSONObject().put("Host", JSONArray(listOf(host))))
                    stream.put("rawSettings", JSONObject().put("header", JSONObject().put("type", "http").put("request", request)))
                }
            }
            "ws" -> {
                val rawPath = q["path"].orEmpty().ifBlank { parts.path.ifBlank { "/" } }
                val (cleanPath, queryEd) = stripEarlyData(rawPath)
                val ed = q["ed"]?.toIntOrNull()?.takeIf { it > 0 } ?: queryEd
                val ws = JSONObject()
                ws.put("path", normalizePath(cleanPath))
                val host = q["host"].orEmpty()
                if (host.isNotEmpty()) ws.put("headers", JSONObject().put("Host", host))
                if (ed > 0) {
                    ws.put("maxEarlyData", ed)
                    ws.put("earlyDataHeaderName", q["eh"].orEmpty().ifBlank { "Sec-WebSocket-Protocol" })
                }
                stream.put("wsSettings", ws)
            }
            "httpupgrade" -> {
                val upgrade = JSONObject()
                upgrade.put("path", normalizePath(q["path"].orEmpty().ifBlank { parts.path }))
                val host = q["host"].orEmpty()
                if (host.isNotEmpty()) upgrade.put("host", host)
                stream.put("httpupgradeSettings", upgrade)
            }
            "grpc" -> {
                val grpc = JSONObject()
                grpc.put("serviceName", q["serviceName"].orEmpty().ifBlank { q["path"].orEmpty().ifBlank { parts.path } })
                if (q["mode"].orEmpty().equals("multi", ignoreCase = true)) grpc.put("multiMode", true)
                val authority = q["authority"].orEmpty()
                if (authority.isNotEmpty()) grpc.put("authority", authority)
                stream.put("grpcSettings", grpc)
            }
            "http" -> {
                val http = JSONObject()
                val path = q["path"].orEmpty().ifBlank { parts.path }.ifBlank { "/" }
                http.put("path", path)
                val host = q["host"].orEmpty()
                if (host.isNotEmpty()) http.put("host", JSONArray(host.split(',').map { it.trim() }.filter { it.isNotEmpty() }))
                stream.put("httpSettings", http)
            }
            "xhttp" -> {
                val xhttp = JSONObject()
                xhttp.put("path", normalizePath(q["path"].orEmpty().ifBlank { parts.path }))
                val host = q["host"].orEmpty()
                if (host.isNotEmpty()) xhttp.put("host", host)
                val mode = q["mode"].orEmpty().trim().lowercase()
                if (mode in xhttpModes) xhttp.put("mode", mode)
                val extra = q["extra"].orEmpty().trim()
                if (extra.startsWith("{")) {
                    val parsed = runCatching { JSONObject(extra) }.getOrNull()
                    if (parsed != null) xhttp.put("extra", parsed)
                }
                stream.put("xhttpSettings", xhttp)
            }
            "kcp" -> {
                val kcp = JSONObject()
                val headerType = q["headerType"].orEmpty().trim().lowercase()
                kcp.put("header", JSONObject().put("type", headerType.ifBlank { "none" }))
                val seed = q["seed"].orEmpty().trim()
                if (seed.isNotEmpty()) kcp.put("seed", seed)
                val mtu = q["mtu"]?.toIntOrNull()
                if (mtu != null && mtu > 0) kcp.put("mtu", mtu)
                stream.put("kcpSettings", kcp)
            }
            "xdrive" -> {
                val xdrive = JSONObject()
                val service = q["service"].orEmpty().trim()
                if (service.isNotEmpty()) xdrive.put("service", service)
                val folder = q["folder"].orEmpty().trim()
                if (folder.isNotEmpty()) xdrive.put("remoteFolder", folder)
                stream.put("xdriveSettings", xdrive)
            }
        }
    }

    fun parse(link: String): XrayParsedNode? = runCatching {
        val parts = XrayLinks.parse(link) ?: return null
        if (parts.scheme != "vless") return null
        val uuid = parts.userInfo.trim()
        val host = parts.host.trim()
        val port = if (parts.port > 0) parts.port else 443
        if (uuid.isEmpty() || host.isEmpty() || port !in 1..65535) return null
        val q = parts.query
        val network = normalizeNetwork(q["type"].orEmpty())
        if (network !in supportedNetworks) return null
        val securityRaw = q["security"].orEmpty().trim().lowercase()
        val security = when {
            securityRaw == "reality" || (securityRaw.isEmpty() && q["pbk"].orEmpty().isNotBlank()) -> "reality"
            securityRaw == "tls" || securityRaw == "xtls" -> "tls"
            securityRaw.isEmpty() || securityRaw == "none" -> "none"
            else -> return null
        }
        val sni = q["sni"].orEmpty().trim().ifBlank {
            if (!isIp(host) && security != "none") host else ""
        }
        val stream = JSONObject()
        stream.put("network", network)
        stream.put("security", security)
        if (security == "reality") {
            val reality = buildReality(parts, sni) ?: return null
            stream.put("realitySettings", reality)
        } else if (security == "tls") {
            stream.put("tlsSettings", buildTls(parts, sni))
        }
        putStream(stream, parts, network)
        val settings = JSONObject()
        settings.put("address", host)
        settings.put("port", port)
        settings.put("id", uuid)
        settings.put("encryption", q["encryption"].orEmpty().ifBlank { "none" })
        val flow = q["flow"].orEmpty().trim()
        if (flow.isNotEmpty() && flow != "none") settings.put("flow", flow)
        val outbound = JSONObject()
        outbound.put("protocol", "vless")
        outbound.put("settings", settings)
        outbound.put("streamSettings", stream)
        XrayParsedNode("vless", XrayCatalog.ENGINE_XRAY, outbound.toString())
    }.getOrNull()
}
