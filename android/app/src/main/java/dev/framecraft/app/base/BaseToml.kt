package dev.framecraft.app.base

object BaseToml {
    fun parse(text: String): Map<String, Any> {
        val root = LinkedHashMap<String, Any>()
        var table: MutableMap<String, Any> = root
        var pending = ""
        var pendingKey = ""
        val lines = text.lines()
        var i = 0
        while (i < lines.size) {
            var line = stripComment(lines[i]).trim()
            i++
            if (pending.isNotEmpty()) {
                val full = (pending + " " + line).trim()
                if (arrayClosed(full)) {
                    table[pendingKey] = parseValue(full)
                    pending = ""
                    pendingKey = ""
                    continue
                }
                pending = full
                continue
            }
            if (line.isEmpty()) continue
            if (line.startsWith("[[") && line.endsWith("]]")) {
                val name = line.substring(2, line.length - 2).trim()
                val existing = root[name]
                if (existing != null && existing !is MutableList<*>) {
                    table = root
                    continue
                }
                val list: MutableList<MutableMap<String, Any>>
                if (existing == null) {
                    list = ArrayList()
                    root[name] = list
                } else {
                    @Suppress("UNCHECKED_CAST")
                    list = existing as MutableList<MutableMap<String, Any>>
                }
                val entry = LinkedHashMap<String, Any>()
                list += entry
                table = entry
                continue
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                val name = line.substring(1, line.length - 1).trim()
                val existing = root[name]
                if (existing != null && existing !is MutableMap<*, *>) {
                    table = root
                    continue
                }
                val sub: MutableMap<String, Any>
                if (existing == null) {
                    sub = LinkedHashMap()
                    root[name] = sub
                } else {
                    @Suppress("UNCHECKED_CAST")
                    sub = existing as MutableMap<String, Any>
                }
                table = sub
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim()
            var raw = line.substring(eq + 1).trim()
            if (raw.startsWith("[") && !arrayClosed(raw)) {
                pending = raw
                pendingKey = key
                continue
            }
            table[key] = parseValue(raw)
        }
        return root
    }

    private fun arrayClosed(raw: String): Boolean {
        var depth = 0
        var quote = ' '
        var escape = false
        for (ch in raw) {
            when {
                escape -> escape = false
                ch == '\\' && quote == '"' -> escape = true
                quote != ' ' -> if (ch == quote) quote = ' '
                ch == '"' || ch == '\'' -> quote = ch
                ch == '[' -> depth++
                ch == ']' -> depth--
            }
        }
        return depth <= 0 && quote == ' '
    }

    private fun stripComment(line: String): String {
        var quote = ' '
        var escape = false
        for (i in line.indices) {
            val ch = line[i]
            when {
                escape -> escape = false
                ch == '\\' && quote == '"' -> escape = true
                quote != ' ' -> if (ch == quote) quote = ' '
                ch == '"' || ch == '\'' -> quote = ch
                ch == '#' -> return line.substring(0, i)
            }
        }
        return line
    }

    private fun parseValue(raw: String): Any {
        val v = raw.trim()
        if (v.startsWith("[") && v.endsWith("]")) {
            val inner = v.substring(1, v.length - 1)
            return splitArray(inner).map { parseScalar(it.trim()) }
        }
        return parseScalar(v)
    }

    private fun splitArray(inner: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quote = ' '
        var escape = false
        for (ch in inner) {
            when {
                escape -> {
                    cur.append(ch)
                    escape = false
                }
                ch == '\\' && quote == '"' -> {
                    cur.append(ch)
                    escape = true
                }
                quote != ' ' -> {
                    cur.append(ch)
                    if (ch == quote) quote = ' '
                }
                ch == '"' || ch == '\'' -> {
                    cur.append(ch)
                    quote = ch
                }
                ch == ',' -> {
                    if (cur.isNotBlank()) out += cur.toString()
                    cur.clear()
                }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotBlank()) out += cur.toString()
        return out
    }

    private fun parseScalar(v: String): Any {
        if (v.length >= 2 && (v[0] == '"' && v.last() == '"' || v[0] == '\'' && v.last() == '\'')) {
            val body = v.substring(1, v.length - 1)
            return if (v[0] == '"') unescape(body) else body
        }
        if (v == "true") return true
        if (v == "false") return false
        v.toLongOrNull()?.let { return it }
        v.toDoubleOrNull()?.let { return it }
        return v
    }

    private fun unescape(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                i++
                when (val n = s[i]) {
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    else -> sb.append('\\').append(n)
                }
            } else {
                sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }
}
