package dev.unitt.app.tor

/**
 * Мосты Tor: разбор строк и получение webtunnel с bridges.torproject.org.
 * Строка моста — обычная строка torrc, поэтому всё, что пользователь вставил
 * руками, идёт в torrc без переделки.
 */
object TorBridges {
    const val PAGE = "https://bridges.torproject.org/bridges/ru?transport=webtunnel"

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Mobile Safari/537.36"

    const val AMP_BROKER = "https://snowflake-broker.torproject.net/"
    const val AMP_CACHE = "https://cdn.ampproject.org/"

    /** Пустой выбор = свои мосты, если они заданы; иначе Snowflake. */
    fun effectiveTransport(stored: String, bridges: String): String =
        if (stored.isNotBlank()) stored else if (bridges.isBlank()) "snowflake" else "custom"

    /** Переписывает snowflake-мост под AMP-кэш: адрес и fronts — как в Orbot. */
    fun ampBridge(line: String, index: Int): String {
        val parts = line.trim().split(Regex("\\s+")).toMutableList()
        if (parts.size < 2) return line
        parts[1] = "192.0.2.${5 + index}:80"
        for (i in 2 until parts.size) {
            when {
                parts[i].startsWith("url=") -> parts[i] = "url=$AMP_BROKER"
                parts[i].startsWith("fronts=") -> parts[i] = "fronts=www.google.com"
                parts[i].startsWith("front=") -> parts[i] = "front=www.google.com"
            }
        }
        return parts.joinToString(" ")
    }

    /** Первая строка webtunnel из вставленного пользователем текста. */
    fun firstWebtunnel(text: String): String =
        text.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("webtunnel ") }
            ?: ""

    /** Строки мостов из HTML-страницы BridgeDB (div id="bridgelines"). */
    fun parsePage(html: String): List<String> {
        val at = html.indexOf("id=\"bridgelines\"")
        if (at < 0) return emptyList()
        val open = html.indexOf('>', at)
        if (open < 0) return emptyList()
        val close = html.indexOf("</div>", open)
        if (close < 0) return emptyList()
        return stripTags(html.substring(open + 1, close))
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
    }

    /**
     * Забирает мосты webtunnel со страницы Tor. BridgeDB иногда требует
     * капчу — тогда строк нет, и приложение предлагает ручной режим.
     */
    fun fetchWebtunnel(): Result<String> = runCatching {
        val conn = java.net.URL(PAGE).openConnection() as java.net.HttpURLConnection
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept-Language", "ru,en;q=0.8")
        conn.connectTimeout = 20_000
        conn.readTimeout = 20_000
        val html = try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } finally {
            conn.disconnect()
        }
        val lines = parsePage(html)
        lines.firstOrNull { it.startsWith("webtunnel ") }
            ?: throw IllegalStateException(
                if (lines.isEmpty()) "страница не отдала мосты (возможно, капча) — вставьте вручную"
                else "на странице нет webtunnel",
            )
    }

    private fun stripTags(s: String): String =
        s.replace(Regex("<[^>]*>"), "\n")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
}
