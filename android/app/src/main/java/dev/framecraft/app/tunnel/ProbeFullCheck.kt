package dev.framecraft.app.tunnel
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.io.IOException

internal object ProbeFullCheck {
    fun run(currentRoute: ProbeRoute, isCurrent: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 45_000L
        val urls = ProbePolicy.connectivityUrls
        runCatching { ProbeTransport.request(currentRoute, urls.first(), 64, 15_000L) }
        var ping: Long? = null
        var fallbackPing: Long? = null
        var lastError: Throwable? = null
        for (url in urls) {
            if (ping != null) break
            var tries = 0
            while (tries < 2 && ping == null && System.currentTimeMillis() < deadline) {
                tries += 1
                val started = System.currentTimeMillis()
                val result = runCatching { ProbeTransport.request(currentRoute, url, 64, 15_000L) }
                val elapsed = System.currentTimeMillis() - started
                val response = result.getOrNull()
                if (response != null) {
                    if (ProbePolicy.isPreferred(response.code)) {
                        ping = minOf(ping ?: Long.MAX_VALUE, elapsed)
                    } else if (ProbePolicy.isReachableResponse(response.code)) {
                        fallbackPing = minOf(fallbackPing ?: Long.MAX_VALUE, elapsed)
                    }
                } else {
                    lastError = result.exceptionOrNull()
                    break
                }
            }
        }
        val pingMs = ping ?: fallbackPing
            ?: throw (lastError ?: IOException(UiText.get(R.string.ui_http_ne_otvechaet)))
        if (!isCurrent()) return
        CoreController.log(UiText.get(R.string.ui_probe_internet_ok_ping_ms, pingMs))

        val exit = ProbeTransport.resolveExitInfo(currentRoute)
        if (!isCurrent()) return
        val now = System.currentTimeMillis()
        ProbeRunner.markExitChecked(now)
        val cur = ProbeRunner.currentState()
        val previousIp = cur.exitIp
        val exitIp = exit.first.ifBlank { previousIp }
        val ipChanged = exit.first.isNotBlank() && exit.first != previousIp
        val exitCountry = when {
            exit.second.isNotBlank() -> exit.second
            ipChanged -> ""
            else -> cur.exitCountry
        }
        if (exit.first.isNotBlank()) {
            if (previousIp.isNotBlank() && ipChanged) {
                CoreController.log(UiText.get(R.string.ui_probe_ip_izmenilsya, previousIp, exit.first, exitCountry.ifBlank { "-" }))
            } else {
                CoreController.log("[probe] IP ${exit.first} · ${exitCountry.ifBlank { "-" }}")
            }
        } else {
            CoreController.log(UiText.get(R.string.ui_probe_ip_ne_opredelen))
        }
        Telemetry.onProbeResult(pingMs, true)
        ProbeRunner.updateState(
            cur.copy(
                running = true,
                internet = true,
                pingMs = pingMs,
                exitIp = exitIp,
                exitCountry = exitCountry,
                ipUpdatedAtMs = if (exit.first.isNotBlank()) now else cur.ipUpdatedAtMs,
                error = "",
                updatedAtMs = now,
            ),
        )
        if (System.currentTimeMillis() < deadline) {
            val speedStart = System.currentTimeMillis()
            val bytes = runCatching {
                ProbeTransport.request(
                    currentRoute,
                    "https://speed.cloudflare.com/__down?bytes=2000000",
                    4 shl 20,
                    15_000L,
                ).body.size.toLong()
            }.getOrDefault(0L)
            val sec = (System.currentTimeMillis() - speedStart).coerceAtLeast(1) / 1000.0
            val mbps = if (bytes > 0) bytes * 8 / sec / 1e6 else 0.0
            if (mbps > 0 && isCurrent()) {
                ProbeRunner.updateState(
                    ProbeRunner.currentState().copy(
                        downMbps = mbps,
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
                CoreController.log(UiText.get(R.string.ui_probe_skorost_mbit_s, "%.1f".format(mbps)))
            }
        }
    }
}
