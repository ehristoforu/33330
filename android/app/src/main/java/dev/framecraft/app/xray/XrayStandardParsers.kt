package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject

object XrayStandardParsers {
    private val vmessSecurityValues = setOf("auto", "none", "zero", "aes-128-cfb", "aes-128-gcm", "chacha20-poly1305")
    private val shadowsocksMethods = setOf(
        "none", "aes-128-gcm", "aes-192-gcm", "aes-256-gcm", "chacha20-ietf-poly1305", "xchacha20-ietf-poly1305",
        "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305",
        "aes-128-ctr", "aes-192-ctr", "aes-256-ctr", "aes-128-cfb", "aes-192-cfb", "aes-256-cfb",
        "rc4-md5", "chacha20-ietf", "xchacha20",
    )
    private val shadowsocksPlugins = setOf("obfs-local", "simple-obfs", "v2ray-plugin", "shadow-tls")
    private val hysteriaObfsValues = setOf("salamander", "gecko")
    private val hysteria1ObfsValues = setOf("salamander")
    private val tuicCongestion = setOf("cubic", "new_reno", "bbr")
    private val tuicRelayModes = setOf("native", "quic")
    private val durationRegex = Regex("""^(\d+(\.\d+)?(ns|us|µs|μs|ms|s|m|h))+$""")
    private val portPattern = Regex("""^\d+(:\d+)?$""")

    private fun vmessSecurity(raw: String): String {
        val value = raw.trim().lowercase()
        return if (value in vmessSecurityValues) value else "auto"
    }

    private fun safeDuration(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        val normalized = if (value.all { it.isDigit() }) "${value}s" else value
        return if (durationRegex.matches(normalized)) normalized else ""
    }

    fun parseVmess(link: String): XrayParsedNode? = runCatching { parseVmessBody(link) }.getOrNull()

    private fun parseVmessBody(link: String): XrayParsedNode? {
        val payload = link.trim().removePrefix("vmess://").substringBefore('#')
        val decoded = XrayLinks.decodeBase64(payload)
        return if (decoded != null && decoded.trim().startsWith("{")) {
            val obj = JSONObject(decoded)
            val server = obj.optString("add").trim().trim('[', ']')
            val port = obj.opt("port")?.toString()?.toIntOrNull() ?: return null
            val uuid = obj.optString("id").trim()
            if (server.isEmpty() || !XrayLinkValidation.isUuid(uuid)) return null
            val net = obj.optString("net").trim().lowercase()
            val host = obj.optString("host").trim()
            val path = obj.optString("path").trim()
            val transport = when (net) {
                "", "tcp", "raw" -> null
                "ws", "websocket" -> JSONObject().put("type", "ws").put("path", path.ifBlank { "/" }).also { ws ->
                    if (host.isNotEmpty()) ws.put("headers", JSONObject().put("Host", host))
                }
                "grpc" -> JSONObject().put("type", "grpc").put("service_name", path)
                "h2", "http" -> JSONObject().put("type", "http").put("path", path.ifBlank { "/" }).also { h2 ->
                    if (host.isNotEmpty()) h2.put("host", JSONArray(host.split(',').map { it.trim() }.filter { it.isNotEmpty() }))
                }
                "httpupgrade" -> JSONObject().put("type", "httpupgrade").put("path", path.ifBlank { "/" }).put("host", host)
                "quic" -> JSONObject().put("type", "quic")
                else -> return null
            }
            val tlsMode = obj.optString("tls").trim().lowercase()
            val allowInsecure: Any? = obj.opt("allowInsecure") ?: obj.opt("insecure")
            val tls = if (tlsMode == "tls" || tlsMode == "reality") baseTls(
                XrayLinkParts("vmess", "", server, port, "", mapOf(
                    "sni" to obj.optString("sni"),
                    "alpn" to obj.optString("alpn"),
                    "fp" to obj.optString("fp"),
                    "allowInsecure" to (allowInsecure?.toString() ?: ""),
                ), ""),
            ) else null
            val out = outbound("vmess", server, port)
            out.put("uuid", uuid)
            out.put("security", vmessSecurity(obj.optString("scy")))
            out.put("alter_id", obj.opt("aid")?.toString()?.toIntOrNull() ?: 0)
            if (tls != null) out.put("tls", tls)
            if (transport != null) out.put("transport", transport)
            XrayParsedNode("vmess", XrayCatalog.ENGINE_SINGBOX, out.toString(), obj.optString("ps").trim())
        } else {
            val parts = XrayLinks.parse(link) ?: return null
            val port = if (parts.port > 0) parts.port else 443
            val uuid = parts.userInfo.trim()
            if (!XrayLinkValidation.isUuid(uuid)) return null
            val security = parts.q("security").lowercase()
            val tls = if (security == "tls" || security == "reality") baseTls(parts) else null
            val tr = transport(parts)
            val out = outbound("vmess", parts.host, port)
            out.put("uuid", uuid)
            out.put("security", vmessSecurity(parts.q("encryption")))
            out.put("alter_id", parts.q("alterId").toIntOrNull() ?: 0)
            if (tls != null) out.put("tls", tls)
            if (tr != null) out.put("transport", tr)
            XrayParsedNode("vmess", XrayCatalog.ENGINE_SINGBOX, out.toString(), parts.fragment.trim())
        }
    }

    fun parseTrojan(link: String): XrayParsedNode? = runCatching {
        val parts = XrayLinks.parse(link) ?: return null
        if (parts.scheme != "trojan") return null
        val password = parts.userInfo
        if (password.isEmpty()) return null
        val port = if (parts.port > 0) parts.port else 443
        val security = parts.q("security").lowercase()
        if (security == "reality") return null
        val tls = baseTls(parts)
        val tr = transport(parts)
        val out = outbound("trojan", parts.host, port)
        out.put("password", password)
        out.put("tls", tls)
        if (tr != null) out.put("transport", tr)
        XrayParsedNode("trojan", XrayCatalog.ENGINE_SINGBOX, out.toString(), parts.fragment.trim())
    }.getOrNull()

    fun parseShadowsocks(link: String): XrayParsedNode? = runCatching {
        val fragment = link.trim().substringAfter('#', "")
        var raw = link.trim().removePrefix("ss://").substringBefore('#')
        var query = ""
        val queryIdx = raw.indexOf('?')
        if (queryIdx >= 0) {
            query = raw.substring(queryIdx + 1)
            raw = raw.substring(0, queryIdx)
        }
        var method = ""
        var password = ""
        var host = ""
        var port = -1
        val at = raw.lastIndexOf('@')
        if (at >= 0) {
            val userInfoRaw = raw.substring(0, at)
            val hostPort = raw.substring(at + 1)
            val decodedUser = XrayLinks.decodeBase64(userInfoRaw)?.takeIf { it.contains(':') }
                ?: XrayLinks.percentDecode(userInfoRaw)
            val colon = decodedUser.indexOf(':')
            if (colon <= 0) return null
            method = decodedUser.substring(0, colon)
            password = decodedUser.substring(colon + 1)
            val hostPortParts = XrayLinks.parse("ss://$hostPort") ?: return null
            host = hostPortParts.host
            port = hostPortParts.port
        } else {
            val decoded = XrayLinks.decodeBase64(raw) ?: return null
            val legacy = Regex("""(.+?):(.+)@(.+):(\d+)""").find(decoded) ?: return null
            method = legacy.groupValues[1]
            password = legacy.groupValues[2]
            host = legacy.groupValues[3].trim('[', ']')
            port = legacy.groupValues[4].toIntOrNull() ?: return null
        }
        val normalizedMethod = method.trim().lowercase()
        if (normalizedMethod !in shadowsocksMethods || password.isEmpty() || host.isBlank() || port !in 1..65535) return null
        val out = outbound("shadowsocks", host, port)
        out.put("method", normalizedMethod)
        out.put("password", password)
        val pluginRaw = XrayLinks.parseQuery(query)["plugin"].orEmpty().trim()
        if (pluginRaw.isNotEmpty()) {
            val pluginName = pluginRaw.substringBefore(';')
            if (pluginName !in shadowsocksPlugins) return null
            val opts = pluginRaw.substringAfter(';', "")
            out.put("plugin", pluginName)
            if (opts.isNotEmpty()) out.put("plugin_opts", opts)
        }
        XrayParsedNode("shadowsocks", XrayCatalog.ENGINE_SINGBOX, out.toString(), fragment.trim())
    }.getOrNull()

    fun parseSocks(link: String): XrayParsedNode? = runCatching {
        val parts = XrayLinks.parse(link) ?: return null
        val port = if (parts.port > 0) parts.port else 1080
        var user = ""
        var pass = ""
        val info = parts.userInfo
        if (info.contains(':')) {
            user = info.substringBefore(':')
            pass = info.substringAfter(':')
        } else if (info.isNotEmpty()) {
            val decoded = XrayLinks.decodeBase64(info)
            if (decoded != null && decoded.contains(':')) {
                user = decoded.substringBefore(':')
                pass = decoded.substringAfter(':')
            } else {
                user = info
            }
        }
        val out = outbound("socks", parts.host, port)
        out.put("version", "5")
        if (user.isNotEmpty()) out.put("username", user)
        if (pass.isNotEmpty()) out.put("password", pass)
        XrayParsedNode("socks", XrayCatalog.ENGINE_SINGBOX, out.toString(), parts.fragment.trim())
    }.getOrNull()

    fun parseHysteria(link: String): XrayParsedNode? = runCatching {
        val parts = XrayLinks.parse(link) ?: return null
        val port = if (parts.port > 0) parts.port else 443
        val v1 = parts.scheme == "hysteria"
        if (v1) {
            val out = outbound("hysteria", parts.host, port)
            val up = ((parts.q("upmbps").ifBlank { parts.q("up") }).toIntOrNull() ?: 10).coerceAtLeast(1)
            val down = ((parts.q("downmbps").ifBlank { parts.q("down") }).toIntOrNull() ?: 50).coerceAtLeast(1)
            out.put("up_mbps", up)
            out.put("down_mbps", down)
            val auth = parts.q("auth").ifBlank { parts.userInfo }
            if (auth.isNotEmpty()) out.put("auth_str", auth)
            val obfs = parts.q("obfs").trim().lowercase()
            if (obfs.isNotEmpty() && obfs != "none") {
                if (obfs !in hysteria1ObfsValues) return null
                out.put("obfs", obfs)
            }
            out.put("tls", baseTls(parts))
            XrayParsedNode("hysteria", XrayCatalog.ENGINE_SINGBOX, out.toString(), parts.fragment.trim())
        } else {
            val password = parts.userInfo
            val out = outbound("hysteria2", parts.host, port)
            if (password.isNotEmpty()) out.put("password", password)
            val obfs = parts.q("obfs").trim().lowercase()
            if (obfs.isNotEmpty() && obfs != "none") {
                if (obfs !in hysteriaObfsValues) return null
                val obfsObj = JSONObject().put("type", obfs)
                val obfsPassword = parts.q("obfs-password").ifBlank { parts.q("obfs_password") }
                if (obfsPassword.isNotEmpty()) obfsObj.put("password", obfsPassword)
                out.put("obfs", obfsObj)
            }
            val mport = parts.q("mport").ifBlank { parts.q("ports") }
            if (mport.isNotEmpty()) {
                val ports = mport.split(',').map { item ->
                    item.trim().replace("-", ":")
                }.filter { portPattern.matches(it) }
                if (ports.isNotEmpty()) out.put("server_ports", JSONArray(ports))
            }
            val hop = safeDuration(parts.q("hop_interval"))
            if (hop.isNotEmpty()) out.put("hop_interval", hop)
            out.put("tls", baseTls(parts))
            XrayParsedNode("hysteria2", XrayCatalog.ENGINE_SINGBOX, out.toString(), parts.fragment.trim())
        }
    }.getOrNull()

    fun parseTuic(link: String): XrayParsedNode? = runCatching {
        val parts = XrayLinks.parse(link) ?: return null
        val port = if (parts.port > 0) parts.port else 443
        val info = parts.userInfo
        if (!info.contains(':')) return null
        val uuid = info.substringBefore(':')
        val password = info.substringAfter(':')
        val out = outbound("tuic", parts.host, port)
        out.put("uuid", uuid)
        out.put("password", password)
        val cc = parts.q("congestion_control").ifBlank { parts.q("congestion-controller") }.trim().lowercase()
        if (cc in tuicCongestion) out.put("congestion_control", cc)
        val relay = parts.q("udp_relay_mode").trim().lowercase()
        if (relay in tuicRelayModes) out.put("udp_relay_mode", relay)
        out.put("tls", baseTls(parts))
        XrayParsedNode("tuic", XrayCatalog.ENGINE_SINGBOX, out.toString(), parts.fragment.trim())
    }.getOrNull()

    fun parseAnytls(link: String): XrayParsedNode? = runCatching {
        val parts = XrayLinks.parse(link) ?: return null
        val port = if (parts.port > 0) parts.port else 443
        val password = parts.userInfo
        if (password.isEmpty()) return null
        val out = outbound("anytls", parts.host, port)
        out.put("password", password)
        out.put("tls", baseTls(parts))
        XrayParsedNode("anytls", XrayCatalog.ENGINE_SINGBOX, out.toString(), parts.fragment.trim())
    }.getOrNull()

    fun parseShadowTls(link: String): XrayParsedNode? = runCatching {
        val parts = XrayLinks.parse(link) ?: return null
        val port = if (parts.port > 0) parts.port else 443
        val password = parts.userInfo
        if (password.isEmpty()) return null
        val out = outbound("shadowtls", parts.host, port)
        out.put("version", (parts.q("version").toIntOrNull() ?: 3).coerceIn(1, 3))
        out.put("password", password)
        out.put("tls", baseTls(parts))
        XrayParsedNode("shadowtls", XrayCatalog.ENGINE_SINGBOX, out.toString(), parts.fragment.trim())
    }.getOrNull()
}
