package dev.framecraft.app.tunnel

import org.json.JSONObject

object ProbePolicy {
    val connectivityUrls = listOf(
        "https://www.google.com/generate_204",
        "https://cp.cloudflare.com/generate_204",
        "https://connectivitycheck.gstatic.com/generate_204",
    )

    const val traceUrl = "https://www.cloudflare.com/cdn-cgi/trace"

    val exitInfoUrls = listOf(
        "https://api.country.is/",
        "https://ipwho.is/",
        "https://api.ipify.org?format=json",
        traceUrl,
    )

    fun countryUrl(ip: String): String = "https://api.country.is/$ip"

    fun isPreferred(code: Int): Boolean = code in 200..399

    fun isReachableResponse(code: Int): Boolean = code in 100..599

    fun isIp(raw: String): Boolean {
        val value = raw.trim()
        if (value.isEmpty() || value.any { it.isWhitespace() }) return false
        if (value.contains(':')) return value.all { it.isLetterOrDigit() || it == ':' || it == '.' }
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { part -> part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) && part.toIntOrNull() in 0..255 }
    }

    fun parseTrace(body: String): Pair<String, String> {
        val values = body.split('|', '&', '\n', '\r')
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
            .toMap()
        return values["ip"].orEmpty() to values["loc"].orEmpty().uppercase()
    }

    fun parseBody(body: String): Pair<String, String> {
        val text = body.trim()
        if (!text.startsWith("{")) return parseTrace(text)
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return "" to ""
        if (obj.has("success") && !obj.optBoolean("success", true)) return "" to ""
        val ip = listOf("ip", "query", "origin")
            .mapNotNull { key -> obj.optString(key).trim().takeIf { isIp(it) } }
            .firstOrNull()
            .orEmpty()
        val country = listOf("country", "country_code", "countryCode", "loc")
            .mapNotNull { key ->
                obj.optString(key).trim().uppercase().takeIf { code ->
                    code.length == 2 && code.all { it in 'A'..'Z' }
                }
            }
            .firstOrNull()
            .orEmpty()
        return ip to country
    }
}
