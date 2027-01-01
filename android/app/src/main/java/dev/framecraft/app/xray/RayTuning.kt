package dev.framecraft.app.xray
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

object RayTuning {
    const val MUX_OFF = "off"
    const val MUX_SMUX = "smux"
    const val MUX_YAMUX = "yamux"
    const val MUX_H2MUX = "h2mux"
    const val STRATEGY_LATENCY = "latency"
    const val STRATEGY_PRIORITY = "priority"
    const val BALANCE_ROTATE = "rotate"
    const val BALANCE_CONNECTION = "connection"

    fun normalizeMux(raw: String): String = when (raw.trim().lowercase()) {
        MUX_SMUX -> MUX_SMUX
        MUX_YAMUX -> MUX_YAMUX
        MUX_H2MUX, "http2", "h2" -> MUX_H2MUX
        else -> MUX_OFF
    }

    fun muxLabel(raw: String): String = when (normalizeMux(raw)) {
        MUX_SMUX -> "smux"
        MUX_YAMUX -> "yamux"
        MUX_H2MUX -> "h2mux"
        else -> UiText.get(R.string.ui_vykl_d04c64)
    }

    fun normalizeMuxCount(raw: Int): Int = raw.coerceIn(4, 64)

    fun normalizeAutoStrategy(raw: String): String =
        if (raw.trim().lowercase() == STRATEGY_PRIORITY) STRATEGY_PRIORITY else STRATEGY_LATENCY

    fun autoStrategyLabel(raw: String): String =
        if (normalizeAutoStrategy(raw) == STRATEGY_PRIORITY) UiText.get(R.string.ui_prioritet) else UiText.get(R.string.ui_zaderzhka)

    fun normalizeAutoBalanceMode(raw: String): String =
        if (raw.trim().lowercase() == BALANCE_CONNECTION) BALANCE_CONNECTION else BALANCE_ROTATE

    fun normalizeAutoMaxRtt(raw: Int): Int = if (raw <= 0) 0 else raw.coerceIn(50, 5_000)

    fun normalizeAutoTiers(raw: String): String =
        raw.split('\n', '\r')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(12)
            .joinToString("\n")
            .take(2_048)

    fun normalizePin(raw: String): String = raw.trim().take(256)

    fun normalizeConnectivityUrl(raw: String): String {
        val value = raw.trim().take(256)
        if (value.isEmpty()) return ""
        val scheme = value.substringBefore("://", "").lowercase()
        if (scheme != "http" && scheme != "https") return ""
        return value
    }
}

data class RayBuildOptions(
    val engine: String = RayConfig.ENGINE_AUTO,
    val balancer: String = RayConfig.BALANCER_AUTO,
    val selectedFingerprint: String = "",
    val chainPort: Int = 0,
    val tlsFragment: Boolean = false,
    val blockQuic: Boolean = false,
    val autoExpected: Int = 3,
    val autoToleranceMs: Int = 300,
    val autoIntervalSec: Int = 60,
    val remoteDns: String = "https://1.1.1.1/dns-query",
    val routeRules: String = "",
    val mux: String = RayTuning.MUX_OFF,
    val muxCount: Int = 8,
    val sniff: Boolean = true,
    val fakeDns: Boolean = false,
    val autoStrategy: String = RayTuning.STRATEGY_LATENCY,
    val autoTiers: String = "",
    val autoBalance: Boolean = false,
    val autoBalanceMode: String = RayTuning.BALANCE_ROTATE,
    val autoMaxRttMs: Int = 0,
    val autoPinnedFingerprint: String = "",
    val autoConnectivityUrl: String = "",
    val autoStallCheck: Boolean = false,
)
