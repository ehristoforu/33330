package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject

object RayClashYaml {
    fun looksLike(body: String): Boolean {
        val trimmed = body.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (!(trimmed.startsWith("proxies:") || trimmed.contains("\nproxies:"))) return false
        return trimmed.contains("type:") && trimmed.contains("server:")
    }

    fun providerUrls(body: String): List<String> {
        if (!body.contains("proxy-providers")) return emptyList()
        val lines = body.lines().map { it.replace("\t", "  ").trimEnd() }
        val start = lines.indexOfFirst { it.trim().startsWith("proxy-providers:") }
        if (start < 0) return emptyList()
        val urls = ArrayList<String>()
        for (i in (start + 1) until lines.size) {
            val line = lines[i]
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val indent = line.length - line.trimStart().length
            val content = line.trimStart()
            if (indent == 0 && !content.startsWith("-")) break
            if (!content.startsWith("url:")) continue
            val raw = unquote(content.substringAfter("url:").trim())
            if (raw.startsWith("http://") || raw.startsWith("https://")) urls += raw
            if (urls.size >= 6) break
        }
        return urls.distinct()
    }

    fun parse(body: String): List<XrayParsedNode> {
        val items = proxyBlocks(body)
        val out = ArrayList<XrayParsedNode>()
        for (block in items) {
            val first = block.firstOrNull() ?: continue
            val map: Map<String, Any?> = if (first.second.trimStart().startsWith("{")) {
                (scalar(first.second) as? Map<String, Any?>) ?: emptyMap()
            } else {
                parseMap(block, 0, first.first).first
            }
            RayClashNodes.toNode(map)?.let { node ->
                if (out.none { XrayCache.fingerprint(it.engine, it.configJson) == XrayCache.fingerprint(node.engine, node.configJson) }) {
                    out += node
                }
            }
        }
        return out
    }

    private fun proxyBlocks(body: String): List<List<Pair<Int, String>>> {
        val raw = body.lines().map { it.replace("\t", "  ").trimEnd() }
        val start = raw.indexOfFirst { it.trim().startsWith("proxies:") }
        if (start < 0) return emptyList()
        val section = ArrayList<Pair<Int, String>>()
        for (i in (start + 1) until raw.size) {
            val line = raw[i]
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val indent = line.length - line.trimStart().length
            val content = line.trimStart()
            if (indent == 0 && !content.startsWith("-") && content.contains(':')) break
            section += indent to content
        }
        if (section.isEmpty()) return emptyList()
        val listIndent = section.minOf { it.first }
        val items = ArrayList<MutableList<Pair<Int, String>>>()
        for ((indent, content) in section) {
            if (indent == listIndent && content.startsWith("-")) {
                val rest = content.removePrefix("-").trimStart()
                val item = ArrayList<Pair<Int, String>>()
                if (rest.isNotEmpty()) item += (indent + 2) to rest
                items += item
            } else {
                val current = items.lastOrNull() ?: continue
                current += indent to content
            }
        }
        return items.filter { it.isNotEmpty() }
    }

    private enum class Mode { MAP, LIST }

    private fun parseBlock(lines: List<Pair<Int, String>>, start: Int, indent: Int, mode: Mode): Pair<Any?, Int> {
        return if (mode == Mode.LIST) parseList(lines, start, indent) else parseMap(lines, start, indent)
    }

    private fun parseList(lines: List<Pair<Int, String>>, start: Int, indent: Int): Pair<List<Any?>, Int> {
        val out = ArrayList<Any?>()
        var i = start
        while (i < lines.size) {
            val (ind, content) = lines[i]
            if (ind < indent) break
            if (ind > indent) { i++; continue }
            if (!content.startsWith("-")) break
            val rest = content.removePrefix("-").trim()
            if (rest.isEmpty()) {
                val next = i + 1
                if (next < lines.size && lines[next].first > ind) {
                    val child = parseBlock(lines, next, lines[next].first, if (lines[next].second.startsWith("-")) Mode.LIST else Mode.MAP)
                    out += child.first
                    i = child.second
                } else {
                    out += null
                    i++
                }
            } else {
                out += scalar(rest)
                i++
            }
        }
        return out to i
    }

    private fun parseMap(lines: List<Pair<Int, String>>, start: Int, indent: Int): Pair<Map<String, Any?>, Int> {
        val out = LinkedHashMap<String, Any?>()
        var i = start
        while (i < lines.size) {
            val (ind, content) = lines[i]
            if (ind < indent) break
            if (ind > indent) { i++; continue }
            if (content.startsWith("- ")) break
            val colon = colonIndex(content)
            if (colon <= 0) { i++; continue }
            val key = unquote(content.substring(0, colon).trim())
            val rest = content.substring(colon + 1).trim()
            if (rest.isEmpty()) {
                val next = i + 1
                if (next < lines.size && lines[next].first > ind) {
                    val childIndent = lines[next].first
                    val mode = if (lines[next].second.startsWith("- ")) Mode.LIST else Mode.MAP
                    val child = parseBlock(lines, next, childIndent, mode)
                    out[key] = child.first
                    i = child.second
                } else {
                    out[key] = null
                    i++
                }
            } else {
                out[key] = scalar(rest)
                i++
            }
        }
        return out to i
    }

    private fun colonIndex(line: String): Int {
        var quote = '\u0000'
        var depth = 0
        for (i in line.indices) {
            val c = line[i]
            if (quote != '\u0000') {
                if (c == quote) quote = '\u0000'
                continue
            }
            when (c) {
                '"', '\'' -> quote = c
                '{', '[' -> depth++
                '}', ']' -> depth--
                ':' -> if (depth == 0) return i
            }
        }
        return -1
    }

    private fun scalar(raw: String): Any? {
        val value = raw.trim()
        if (value.isEmpty() || value == "null" || value == "~") return null
        if (value.startsWith("{") && value.endsWith("}")) return flowMap(value.substring(1, value.length - 1))
        if (value.startsWith("[") && value.endsWith("]")) return flowList(value.substring(1, value.length - 1))
        return unquote(value)
    }

    private fun splitFlow(text: String): List<String> {
        val parts = ArrayList<String>()
        var quote = '\u0000'
        var depth = 0
        var start = 0
        for (i in text.indices) {
            val c = text[i]
            if (quote != '\u0000') {
                if (c == quote) quote = '\u0000'
                continue
            }
            when (c) {
                '"', '\'' -> quote = c
                '{', '[' -> depth++
                '}', ']' -> depth--
                ',' -> if (depth == 0) {
                    parts += text.substring(start, i).trim()
                    start = i + 1
                }
            }
        }
        val tail = text.substring(start).trim()
        if (tail.isNotEmpty()) parts += tail
        return parts.filter { it.isNotEmpty() }
    }

    private fun flowMap(body: String): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for (part in splitFlow(body)) {
            val colon = colonIndex(part)
            if (colon <= 0) continue
            val key = unquote(part.substring(0, colon).trim())
            out[key] = scalar(part.substring(colon + 1).trim())
        }
        return out
    }

    private fun flowList(body: String): List<Any?> = splitFlow(body).map { scalar(it) }

    private fun unquote(raw: String): String {
        val v = raw.trim()
        if (v.length >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
            return v.substring(1, v.length - 1)
        }
        return v
    }
}
