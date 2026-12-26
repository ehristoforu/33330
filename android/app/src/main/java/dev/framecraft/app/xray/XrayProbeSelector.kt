package dev.framecraft.app.xray

import dev.framecraft.app.tunnel.ProbePolicy
import dev.framecraft.app.tunnel.Socks5Wire

object XrayProbeSelector {
    val urls: List<String> = listOf(
        "https://captive.apple.com/hotspot-detect.html",
        "https://cp.cloudflare.com/generate_204",
        "https://www.gstatic.com/generate_204",
        "https://www.youtube.com/generate_204",
    )

    fun urlAt(index: Int): String = urls[index.coerceIn(0, urls.size - 1)]

    fun nextIndex(index: Int): Int = (index + 1) % urls.size

    fun checkThroughSocks(
        socksPort: Int,
        username: String,
        password: String,
        url: String,
        timeoutMs: Int = 6_000,
    ): Boolean = runCatching {
        val response = Socks5Wire.request(
            socksPort,
            username,
            password,
            url,
            maxBody = 4096,
            connectTimeoutMs = timeoutMs,
            readTimeoutMs = timeoutMs,
            totalTimeoutMs = timeoutMs.toLong() + 2_000L,
        )
        ProbePolicy.isPreferred(response.code)
    }.getOrDefault(false)

    fun firstWorkingIndex(
        socksPort: Int,
        username: String,
        password: String,
        preferredIndex: Int = 0,
        timeoutMs: Int = 6_000,
    ): Int? {
        val ordered = urls.indices.sortedBy { (it - preferredIndex + urls.size) % urls.size }
        return ordered.firstOrNull { checkThroughSocks(socksPort, username, password, urls[it], timeoutMs) }
    }

    fun healthyAt(
        socksPort: Int,
        username: String,
        password: String,
        index: Int,
        timeoutMs: Int = 6_000,
    ): Boolean = checkThroughSocks(socksPort, username, password, urlAt(index), timeoutMs)
}
