package dev.framecraft.app.tunnel

import kotlinx.coroutines.flow.MutableStateFlow

internal object ProbeStateUpdates {
    fun onCoreLine(line: String, state: MutableStateFlow<ProbeState>): Boolean {
        if (!line.startsWith("PROBE|")) return false
        when {
            line.startsWith("PROBE|result|") -> {
                val f = fields(line.removePrefix("PROBE|result|"))
                val now = System.currentTimeMillis()
                val ip = f["ip"].orEmpty()
                state.value = state.value.copy(
                    running = false,
                    internet = f["inet"] == "ok",
                    pingMs = f["ping"]?.toLongOrNull(),
                    exitIp = ip,
                    exitCountry = f["country"].orEmpty().uppercase(),
                    updatedAtMs = now,
                    ipUpdatedAtMs = if (ip.isNotBlank()) now else state.value.ipUpdatedAtMs,
                    error = "",
                )
            }
            line.startsWith("PROBE|speed|") -> {
                val f = fields(line.removePrefix("PROBE|speed|"))
                state.value = state.value.copy(
                    running = false,
                    downMbps = f["down"]?.toDoubleOrNull(),
                    upMbps = f["up"]?.toDoubleOrNull(),
                    updatedAtMs = System.currentTimeMillis(),
                )
            }
            line.startsWith("PROBE|error|") -> {
                state.value = state.value.copy(
                    running = false,
                    error = line.removePrefix("PROBE|error|").trim(),
                    updatedAtMs = System.currentTimeMillis(),
                )
            }
        }
        return true
    }

    fun onEngineStats(
        state: MutableStateFlow<ProbeState>,
        healthy: Boolean,
        pingMs: Long? = null,
        downMbps: Double? = null,
        upMbps: Double? = null,
        detail: String = "",
    ) {
        val cur = state.value
        if (cur.running) return
        if (pingMs != null) Telemetry.onProbeResult(pingMs, healthy)
        state.value = cur.copy(
            internet = healthy,
            pingMs = pingMs ?: cur.pingMs,
            downMbps = downMbps ?: cur.downMbps,
            upMbps = upMbps ?: cur.upMbps,
            error = if (healthy) "" else detail,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun onEngineOffline(state: MutableStateFlow<ProbeState>, detail: String = "") {
        val cur = state.value
        if (cur.running) return
        state.value = cur.copy(error = detail, updatedAtMs = System.currentTimeMillis())
    }

    fun markRunning(state: MutableStateFlow<ProbeState>) {
        state.value = state.value.copy(running = true)
    }


    fun fields(s: String): Map<String, String> =
        s.split('|', '&')
            .mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to it.substring(i + 1)
            }
            .toMap()
}
