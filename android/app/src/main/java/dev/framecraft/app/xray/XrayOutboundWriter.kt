package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject

internal fun truthy(value: String): Boolean =
    value.trim().lowercase() in setOf("1", "true", "yes", "on")

internal fun isIp(host: String): Boolean =
    host.contains(':') || host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))

internal fun alpn(raw: String): JSONArray? {
    val items = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    return if (items.isEmpty()) null else JSONArray(items)
}

internal fun baseTls(parts: XrayLinkParts, serverName: String = ""): JSONObject {
    val q = parts.query
    val tls = JSONObject()
    tls.put("enabled", true)
    val sni = q["sni"].orEmpty().trim().ifBlank { q["peer"].orEmpty().trim() }.ifBlank { serverName }.ifBlank {
        if (!isIp(parts.host)) parts.host else ""
    }
    if (sni.isNotEmpty()) tls.put("server_name", sni)
    if (truthy(q["allowInsecure"].orEmpty()) || truthy(q["insecure"].orEmpty())) tls.put("insecure", true)
    alpn(q["alpn"].orEmpty())?.let { tls.put("alpn", it) }
    val fp = XrayLinkValidation.singBoxFingerprint(q["fp"].orEmpty())
    if (fp.isNotEmpty()) tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
    val ech = XrayLinkValidation.echConfigList(q["ech"].orEmpty())
    if (ech.isNotEmpty()) tls.put("ech", JSONObject().put("enabled", true).put("config", ech))
    return tls
}

internal fun transport(parts: XrayLinkParts): JSONObject? {
    val q = parts.query
    val type = q["type"].orEmpty().trim().lowercase()
    val host = q["host"].orEmpty().trim()
    val path = q["path"].orEmpty().ifBlank { parts.path }.ifBlank { "/" }
    val out = JSONObject()
    when (type) {
        "", "tcp", "raw" -> return null
        "ws", "websocket" -> {
            out.put("type", "ws")
            out.put("path", path)
            if (host.isNotEmpty()) out.put("headers", JSONObject().put("Host", host))
        }
        "httpupgrade" -> {
            out.put("type", "httpupgrade")
            out.put("path", path)
            if (host.isNotEmpty()) out.put("host", host)
        }
        "grpc" -> {
            out.put("type", "grpc")
            out.put("service_name", q["serviceName"].orEmpty().ifBlank { path })
        }
        "http", "h2" -> {
            out.put("type", "http")
            out.put("path", path)
            if (host.isNotEmpty()) out.put("host", JSONArray(host.split(',').map { it.trim() }.filter { it.isNotEmpty() }))
        }
        "quic" -> out.put("type", "quic")
        else -> return null
    }
    return out
}

internal fun outbound(type: String, server: String, port: Int): JSONObject =
    JSONObject().put("type", type).put("server", server).put("server_port", port)

internal fun wrap(type: String, server: String, port: Int, tls: JSONObject? = null, transport: JSONObject? = null): XrayParsedNode? {
    if (server.isBlank() || port !in 1..65535) return null
    val obj = outbound(type, server, port)
    if (tls != null) obj.put("tls", tls)
    if (transport != null) obj.put("transport", transport)
    return XrayParsedNode(type, XrayCatalog.ENGINE_SINGBOX, obj.toString())
}
