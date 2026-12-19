package dev.framecraft.app.tunnel

object ProbePolicy {
    val connectivityUrls = listOf(
        "https://www.google.com/generate_204",
        "https://cp.cloudflare.com/generate_204",
        "https://connectivitycheck.gstatic.com/generate_204",
    )

    const val traceUrl = "https://www.cloudflare.com/cdn-cgi/trace"

    fun isPreferred(code: Int): Boolean = code in 200..399

    fun isReachableResponse(code: Int): Boolean = code in 100..599

    fun parseTrace(body: String): Pair<String, String> {
        val values = body.split('|', '&', '\n', '\r')
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
            .toMap()
        return values["ip"].orEmpty() to values["loc"].orEmpty().uppercase()
    }
}
