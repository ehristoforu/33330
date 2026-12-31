package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject

internal object RayToXrayConverter {
    private val singBoxConvertible = setOf("vless", "vmess", "trojan", "shadowsocks", "socks", "http", "wireguard")

    private fun singToXrayTransport(tr: JSONObject?): JSONObject? {
        if (tr == null) return null
        val type = tr.optString("type").lowercase()
        val stream = JSONObject()
        when (type) {
            "ws" -> {
                stream.put("network", "ws")
                val ws = JSONObject().put("path", tr.optString("path").ifBlank { "/" })
                val host = tr.optJSONObject("headers")?.optString("Host").orEmpty().ifBlank { tr.optString("host") }
                if (host.isNotBlank()) ws.put("host", host)
                tr.optInt("max_early_data", 0).takeIf { it > 0 }?.let { ws.put("maxEarlyData", it) }
                tr.optString("early_data_header_name").takeIf { it.isNotBlank() }?.let { ws.put("earlyDataHeaderName", it) }
                stream.put("wsSettings", ws)
            }
            "grpc" -> stream.put("network", "grpc").put("grpcSettings", JSONObject()
                .put("serviceName", tr.optString("service_name").ifBlank { "/" })
                .also { if (tr.optBoolean("multi_mode", false)) it.put("multiMode", true) })
            "http" -> {
                stream.put("network", "http")
                val http = JSONObject().put("path", tr.optString("path").ifBlank { "/" })
                val hosts = ArrayList<String>()
                tr.optJSONArray("host")?.let { arr -> for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { hosts += it } }
                tr.optString("host").split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { if (it !in hosts) hosts += it }
                if (hosts.isNotEmpty()) http.put("host", JSONArray(hosts))
                stream.put("httpSettings", http)
            }
            "httpupgrade" -> {
                stream.put("network", "httpupgrade")
                val up = JSONObject().put("path", tr.optString("path").ifBlank { "/" })
                val host = tr.optString("host").takeIf { it.isNotBlank() } ?: tr.optJSONObject("headers")?.optString("Host").orEmpty()
                if (host.isNotBlank()) up.put("host", host)
                stream.put("httpupgradeSettings", up)
            }
            else -> return null
        }
        return stream
    }

    private fun applySingTls(stream: JSONObject, tls: JSONObject?) {
        if (tls == null || !tls.optBoolean("enabled", true)) return
        if (tls.optBoolean("insecure", false) || tls.optBoolean("allowInsecure", false)) {
            stream.put("security", "tls")
            stream.put("tlsSettings", JSONObject().put("allowInsecure", true))
        }
        val reality = tls.optJSONObject("reality")
        if (reality != null && reality.optBoolean("enabled", false)) {
            stream.put("security", "reality")
            val r = JSONObject()
            tls.optString("server_name").takeIf { it.isNotBlank() }?.let { r.put("serverName", it) }
            r.put("password", reality.optString("public_key"))
            reality.optString("short_id").takeIf { it.isNotBlank() }?.let { r.put("shortId", it) }
            val fp = tls.optJSONObject("utls")?.optString("fingerprint").orEmpty()
            r.put("fingerprint", XrayLinkValidation.realityFingerprint(fp))
            stream.put("realitySettings", r)
            return
        }
        stream.put("security", "tls")
        val t = JSONObject()
        tls.optString("server_name").takeIf { it.isNotBlank() }?.let { t.put("serverName", it) }
        if (tls.optBoolean("insecure", false)) t.put("allowInsecure", true)
        tls.optJSONArray("alpn")?.let { arr ->
            val items = ArrayList<String>()
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { items += it }
            if (items.isNotEmpty()) t.put("alpn", JSONArray(items))
        }
        val fp = XrayLinkValidation.tlsFingerprint(tls.optJSONObject("utls")?.optString("fingerprint").orEmpty())
        if (fp.isNotEmpty() && fp != "unsafe") t.put("fingerprint", fp)
        val echConfig = tls.optJSONObject("ech")?.let { ech ->
            if (ech.optBoolean("enabled", true)) XrayLinkValidation.echConfigList(ech.optString("config")) else ""
        }.orEmpty()
        if (echConfig.isNotEmpty()) t.put("echConfigList", echConfig)
        stream.put("tlsSettings", t)
    }

    fun convert(sing: JSONObject): JSONObject? {
        val type = sing.optString("type").lowercase()
        if (type !in singBoxConvertible) return null
        val server = sing.optString("server").trim()
        val port = sing.optInt("server_port", 0)
        if (server.isBlank() || port !in 1..65535) return null
        val out = JSONObject().put("protocol", type)
        val settings = JSONObject()
        if (type == "socks" || type == "http") {
            val proxy = JSONObject().put("address", server).put("port", port)
            val user = sing.optString("username")
            val pass = sing.optString("password")
            if (user.isNotEmpty() || pass.isNotEmpty()) {
                proxy.put("users", JSONArray().put(JSONObject().put("user", user).put("pass", pass)))
            }
            settings.put("servers", JSONArray().put(proxy))
        } else if (type == "wireguard") {
            val wg = JSONObject()
                .put("secretKey", sing.optString("private_key"))
                .put("address", sing.optJSONArray("local_address") ?: JSONArray(listOf("10.0.0.1")))
            val peer = JSONObject()
                .put("publicKey", sing.optString("peer_public_key"))
                .put("endpoint", "${if (server.contains(':')) "[$server]" else server}:$port")
            sing.optString("pre_shared_key").takeIf { it.isNotBlank() }?.let { peer.put("preSharedKey", it) }
            wg.put("peers", JSONArray().put(peer))
            sing.optInt("mtu", 0).takeIf { it > 0 }?.let { wg.put("mtu", it) }
            sing.optJSONArray("reserved")?.let { wg.put("reserved", it) }
            out.put("settings", wg)
            return out
        } else {
            when (type) {
                "vless" -> {
                    settings.put("address", server)
                    settings.put("port", port)
                    settings.put("id", sing.optString("uuid"))
                    settings.put("encryption", "none")
                    sing.optString("flow").takeIf { it.isNotBlank() }?.let { settings.put("flow", it) }
                }
                "vmess" -> {
                    val user = JSONObject()
                        .put("id", sing.optString("uuid"))
                        .put("alterId", sing.optInt("alter_id", 0))
                        .put("security", sing.optString("security").ifBlank { "auto" })
                    val entry = JSONObject()
                        .put("address", server)
                        .put("port", port)
                        .put("users", JSONArray().put(user))
                    settings.put("vnext", JSONArray().put(entry))
                }
                "trojan" -> {
                    val proxy = JSONObject().put("address", server).put("port", port)
                        .put("password", sing.optString("password"))
                    settings.put("servers", JSONArray().put(proxy))
                }
                "shadowsocks" -> {
                    val proxy = JSONObject().put("address", server).put("port", port)
                        .put("method", sing.optString("method"))
                        .put("password", sing.optString("password"))
                    settings.put("servers", JSONArray().put(proxy))
                }
            }
        }
        out.put("settings", settings)
        val transport = sing.optJSONObject("transport")
        val stream = singToXrayTransport(transport)
        if (transport != null && stream == null) return null
        if (stream != null) {
            out.put("streamSettings", stream)
        }
        val tls = sing.optJSONObject("tls")
        if (tls != null && tls.optBoolean("enabled", true)) {
            val target = stream ?: JSONObject().put("network", "tcp").also { out.put("streamSettings", it) }
            applySingTls(target, tls)
        }
        return out
    }
}
