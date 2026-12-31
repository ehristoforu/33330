package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject

object RayEngineConverter {
    private val xrayConvertible = setOf("vless", "vmess", "trojan", "shadowsocks", "socks", "http", "wireguard")

    fun toXray(sing: JSONObject): JSONObject? = RayToXrayConverter.convert(sing)

    fun convert(node: XrayNode, preferredEngine: String): XrayNode? {
        val engine = RayConfig.normalizeEngine(preferredEngine)
        if (engine == RayConfig.ENGINE_AUTO) return node
        if (engine == node.engine) return node
        val source = runCatching { JSONObject(node.configJson) }.getOrNull() ?: return null
        val converted = if (engine == XrayCatalog.ENGINE_SINGBOX) {
            toSingBox(source)
        } else {
            toXray(source)
        } ?: return null
        val config = converted.toString()
        return node.copy(
            engine = engine,
            configJson = config,
            fingerprint = XrayCache.fingerprint(engine, config),
        )
    }

    private fun firstServer(settings: JSONObject): JSONObject? {
        if (settings.has("address")) return settings
        val arrays = listOf("servers", "vnext")
        for (name in arrays) {
            val arr = settings.optJSONArray(name) ?: continue
            val first = arr.optJSONObject(0) ?: continue
            return first
        }
        return null
    }

    private fun xrayToSingTransport(stream: JSONObject): JSONObject? {
        val network = stream.optString("network").lowercase().ifBlank { "tcp" }
        return when (network) {
            "tcp", "raw", "" -> null
            "ws" -> {
                val ws = stream.optJSONObject("wsSettings") ?: JSONObject()
                val tr = JSONObject().put("type", "ws").put("path", ws.optString("path").ifBlank { "/" })
                val host = ws.optString("host").ifBlank {
                    ws.optJSONObject("headers")?.let { h ->
                        h.optString("Host").ifBlank {
                            val arr = h.optJSONArray("Host")
                            if (arr != null && arr.length() > 0) arr.optString(0) else ""
                        }
                    }.orEmpty()
                }
                if (host.isNotBlank()) tr.put("headers", JSONObject().put("Host", host))
                ws.optInt("maxEarlyData", 0).takeIf { it > 0 }?.let { tr.put("max_early_data", it) }
                ws.optString("earlyDataHeaderName").takeIf { it.isNotBlank() }?.let { tr.put("early_data_header_name", it) }
                tr
            }
            "grpc" -> {
                val g = stream.optJSONObject("grpcSettings") ?: JSONObject()
                val tr = JSONObject().put("type", "grpc").put("service_name", g.optString("serviceName").ifBlank { "/" })
                if (g.optBoolean("multiMode", false)) tr.put("multi_mode", true)
                tr
            }
            "http", "h2" -> {
                val h = stream.optJSONObject("httpSettings") ?: JSONObject()
                val tr = JSONObject().put("type", "http").put("path", h.optString("path").ifBlank { "/" })
                val hosts = ArrayList<String>()
                h.optJSONArray("host")?.let { arr -> for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { hosts += it } }
                h.optString("host").trim().takeIf { it.isNotEmpty() }?.let { hosts += it }
                if (hosts.isNotEmpty()) tr.put("host", JSONArray(hosts.distinct()))
                tr
            }
            "httpupgrade" -> {
                val u = stream.optJSONObject("httpupgradeSettings") ?: JSONObject()
                val tr = JSONObject().put("type", "httpupgrade").put("path", u.optString("path").ifBlank { "/" })
                val host = u.optString("host").trim()
                if (host.isNotBlank()) tr.put("host", host)
                tr
            }
            else -> null
        }
    }

    private fun xrayToSingTls(stream: JSONObject): JSONObject? {
        val security = stream.optString("security").lowercase()
        if (security != "tls" && security != "reality") return null
        val tls = JSONObject().put("enabled", true)
        if (security == "reality") {
            val r = stream.optJSONObject("realitySettings") ?: JSONObject()
            r.optString("serverName").takeIf { it.isNotBlank() }?.let { tls.put("server_name", it) }
            val fp = XrayLinkValidation.singBoxFingerprint(r.optString("fingerprint"))
            if (fp.isNotEmpty()) tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
            val reality = JSONObject().put("enabled", true).put("public_key", r.optString("password"))
            r.optString("shortId").takeIf { it.isNotBlank() }?.let { reality.put("short_id", it) }
            tls.put("reality", reality)
            val realityEch = XrayLinkValidation.echConfigList(r.optString("echConfigList"))
            if (realityEch.isNotEmpty()) tls.put("ech", JSONObject().put("enabled", true).put("config", realityEch))
            return tls
        }
        val t = stream.optJSONObject("tlsSettings") ?: JSONObject()
        t.optString("serverName").takeIf { it.isNotBlank() }?.let { tls.put("server_name", it) }
        if (t.optBoolean("allowInsecure", false)) tls.put("insecure", true)
        val alpn = ArrayList<String>()
        t.optJSONArray("alpn")?.let { arr -> for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { alpn += it } }
        t.optString("alpn").split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { if (it !in alpn) alpn += it }
        if (alpn.isNotEmpty()) tls.put("alpn", JSONArray(alpn))
        val fp = XrayLinkValidation.singBoxFingerprint(t.optString("fingerprint"))
        if (fp.isNotEmpty()) tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
        val ech = XrayLinkValidation.echConfigList(t.optString("echConfigList"))
        if (ech.isNotEmpty()) tls.put("ech", JSONObject().put("enabled", true).put("config", ech))
        return tls
    }

    fun toSingBox(xray: JSONObject): JSONObject? {
        val protocol = xray.optString("protocol").lowercase()
        if (protocol !in xrayConvertible) return null
        val settings = xray.optJSONObject("settings") ?: return null
        val server = firstServer(settings) ?: return null
        val address = server.optString("address").trim()
        val port = server.optInt("port", 0)
        if (address.isBlank() || port !in 1..65535) return null
        if (protocol == "wireguard") return wireguardToSingBox(address, port, settings)
        val out = JSONObject().put("type", protocol).put("server", address).put("server_port", port)
        val user = server.optJSONArray("users")?.optJSONObject(0) ?: server
        when (protocol) {
            "vless" -> {
                out.put("uuid", server.optString("id").ifBlank { user.optString("id") })
                val encryption = server.optString("encryption").ifBlank { "none" }
                if (encryption != "none") return null
                server.optString("flow").ifBlank { user.optString("flow") }.takeIf { it.isNotBlank() }?.let { out.put("flow", it) }
            }
            "vmess" -> {
                out.put("uuid", server.optString("id").ifBlank { user.optString("id") })
                out.put("security", server.optString("security").ifBlank { user.optString("security").ifBlank { "auto" } })
                out.put("alter_id", server.optInt("alterId", user.optInt("alterId", 0)))
            }
            "trojan" -> {
                val password = server.optString("password")
                if (password.isBlank()) return null
                out.put("password", password)
            }
            "shadowsocks" -> {
                val method = server.optString("method")
                val password = server.optString("password")
                if (method.isBlank() || password.isBlank()) return null
                out.put("method", method)
                out.put("password", password)
            }
            "socks", "http" -> {
                val users = server.optJSONArray("users")
                val first = users?.optJSONObject(0)
                val user = server.optString("username").ifBlank { first?.optString("user").orEmpty() }
                val pass = server.optString("password").ifBlank { first?.optString("pass").orEmpty() }
                if (protocol == "socks") out.put("version", "5")
                if (user.isNotEmpty()) out.put("username", user)
                if (pass.isNotEmpty()) out.put("password", pass)
            }
        }
        val stream = xray.optJSONObject("streamSettings")
        if (stream != null) {
            val network = stream.optString("network").lowercase().ifBlank { "tcp" }
            val transport = xrayToSingTransport(stream)
            if (network !in setOf("tcp", "raw") && transport == null) return null
            if (transport != null) out.put("transport", transport)
            val tls = xrayToSingTls(stream)
            if (tls != null) out.put("tls", tls)
        }
        return out
    }

    private fun wireguardToSingBox(address: String, port: Int, settings: JSONObject): JSONObject? {
        val peer = settings.optJSONArray("peers")?.optJSONObject(0) ?: return null
        val privateKey = settings.optString("secretKey")
        val publicKey = peer.optString("publicKey")
        if (privateKey.isBlank() || publicKey.isBlank()) return null
        val out = JSONObject()
            .put("type", "wireguard")
            .put("server", address)
            .put("server_port", port)
            .put("local_address", settings.optJSONArray("address") ?: JSONArray(listOf("10.0.0.1")))
            .put("private_key", privateKey)
            .put("peer_public_key", publicKey)
        peer.optString("preSharedKey").takeIf { it.isNotBlank() }?.let { out.put("pre_shared_key", it) }
        settings.optInt("mtu", 0).takeIf { it > 0 }?.let { out.put("mtu", it) }
        settings.optJSONArray("reserved")?.let { out.put("reserved", it) }
        return out
    }
}
