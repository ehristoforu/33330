package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Base64

internal data class XrayLinkParts(
    val scheme: String,
    val userInfo: String,
    val host: String,
    val port: Int,
    val path: String,
    val query: Map<String, String>,
    val fragment: String,
) {
    fun q(key: String, default: String = ""): String = query[key] ?: default
    fun has(key: String): Boolean = query.containsKey(key)
}

object XrayLinks {
    private val singBoxTypes = setOf(
        "vless", "vmess", "trojan", "shadowsocks", "socks", "http", "hysteria", "hysteria2",
        "tuic", "anytls", "shadowtls", "wireguard", "ssh", "direct",
    )
    private val xrayProtocols = setOf(
        "vless", "vmess", "trojan", "shadowsocks", "socks", "http", "wireguard", "blackhole", "freedom", "dns",
    )

    fun decodeBase64(text: String): String? {
        val clean = text.filterNot { it.isWhitespace() }
        if (clean.isEmpty()) return null
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        val bytes = runCatching { Base64.getDecoder().decode(padded) }.getOrNull()
            ?: runCatching { Base64.getUrlDecoder().decode(padded) }.getOrNull()
            ?: return null
        if (bytes.isEmpty()) return null
        val decoded = String(bytes, Charsets.UTF_8)
        if (decoded.contains('\uFFFD')) return null
        return decoded
    }

    fun percentDecode(text: String): String {
        if (!text.contains('%')) return text
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '%' && i + 2 < text.length) {
                val hi = text[i + 1].digitToIntOrNull(16)
                val lo = text[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            out.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (item in raw.split('&')) {
            if (item.isEmpty()) continue
            val idx = item.indexOf('=')
            val key = percentDecode(if (idx >= 0) item.substring(0, idx) else item)
            val value = percentDecode(if (idx >= 0) item.substring(idx + 1) else "")
            if (key.isNotEmpty() && !result.containsKey(key)) result[key] = value
        }
        return result
    }

    internal fun parse(link: String): XrayLinkParts? {
        val trimmed = link.trim()
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd <= 0) return null
        val scheme = trimmed.substring(0, schemeEnd).lowercase()
        var rest = trimmed.substring(schemeEnd + 3)
        var fragment = ""
        val hash = rest.indexOf('#')
        if (hash >= 0) {
            fragment = percentDecode(rest.substring(hash + 1))
            rest = rest.substring(0, hash)
        }
        var rawQuery = ""
        val question = rest.indexOf('?')
        if (question >= 0) {
            rawQuery = rest.substring(question + 1)
            rest = rest.substring(0, question)
        }
        var path = ""
        val slash = rest.indexOf('/')
        var authority = rest
        if (slash >= 0) {
            path = rest.substring(slash)
            authority = rest.substring(0, slash)
        }
        val at = authority.lastIndexOf('@')
        val userInfo = if (at >= 0) percentDecode(authority.substring(0, at)) else ""
        val hostPort = if (at >= 0) authority.substring(at + 1) else authority
        val host: String
        val port: Int
        if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            if (close < 0) return null
            host = hostPort.substring(1, close)
            val tail = hostPort.substring(close + 1)
            port = if (tail.startsWith(":")) tail.substring(1).toIntOrNull() ?: -1 else -1
        } else {
            val colon = hostPort.lastIndexOf(':')
            if (colon > 0 && hostPort.indexOf(':') == colon) {
                host = percentDecode(hostPort.substring(0, colon)).trim('[', ']')
                port = hostPort.substring(colon + 1).toIntOrNull() ?: -1
            } else {
                host = percentDecode(hostPort).trim('[', ']')
                port = -1
            }
        }
        if (host.isBlank()) return null
        return XrayLinkParts(
            scheme = scheme,
            userInfo = userInfo,
            host = host,
            port = port,
            path = path,
            query = parseQuery(rawQuery),
            fragment = fragment,
        )
    }

    private fun looksLikeBase64(text: String): Boolean {
        val clean = text.filterNot { it.isWhitespace() }
        if (clean.length < 16) return false
        return clean.all { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' || it == '-' || it == '_' }
    }

    private fun addNode(target: MutableList<XrayParsedNode>, seen: MutableSet<String>, node: XrayParsedNode?) {
        if (node == null) return
        val fp = XrayCache.fingerprint(node.engine, node.configJson)
        if (seen.add(fp)) target += node
    }

    private fun parseJsonDocument(text: String): List<XrayParsedNode> {
        val trimmed = text.trim().removePrefix("\uFEFF")
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return emptyList()
        val root: Any = runCatching {
            if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed)
        }.getOrNull() ?: return emptyList()
        val objects = ArrayList<JSONObject>()
        fun collectFrom(value: Any?) {
            when (value) {
                is JSONArray -> for (i in 0 until value.length()) collectFrom(value.opt(i))
                is JSONObject -> {
                    if (value.has("protocol") || value.has("server")) objects += value
                }
            }
        }
        val linkTexts = ArrayList<String>()
        fun collectLinks(value: Any?) {
            when (value) {
                is String -> if (value.contains("://") && !value.contains('\n')) linkTexts += value.trim()
                is JSONArray -> for (i in 0 until value.length()) collectLinks(value.opt(i))
                is JSONObject -> {
                    val array = value.optJSONArray("links") ?: value.optJSONArray("profiles") ?: value.optJSONArray("urls")
                    if (array != null) collectLinks(array)
                }
            }
        }
        if (root is JSONObject) {
            val outbounds = root.optJSONArray("outbounds")
            if (outbounds != null) {
                for (i in 0 until outbounds.length()) collectFrom(outbounds.opt(i))
            } else {
                collectFrom(root)
            }
            collectLinks(root)
        } else if (root is JSONArray) {
            for (i in 0 until root.length()) collectFrom(root.opt(i))
            collectLinks(root)
        }
        val result = ArrayList<XrayParsedNode>()
        val seen = HashSet<String>()
        for (obj in objects) {
            val protocol = obj.optString("protocol").lowercase()
            val type = obj.optString("type").lowercase()
            if (protocol.isNotEmpty() && (type.isEmpty() || type != protocol)) {
                if (protocol !in xrayProtocols || protocol == "freedom" || protocol == "blackhole" || protocol == "dns") continue
                if (!obj.has("settings")) continue
                val copy = JSONObject(obj.toString())
                val label = obj.optString("tag").trim()
                copy.remove("tag")
                copy.remove("proxySettings")
                val node = XrayParsedNode(protocol, XrayCatalog.ENGINE_XRAY, copy.toString(), label)
                addNode(result, seen, node)
            } else if (type in singBoxTypes && obj.has("server")) {
                val copy = JSONObject(obj.toString())
                val label = obj.optString("tag").trim()
                copy.remove("tag")
                val node = XrayParsedNode(type, XrayCatalog.ENGINE_SINGBOX, copy.toString(), label)
                addNode(result, seen, node)
            }
        }
        for (text in linkTexts) {
            addNode(result, seen, parseLink(text))
        }
        return result
    }

    private fun parseLink(text: String): XrayParsedNode? {
        val scheme = text.substringBefore("://").lowercase()
        return when (scheme) {
            "vless" -> XrayVlessParser.parse(text)
            "vmess" -> XrayStandardParsers.parseVmess(text)
            "trojan" -> XrayStandardParsers.parseTrojan(text)
            "ss" -> XrayStandardParsers.parseShadowsocks(text)
            "socks", "socks5", "socks4", "socks4a" -> XrayStandardParsers.parseSocks(text)
            "hysteria", "hysteria2", "hy2" -> XrayStandardParsers.parseHysteria(text)
            "tuic" -> XrayStandardParsers.parseTuic(text)
            "anytls" -> XrayStandardParsers.parseAnytls(text)
            "shadowtls" -> XrayStandardParsers.parseShadowTls(text)
            "wireguard", "wg" -> XrayWireguardParser.parse(text)
            else -> null
        }
    }

    fun parseSubscription(body: String): List<XrayParsedNode> {
        val trimmed = body.trim().removePrefix("\uFEFF")
        if (trimmed.isEmpty()) return emptyList()
        if (RayClashYaml.looksLike(trimmed)) {
            val clash = runCatching { RayClashYaml.parse(trimmed) }.getOrNull().orEmpty()
            if (clash.isNotEmpty()) return clash
        }
        val json = parseJsonDocument(trimmed)
        if (json.isNotEmpty()) return json
        val result = ArrayList<XrayParsedNode>()
        val seen = HashSet<String>()

        fun consume(raw: String, depth: Int) {
            for (line in raw.lineSequence()) {
                val text = line.trim().removePrefix("\uFEFF")
                if (text.isEmpty() || text.startsWith("#") || text.startsWith(";") || text.startsWith("//")) continue
                if (!text.contains("://")) {
                    if (depth < 2 && looksLikeBase64(text)) decodeBase64(text)?.let { consume(it, depth + 1) }
                    continue
                }
                addNode(result, seen, parseLink(text))
            }
        }

        if (!trimmed.contains("://")) {
            val decoded = decodeBase64(trimmed)
            if (decoded != null) consume(decoded, 0) else consume(trimmed, 0)
        } else {
            consume(trimmed, 0)
        }
        return result
    }
}
