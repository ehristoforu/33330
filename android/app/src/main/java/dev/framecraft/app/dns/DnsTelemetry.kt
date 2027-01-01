package dev.framecraft.app.dns
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.roundToLong

data class DnsRuntimeState(
    val phase: String = "",
    val percent: Int = 0,
    val completed: Int = 0,
    val total: Int = 0,
    val valid: Int = 0,
    val rejected: Int = 0,
    val activeResolvers: List<String> = emptyList(),
    val standbyResolvers: List<String> = emptyList(),
    val validResolvers: List<String> = emptyList(),
    val downloadSpeedBps: Long = 0L,
    val uploadSpeedBps: Long = 0L,
    val downloadBytes: Long = 0L,
    val uploadBytes: Long = 0L,
    val lossPercent: Double = 0.0,
    val activeResolverCount: Int = 0,
    val transportSummary: String = "",
) {
    val hasProgress: Boolean get() = phase.isNotBlank() || percent > 0 || total > 0
    val hasTraffic: Boolean get() = downloadBytes > 0L || uploadBytes > 0L || downloadSpeedBps > 0L || uploadSpeedBps > 0L

    val phaseLabel: String get() = when (phase.lowercase()) {
        "preparing" -> UiText.get(R.string.ui_podgotovka)
        "autotune" -> UiText.get(R.string.ui_podbor_parametrov)
        "starting" -> UiText.get(R.string.ui_zapusk_74e701)
        "mtu" -> if (total > 0) UiText.get(R.string.ui_proverka_53ce24, completed, total) else UiText.get(R.string.ui_proverka_rezolverov)
        "selecting" -> UiText.get(R.string.ui_vybor_rezolvera)
        "authenticating" -> UiText.get(R.string.ui_proverka_soedineniya_40e49e)
        "verifying" -> UiText.get(R.string.ui_proverka_peredachi)
        "session" -> UiText.get(R.string.ui_zapusk_sessii)
        "runtime" -> UiText.get(R.string.ui_zapusk_dvizhka_62511f)
        "retry" -> UiText.get(R.string.ui_povtor)
        "connected" -> UiText.get(R.string.ui_podklyucheno)
        else -> UiText.get(R.string.ui_podgotovka)
    }

    fun speedText(): String = "↓ ${formatSpeed(downloadSpeedBps)} · ↑ ${formatSpeed(uploadSpeedBps)}"
    fun trafficText(): String = "${formatBytes(downloadBytes)} / ${formatBytes(uploadBytes)}"
}

object DnsTelemetry {
    private val _state = MutableStateFlow(DnsRuntimeState())
    val state: StateFlow<DnsRuntimeState> = _state

    private val ansi = Regex("\\u001B\\[[;?0-9]*[ -/]*[@-~]")
    private val fieldRegex = Regex("(\\w+)=([^\\s]+)")
    private val machineStats = Regex(
        "WD_STATS\\s+up_bps=(\\d+)\\s+up_total=(\\d+)\\s+down_bps=(\\d+)\\s+down_total=(\\d+)\\s+loss_pm=(\\d+)\\s+resolvers=(\\d+)(?:\\s+transport=\"([^\"]*)\")?",
    )
    private val resolverLine = Regex("WD_RESOLVERS\\s+active=([^\\s]+)\\s+standby=([^\\s]+)\\s+valid=([^\\s]+)")

    fun reset() {
        _state.value = DnsRuntimeState()
    }

    fun onLine(raw: String) {
        val line = raw.replace(ansi, "").trim()
        if (line.isEmpty()) return
        val progressIndex = line.indexOf("WD_PROGRESS")
        if (progressIndex >= 0) {
            val fields = fieldRegex.findAll(line.substring(progressIndex + "WD_PROGRESS".length))
                .associate { it.groupValues[1] to it.groupValues[2] }
            val phase = fields["phase"]?.lowercase().orEmpty()
            if (phase.isBlank()) return
            val completed = fields["completed"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val total = fields["total"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val percent = fields["percent"]?.toIntOrNull()?.coerceIn(0, 100) ?: inferPercent(phase, completed, total)
            _state.value = _state.value.copy(
                phase = phase,
                percent = percent,
                completed = completed,
                total = total,
                valid = fields["valid"]?.toIntOrNull()?.coerceAtLeast(0) ?: _state.value.valid,
                rejected = fields["rejected"]?.toIntOrNull()?.coerceAtLeast(0) ?: _state.value.rejected,
            )
            return
        }
        machineStats.find(line)?.let { match ->
            _state.value = _state.value.copy(
                uploadSpeedBps = match.groupValues[1].toLongOrNull()?.coerceAtLeast(0) ?: 0L,
                uploadBytes = match.groupValues[2].toLongOrNull()?.coerceAtLeast(0) ?: 0L,
                downloadSpeedBps = match.groupValues[3].toLongOrNull()?.coerceAtLeast(0) ?: 0L,
                downloadBytes = match.groupValues[4].toLongOrNull()?.coerceAtLeast(0) ?: 0L,
                lossPercent = (match.groupValues[5].toLongOrNull() ?: 0L) / 10.0,
                activeResolverCount = match.groupValues[6].toIntOrNull()?.coerceAtLeast(0) ?: 0,
                transportSummary = match.groupValues.getOrNull(7).orEmpty(),
            )
            return
        }
        resolverLine.find(line)?.let { match ->
            _state.value = _state.value.copy(
                activeResolvers = splitList(match.groupValues[1]),
                standbyResolvers = splitList(match.groupValues[2]),
                validResolvers = splitList(match.groupValues[3]),
            )
            return
        }
        if (line.contains("Total:") && (line.contains("/s") || line.contains("KB") || line.contains("MB"))) {
            parseTextStats(line)?.let { parsed -> _state.value = _state.value.applyTraffic(parsed) }
        }
    }

    private fun parseTextStats(line: String): TrafficUpdate? {
        val speeds = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*([KMGT]?B)/s").findAll(line).toList()
        if (speeds.size < 2) return null
        val totals = Regex("Total:\\s*([0-9]+(?:\\.[0-9]+)?)\\s*([KMGT]?B)").findAll(line).toList()
        val upSpeed = amount(speeds[0].groupValues[1], speeds[0].groupValues[2]) ?: return null
        val downSpeed = amount(speeds[1].groupValues[1], speeds[1].groupValues[2]) ?: return null
        val upTotal = totals.getOrNull(0)?.let { amount(it.groupValues[1], it.groupValues[2]) } ?: 0L
        val downTotal = totals.getOrNull(1)?.let { amount(it.groupValues[1], it.groupValues[2]) } ?: 0L
        val loss = Regex("loss\\s*([0-9]+(?:\\.[0-9]+)?)%", RegexOption.IGNORE_CASE).find(line)
            ?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val resolvers = Regex("resolvers\\s*(\\d+)", RegexOption.IGNORE_CASE).find(line)
            ?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return TrafficUpdate(upSpeed, upTotal, downSpeed, downTotal, loss.coerceIn(0.0, 100.0), resolvers)
    }

    private data class TrafficUpdate(
        val upSpeed: Long,
        val upTotal: Long,
        val downSpeed: Long,
        val downTotal: Long,
        val loss: Double,
        val resolvers: Int,
    )

    private fun DnsRuntimeState.applyTraffic(update: TrafficUpdate): DnsRuntimeState = copy(
        uploadSpeedBps = update.upSpeed,
        uploadBytes = update.upTotal,
        downloadSpeedBps = update.downSpeed,
        downloadBytes = update.downTotal,
        lossPercent = update.loss,
        activeResolverCount = update.resolvers,
    )

    private fun amount(value: String, unit: String): Long? {
        val n = value.toDoubleOrNull() ?: return null
        val mult = when (unit.uppercase(Locale.US)) {
            "B" -> 1.0
            "KB" -> 1024.0
            "MB" -> 1024.0 * 1024.0
            "GB" -> 1024.0 * 1024.0 * 1024.0
            "TB" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            else -> return null
        }
        return (n * mult).roundToLong().coerceAtLeast(0L)
    }

    private fun splitList(raw: String): List<String> {
        if (raw == "-") return emptyList()
        return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    private fun inferPercent(phase: String, completed: Int, total: Int): Int = when {
        phase == "mtu" && total > 0 -> (10 + completed.coerceIn(0, total) * 70 / total).coerceIn(0, 100)
        phase == "connected" -> 100
        phase == "verifying" || phase == "session" -> 90
        phase == "selecting" -> 85
        phase == "runtime" -> 98
        phase == "authenticating" || phase == "retry" -> 10
        phase == "starting" -> 5
        else -> 0
    }
}

fun formatSpeed(bytesPerSecond: Long): String {
    val units = listOf("B/s", UiText.get(R.string.ui_kb_s), UiText.get(R.string.ui_mb_s), UiText.get(R.string.ui_gb_s))
    var value = bytesPerSecond.coerceAtLeast(0L).toDouble()
    var index = 0
    while (value >= 1024.0 && index < units.lastIndex) {
        value /= 1024.0
        index++
    }
    return if (index == 0 || value >= 100.0) String.format(Locale.US, "%.0f %s", value, units[index])
    else String.format(Locale.US, "%.1f %s", value, units[index])
}

fun formatBytes(bytes: Long): String {
    val units = listOf(UiText.get(R.string.ui_b_3b677e), UiText.get(R.string.ui_kb), UiText.get(R.string.ui_mb), UiText.get(R.string.ui_gb), UiText.get(R.string.ui_tb))
    var value = bytes.coerceAtLeast(0L).toDouble()
    var index = 0
    while (value >= 1024.0 && index < units.lastIndex) {
        value /= 1024.0
        index++
    }
    return if (index == 0) UiText.get(R.string.ui_b, bytes.coerceAtLeast(0L)) else String.format(Locale.US, "%.1f %s", value, units[index])
}
