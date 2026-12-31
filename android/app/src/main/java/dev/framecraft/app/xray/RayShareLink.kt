package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Base64

object RayShareLink {
    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun b64(value: String): String =
        Base64.getEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun query(pairs: List<Pair<String, String>>): String {
        val parts = pairs.mapNotNull { (key, value) -> value.takeIf { it.isNotEmpty() }?.let { "$key=${enc(it)}" } }
        return if (parts.isEmpty()) "" else "?" + parts.joinToString("&")
    }

    private fun hostPort(host: String, port: Int): String =
        if (host.contains(':') && !host.startsWith("[")) "[$host]:$port" else "$host:$port"

    private fun alpnJoin(value: String): String =
        value.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(",")

    private fun tlsFields(obj: JSONObject): List<Pair<String, String>> {
        val tls = obj.optJSONObject("tls") ?: return emptyList()
        if (!tls.optBoolean("enabled", true)) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        tls.optString("server_name").takeIf { it.isNotBlank() }?.let { out += "sni" to it }
        if (tls.optBoolean("insecure", false) || tls.optBoolean("allowInsecure", false)) {
            out += "allowInsecure" to "1"
        }
        tls.optJSONArray("alpn")?.let { arr ->
            val items = ArrayList<String>()
            for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { items += it }
            if (items.isNotEmpty()) out += "alpn" to items.joinToString(",")
        }
        tls.optJSONObject("utls")?.optString("fingerprint")?.takeIf { it.isNotBlank() }?.let { out += "fp" to it }
        val ech = tls.optJSONObject("ech")
        if (ech != null && ech.optBoolean("enabled", true)) {
            ech.optString("config").takeIf { it.isNotBlank() }?.let { out += "ech" to it }
        }
        return out
    }

    private fun securityOf(obj: JSONObject): String {
        val tls = obj.optJSONObject("tls") ?: return "none"
        if (!tls.optBoolean("enabled", true)) return "none"
        val reality = tls.optJSONObject("reality")
        return if (reality != null && reality.optBoolean("enabled", false)) "reality" else "tls"
    }

    private fun realityFields(obj: JSONObject): List<Pair<String, String>> {
        val reality = obj.optJSONObject("tls")?.optJSONObject("reality") ?: return emptyList()
        if (!reality.optBoolean("enabled", false)) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        reality.optString("public_key").takeIf { it.isNotBlank() }?.let { out += "pbk" to it }
        reality.optString("short_id").takeIf { it.isNotBlank() }?.let { out += "sid" to it }
        out += "spx" to reality.optString("spx").ifBlank { "/" }
        return out
    }

    private fun transportFields(obj: JSONObject): List<Pair<String, String>> {
        val tr = obj.optJSONObject("transport") ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        when (tr.optString("type").lowercase()) {
            "ws" -> {
                out += "type" to "ws"
                out += "path" to tr.optString("path").ifBlank { "/" }
                tr.optJSONObject("headers")?.optString("Host")?.takeIf { it.isNotBlank() }?.let { out += "host" to it }
            }
            "grpc" -> {
                out += "type" to "grpc"
                out += "serviceName" to tr.optString("service_name").ifBlank { "/" }
            }
            "http" -> {
                out += "type" to "http"
                out += "path" to tr.optString("path").ifBlank { "/" }
                tr.optJSONArray("host")?.let { arr ->
                    val items = ArrayList<String>()
                    for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { items += it }
                    if (items.isNotEmpty()) out += "host" to items.joinToString(",")
                }
            }
            "httpupgrade" -> {
                out += "type" to "httpupgrade"
                out += "path" to tr.optString("path").ifBlank { "/" }
                tr.optString("host").takeIf { it.isNotBlank() }?.let { out += "host" to it }
            }
            "quic" -> out += "type" to "quic"
        }
        return out
    }

    private fun singLink(obj: JSONObject, name: String): String? {
        val type = obj.optString("type").lowercase()
        val host = obj.optString("server").trim()
        val port = obj.optInt("server_port", 0)
        if (host.isBlank() || port !in 1..65535) return null
        val tag = if (name.isBlank()) "" else "#${enc(name)}"
        return when (type) {
            "vless", "trojan" -> {
                val secret = if (type == "vless") obj.optString("uuid") else obj.optString("password")
                if (secret.isBlank()) return null
                val params = ArrayList<Pair<String, String>>()
                if (type == "vless") {
                    params += "encryption" to "none"
                    obj.optString("flow").takeIf { it.isNotBlank() }?.let { params += "flow" to it }
                }
                params += "security" to securityOf(obj)
                params += tlsFields(obj)
                params += realityFields(obj)
                params += transportFields(obj)
                "$type://${enc(secret)}@${hostPort(host, port)}${query(params)}$tag"
            }
            "vmess" -> {
                val uuid = obj.optString("uuid")
                if (uuid.isBlank()) return null
                val tr = obj.optJSONObject("transport")
                val net = when (tr?.optString("type")?.lowercase()) {
                    "ws" -> "ws"
                    "grpc" -> "grpc"
                    "http" -> "h2"
                    "httpupgrade" -> "httpupgrade"
                    "quic" -> "quic"
                    else -> "tcp"
                }
                val hostHeader = tr?.optJSONObject("headers")?.optString("Host").orEmpty().ifBlank { tr?.optString("host").orEmpty() }
                val path = tr?.optString("path").orEmpty().ifBlank { tr?.optString("service_name").orEmpty() }
                val json = JSONObject()
                    .put("v", "2")
                    .put("ps", name)
                    .put("add", host)
                    .put("port", port.toString())
                    .put("id", uuid)
                    .put("aid", obj.optInt("alter_id", 0).toString())
                    .put("scy", obj.optString("security").ifBlank { "auto" })
                    .put("net", net)
                    .put("type", "none")
                    .put("host", hostHeader)
                    .put("path", path)
                    .put("tls", if (securityOf(obj) == "none") "" else "tls")
                    .put("sni", obj.optJSONObject("tls")?.optString("server_name").orEmpty())
                    .put("alpn", obj.optJSONObject("tls")?.optJSONArray("alpn")?.let { arr ->
                        (0 until arr.length()).map { arr.optString(it) }.joinToString(",")
                    }.orEmpty())
                    .put("fp", obj.optJSONObject("tls")?.optJSONObject("utls")?.optString("fingerprint").orEmpty())
                "vmess://${b64(json.toString())}"
            }
            "shadowsocks" -> {
                val method = obj.optString("method")
                val password = obj.optString("password")
                if (method.isBlank() || password.isBlank()) return null
                val userInfo = b64("$method:$password")
                val params = ArrayList<Pair<String, String>>()
                obj.optString("plugin").takeIf { it.isNotBlank() }?.let { plugin ->
                    val opts = obj.optString("plugin_opts")
                    params += "plugin" to if (opts.isBlank()) plugin else "$plugin;$opts"
                }
                "ss://$userInfo@${hostPort(host, port)}${query(params)}$tag"
            }
            "socks", "http" -> {
                val user = obj.optString("username")
                val pass = obj.optString("password")
                val auth = when {
                    user.isNotEmpty() && pass.isNotEmpty() -> "${enc(user)}:${enc(pass)}@"
                    user.isNotEmpty() -> "${enc(user)}@"
                    else -> ""
                }
                val scheme = if (type == "socks") "socks" else if (securityOf(obj) == "none") "http" else "https"
                "$scheme://$auth${hostPort(host, port)}$tag"
            }
            "hysteria2" -> {
                val password = obj.optString("password")
                val params = ArrayList<Pair<String, String>>()
                params += tlsFields(obj)
                obj.optJSONObject("obfs")?.let { obfs ->
                    params += "obfs" to obfs.optString("type")
                    obfs.optString("password").takeIf { it.isNotBlank() }?.let { params += "obfs-password" to it }
                }
                "hysteria2://${enc(password)}@${hostPort(host, port)}${query(params)}$tag"
            }
            "hysteria" -> {
                val auth = obj.optString("auth_str")
                val params = ArrayList<Pair<String, String>>()
                params += "upmbps" to obj.optInt("up_mbps", 10).toString()
                params += "downmbps" to obj.optInt("down_mbps", 50).toString()
                params += tlsFields(obj)
                "hysteria://${hostPort(host, port)}${query(params)}$tag"
            }
            "tuic" -> {
                val uuid = obj.optString("uuid")
                val password = obj.optString("password")
                val token = obj.optString("token")
                if (uuid.isBlank() && token.isBlank()) return null
                val auth = if (token.isNotBlank() && uuid.isBlank()) enc(token) else "${enc(uuid)}:${enc(password)}"
                val params = ArrayList<Pair<String, String>>()
                params += tlsFields(obj)
                obj.optString("congestion_control").takeIf { it.isNotBlank() }?.let { params += "congestion_control" to it }
                obj.optString("udp_relay_mode").takeIf { it.isNotBlank() }?.let { params += "udp_relay_mode" to it }
                "tuic://$auth@${hostPort(host, port)}${query(params)}$tag"
            }
            "anytls" -> {
                val password = obj.optString("password")
                if (password.isBlank()) return null
                val params = ArrayList<Pair<String, String>>()
                params += tlsFields(obj)
                "anytls://${enc(password)}@${hostPort(host, port)}${query(params)}$tag"
            }
            else -> null
        }
    }

    fun link(node: XrayNode): String? {
        val raw = runCatching { JSONObject(node.configJson) }.getOrNull() ?: return null
        val sing = if (node.engine == XrayCatalog.ENGINE_XRAY) {
            RayEngineConverter.toSingBox(raw) ?: return null
        } else {
            raw
        }
        val name = node.name.ifBlank { "${sing.optString("type")} ${sing.optString("server")}" }
        return runCatching { singLink(sing, name) }.getOrNull()
    }
}
