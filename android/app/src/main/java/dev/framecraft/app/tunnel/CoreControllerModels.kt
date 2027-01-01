package dev.framecraft.app.tunnel
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

enum class PipelineStepState { IDLE, RUNNING, OK, ERROR }

data class PipelineStatus(
    val visible: Boolean = false,
    val config: PipelineStepState = PipelineStepState.IDLE,
    val provider: PipelineStepState = PipelineStepState.IDLE,
    val carrier: PipelineStepState = PipelineStepState.IDLE,
    val auth: PipelineStepState = PipelineStepState.IDLE,
    val tun: PipelineStepState = PipelineStepState.IDLE,
)

enum class LogSeverity { INFO, OK, WARN, ERROR }

enum class LogCategory(val title: String) {
    CONNECTION(UiText.get(R.string.ui_soedinenie)),
    NETWORK(UiText.get(R.string.ui_set)),
    CARRIER("Carrier"),
    DNS("DNS"),
    TOR("Tor"),
    BASE("Base"),
    AETHER("Aether"),
    XRAY("Ray"),
    TGPROXY(UiText.get(R.string.ui_tg_servis)),
    SCAN(UiText.get(R.string.ui_skaner)),
    SPEED(UiText.get(R.string.ui_skorost)),
    ROUTING(UiText.get(R.string.ui_marshrutizatsiya)),
    PROBE(UiText.get(R.string.ui_proba)),
    CORE(UiText.get(R.string.ui_yadro)),
    SYSTEM(UiText.get(R.string.ui_obschee)),
}

data class LogEntry(
    val id: Long,
    val message: String,
    val severity: LogSeverity = LogSeverity.INFO,
    val category: LogCategory = LogCategory.SYSTEM,
    val count: Int = 1,
    val key: String = "",
    val atMs: Long = 0L,
    val lastAtMs: Long = 0L,
)

data class CoreState(
    val running: Boolean = false,
    val connected: Boolean = false,
    val ip: String = "",
    val dns: String = "",
    val mtu: Int = 1280,
    val error: String = "",
    val connectedSinceMs: Long = 0L,
    val activeProfileName: String = "",
    val activeCarrier: String = "",
    val activeProvider: String = "",
)

data class DiagStep(
    val name: String,
    val ok: Boolean,
    val durationMs: Long,
    val detail: String,
)

data class DiagResult(
    val running: Boolean = false,
    val steps: List<DiagStep> = emptyList(),
    val summary: String = "",
    val ok: Boolean? = null,
)
