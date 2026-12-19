package dev.framecraft.app.base

object BasePlaceholders {
    private val blobOptions = setOf("-l", "--fake-data", "--fake-data2")
    private val listOptions = setOf("-H", "--hosts")

    fun expand(
        command: String,
        sni: String,
        blobPath: (String) -> String?,
        listPath: (String) -> String?,
    ): String {
        val withSni = command.replace("{sni}", sni.ifBlank { "www.google.com" })
        val withBlobs = replaceOptionPlaceholders(withSni, "blob", blobOptions, blobPath)
        val withLists = replaceOptionPlaceholders(withBlobs, "listfile", listOptions, listPath)
        return stripUnresolved(withLists)
    }

    private data class PrecedingOption(val begin: Int, val token: String)

    private fun replaceOptionPlaceholders(
        text: String,
        kind: String,
        options: Set<String>,
        resolve: (String) -> String?,
    ): String {
        val marker = "{$kind:"
        val out = StringBuilder()
        var cursor = 0
        while (true) {
            val start = text.indexOf(marker, cursor)
            if (start < 0) {
                out.append(text, cursor, text.length)
                break
            }
            val close = text.indexOf('}', start + marker.length)
            if (close < 0) {
                out.append(text, cursor, text.length)
                break
            }
            val name = text.substring(start + marker.length, close).trim()
            val path = resolve(name)
            val option = precedingOption(text, cursor, start, options)
            if (option != null) {
                out.append(text, cursor, option.begin)
                if (path != null) {
                    out.append(option.token)
                    out.append(' ')
                    out.append(quotePath(path))
                }
            } else {
                out.append(text, cursor, start)
                if (path != null) out.append(quotePath(path))
            }
            cursor = close + 1
        }
        return out.toString()
    }

    private fun precedingOption(
        text: String,
        floor: Int,
        placeholderStart: Int,
        options: Set<String>,
    ): PrecedingOption? {
        var end = placeholderStart
        while (end > floor && text[end - 1].isWhitespace()) end--
        if (end == placeholderStart) return null
        var begin = end
        while (begin > floor && !text[begin - 1].isWhitespace()) begin--
        val token = text.substring(begin, end)
        return if (token in options) PrecedingOption(begin, token) else null
    }

    private fun stripUnresolved(text: String): String {
        val markers = listOf("{blob:", "{listfile:")
        val out = StringBuilder()
        var cursor = 0
        while (true) {
            var best = -1
            for (marker in markers) {
                val at = text.indexOf(marker, cursor)
                if (at >= 0 && (best < 0 || at < best)) best = at
            }
            if (best < 0) {
                out.append(text, cursor, text.length)
                break
            }
            out.append(text, cursor, best)
            val close = text.indexOf('}', best + 1)
            cursor = if (close < 0) text.length else close + 1
        }
        return out.toString()
    }

    private fun quotePath(path: String): String {
        if (path.none { it.isWhitespace() || it == '"' }) return path
        return "\"" + path.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}
