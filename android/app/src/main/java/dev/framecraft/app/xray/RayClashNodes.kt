package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject

internal object RayClashNodes {
    private fun str(map: Map<String, Any?>, key: String): String = when (val v = map[key]) {
        null -> ""
        is Map<*, *> -> ""
        is List<*> -> v.joinToString(",") { it?.toString().orEmpty() }
        else -> v.toString().trim()
    }

    private fun bool(map: Map<String, Any?>, key: String): Boolean =
        str(map, key).lowercase() in setOf("true", "1", "yes", "on")

    @Suppress("UNCHECKED_CAST")
    private fun obj(map: Map<String, Any?>, key: String): Map<String, Any?>? =
        map[key] as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun list(map: Map<String, Any?>, key: String): List<Any?> =
        map[key] as? List<Any?> ?: emptyList()

    private fun applyEch(tls: JSONObject, map: Map<String, Any?>) {
        val opts = obj(map, "ech-opts") ?: return
        val config = XrayLinkValidation.echConfigList(str(opts, "config"))
        if (config.isNotEmpty()) tls.put("ech", JSONObject().put("enabled", true).put("config", config))
    }

    fun toNode(map: Map<String, Any?>): XrayParsedNode? {
        val kind = str(map, "type").lowercase()
        val server = str(map, "server")
        val port = str(map, "port").toIntOrNull() ?: return null
        if (server.isBlank() || port !in 1..65535) return null
        val name = str(map, "name")
        val out = JSONObject().put("tag", name)
        val tlsMode = str(map, "tls").lowercase()
        val hasTls = bool(map, "tls") || tlsMode == "true"
        val reality = obj(map, "reality-opts")
        val network = str(map, "network").lowercase().ifBlank { "tcp" }
        when (kind) {
            "vless" -> {
                val uuid = str(map, "uuid")
                if (uuid.isBlank()) return null
                out.put("type", "vless").put("server", server).put("server_port", port)
                    .put("uuid", uuid)
                str(map, "flow").takeIf { it.isNotBlank() }?.let { out.put("flow", it) }
            }
            "vmess" -> {
                val uuid = str(map, "uuid")
                if (uuid.isBlank()) return null
                out.put("type", "vmess").put("server", server).put("server_port", port)
                    .put("uuid", uuid)
                    .put("alter_id", str(map, "alterId").toIntOrNull() ?: str(map, "alterid").toIntOrNull() ?: 0)
                    .put("security", str(map, "cipher").ifBlank { "auto" })
            }
            "trojan" -> {
                val password = str(map, "password")
                if (password.isBlank()) return null
                out.put("type", "trojan").put("server", server).put("server_port", port).put("password", password)
            }
            "ss", "shadowsocks" -> {
                val method = str(map, "cipher")
                val password = str(map, "password")
                if (method.isBlank() || password.isBlank()) return null
                out.put("type", "shadowsocks").put("server", server).put("server_port", port)
                    .put("method", method).put("password", password)
                str(map, "plugin").takeIf { it.isNotBlank() }?.let { out.put("plugin", it) }
                val opts = map["plugin-opts"]
                if (opts is Map<*, *>) {
                    val text = (opts as Map<*, *>).entries.joinToString(";") { "${it.key}=${it.value}" }
                    if (text.isNotBlank()) out.put("plugin_opts", text)
                }
            }
            "hysteria2", "hy2" -> {
                val password = str(map, "password").ifBlank { str(map, "auth") }
                out.put("type", "hysteria2").put("server", server).put("server_port", port)
                if (password.isNotBlank()) out.put("password", password)
                str(map, "obfs").takeIf { it.isNotBlank() && it != "none" }?.let { obfs ->
                    val o = JSONObject().put("type", obfs)
                    str(map, "obfs-password").takeIf { it.isNotBlank() }?.let { o.put("password", it) }
                    out.put("obfs", o)
                }
                val ports = str(map, "ports").takeIf { it.isNotBlank() }
                if (ports != null) {
                    val list = ports.split(',').map { it.trim().replace("-", ":") }.filter { Regex("""^\d+(:\d+)?$""").matches(it) }
                    if (list.isNotEmpty()) out.put("server_ports", JSONArray(list))
                }
            }
            "tuic" -> {
                val uuid = str(map, "uuid")
                val password = str(map, "password")
                val token = str(map, "token")
                out.put("type", "tuic").put("server", server).put("server_port", port)
                if (uuid.isNotBlank()) out.put("uuid", uuid)
                if (password.isNotBlank()) out.put("password", password)
                if (token.isNotBlank() && uuid.isBlank()) out.put("token", token)
                str(map, "congestion-controller").takeIf { it.isNotBlank() }?.let { out.put("congestion_control", it) }
                str(map, "udp-relay-mode").takeIf { it.isNotBlank() }?.let { out.put("udp_relay_mode", it) }
            }
            "socks5", "socks" -> {
                out.put("type", "socks").put("server", server).put("server_port", port).put("version", "5")
                str(map, "username").takeIf { it.isNotBlank() }?.let { out.put("username", it) }
                str(map, "password").takeIf { it.isNotBlank() }?.let { out.put("password", it) }
                return XrayParsedNode("socks", XrayCatalog.ENGINE_SINGBOX, out.toString(), name)
            }
            "http" -> {
                out.put("type", "http").put("server", server).put("server_port", port)
                str(map, "username").takeIf { it.isNotBlank() }?.let { out.put("username", it) }
                str(map, "password").takeIf { it.isNotBlank() }?.let { out.put("password", it) }
                if (hasTls) {
                    val t = JSONObject().put("enabled", true)
                    str(map, "sni").takeIf { it.isNotBlank() }?.let { t.put("server_name", it) }
                    if (bool(map, "skip-cert-verify")) t.put("insecure", true)
                    out.put("tls", t)
                }
                return XrayParsedNode("http", XrayCatalog.ENGINE_SINGBOX, out.toString(), name)
            }
            else -> return null
        }
        val transport = clashTransport(network, map)
        if (transport != null) out.put("transport", transport)
        if (kind != "hysteria2" && kind != "hy2" && kind != "tuic") {
            val needsTls = hasTls || reality != null || kind == "trojan" || network == "ws" || network == "grpc" || network == "h2"
            if (needsTls) {
                val tls = JSONObject().put("enabled", true)
                str(map, "servername").ifBlank { str(map, "sni") }.takeIf { it.isNotBlank() }?.let { tls.put("server_name", it) }
                if (bool(map, "skip-cert-verify")) tls.put("insecure", true)
                val alpn = list(map, "alpn").mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
                if (alpn.isNotEmpty()) tls.put("alpn", JSONArray(alpn))
                val fp = XrayLinkValidation.singBoxFingerprint(str(map, "client-fingerprint").ifBlank { str(map, "fingerprint") })
                if (fp.isNotEmpty()) tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
                if (reality != null) {
                    val r = JSONObject().put("enabled", true)
                    str(reality, "public-key").takeIf { it.isNotBlank() }?.let { r.put("public_key", it) }
                    str(reality, "short-id").takeIf { it.isNotBlank() }?.let { r.put("short_id", it) }
                    tls.put("reality", r)
                }
                applyEch(tls, map)
                out.put("tls", tls)
            }
        } else if (kind == "tuic" || kind == "hysteria2" || kind == "hy2") {
            val tls = JSONObject().put("enabled", true)
            str(map, "sni").takeIf { it.isNotBlank() }?.let { tls.put("server_name", it) }
            if (bool(map, "skip-cert-verify")) tls.put("insecure", true)
            val alpn = list(map, "alpn").mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
            if (alpn.isNotEmpty()) tls.put("alpn", JSONArray(alpn))
            applyEch(tls, map)
            out.put("tls", tls)
        }
        return XrayParsedNode(str(map, "type").lowercase().let { if (it == "ss") "shadowsocks" else if (it == "hy2") "hysteria2" else it }, XrayCatalog.ENGINE_SINGBOX, out.toString(), name)
    }

    private fun clashTransport(network: String, map: Map<String, Any?>): JSONObject? {
        return when (network) {
            "ws" -> {
                val opts = obj(map, "ws-opts") ?: emptyMap()
                val tr = JSONObject().put("type", "ws").put("path", str(opts, "path").ifBlank { "/" })
                val host = obj(opts, "headers")?.let { str(it, "Host").ifBlank { str(it, "host") } }.orEmpty().ifBlank { str(map, "ws-host") }
                if (host.isNotBlank()) tr.put("headers", JSONObject().put("Host", host))
                val ed = str(opts, "max-early-data").toIntOrNull()
                if (ed != null && ed > 0) tr.put("max_early_data", ed)
                str(opts, "early-data-header-name").takeIf { it.isNotBlank() }?.let { tr.put("early_data_header_name", it) }
                tr
            }
            "grpc" -> {
                val opts = obj(map, "grpc-opts") ?: emptyMap()
                JSONObject().put("type", "grpc").put("service_name", str(opts, "grpc-service-name").ifBlank { "/" })
            }
            "h2", "http" -> {
                val opts = obj(map, "h2-opts") ?: obj(map, "http-opts") ?: emptyMap()
                val tr = JSONObject().put("type", "http").put("path", str(opts, "path").ifBlank { "/" })
                val hosts = list(opts, "host").mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
                if (hosts.isNotEmpty()) tr.put("host", JSONArray(hosts))
                tr
            }
            else -> null
        }
    }
}
