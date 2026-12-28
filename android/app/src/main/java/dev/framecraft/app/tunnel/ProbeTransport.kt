package dev.framecraft.app.tunnel

internal sealed class ProbeRoute {
    abstract val label: String

    object Direct : ProbeRoute() {
        override val label: String = "direct"
    }

    data class Socks(
        val port: Int,
        val user: String = "",
        val pass: String = "",
    ) : ProbeRoute() {
        override val label: String get() = "socks:$port"
    }
}

internal object ProbeTransport {
    fun request(currentRoute: ProbeRoute, url: String, maxBody: Int, totalTimeoutMs: Long): HttpResult =
        if (currentRoute is ProbeRoute.Socks) {
            Socks5Wire.request(
                currentRoute.port,
                currentRoute.user,
                currentRoute.pass,
                url,
                maxBody = maxBody,
                connectTimeoutMs = 8_000,
                readTimeoutMs = 12_000,
                totalTimeoutMs = totalTimeoutMs,
            )
        } else {
            DirectWire.request(
                url,
                maxBody = maxBody,
                connectTimeoutMs = 8_000,
                readTimeoutMs = 12_000,
            )
        }

    fun resolveExitInfo(currentRoute: ProbeRoute): Pair<String, String> {
        for (url in ProbePolicy.exitInfoUrls) {
            val response = runCatching { request(currentRoute, url, 4096, 8_000L) }.getOrNull() ?: continue
            if (response.code !in 200..299) continue
            val parsed = ProbePolicy.parseBody(String(response.body, Charsets.UTF_8))
            if (!ProbePolicy.isIp(parsed.first)) continue
            val country = if (parsed.second.isNotBlank()) {
                parsed.second
            } else {
                fetchCountry(currentRoute, parsed.first)
            }
            return parsed.first to country.uppercase()
        }
        return "" to ""
    }

    private fun fetchCountry(currentRoute: ProbeRoute, ip: String): String {
        val response = runCatching {
            request(currentRoute, ProbePolicy.countryUrl(ip), 1024, 5_000L)
        }.getOrNull() ?: return ""
        if (response.code !in 200..299) return ""
        return ProbePolicy.parseBody(String(response.body, Charsets.UTF_8)).second
    }
}
