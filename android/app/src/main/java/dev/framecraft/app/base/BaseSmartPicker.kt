package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import dev.framecraft.app.data.AppSettings

data class BaseProbeResult(
    val id: String,
    val phase: Int,
    val ok: Boolean,
    val ms: Long,
    val downloadedBytes: Long = 0L,
    val pqOk: Boolean = false,
    val errorKind: String = "",
    val attempts: Int = 1,
    val successes: Int = if (ok) 1 else 0,
) {
    val verdict: String get() = when {
        !ok -> "fail"
        attempts < 2 -> "pass"
        else -> BaseSmartPicker.classify(successes, attempts)
    }

    val unstable: Boolean get() = verdict == "unstable"
}

object BaseSmartPicker {
    data class Phase(
        val name: String,
        val host: String,
        val tags: Set<String>,
        val requiresPq: Boolean = false,
        val path: String = "/",
        val minBytes: Int = BaseProbe.DEFAULT_MIN_BYTES,
    )

    val phases = listOf(
        Phase("PQ-TLS/YouTube", "www.youtube.com", setOf("tls", "youtube", "universal"), requiresPq = true),
        Phase("TCP/Google", "www.google.com", setOf("tls", "universal", "mobile")),
        Phase("QUIC/Discord", "discord.com", setOf("quic", "discord", "udp")),
    )

    fun candidatesFor(
        all: List<BaseStrategy>,
        phase: Phase,
        limit: Int = 8,
        operatorKey: String = "",
        wifi: Boolean? = null,
    ): List<BaseStrategy> {
        val operator = StrategyOperatorCatalog.profile(operatorKey)
        return all.filter { it.enabled && it.args.isNotEmpty() }
            .filter { s -> s.protocol == "any" || s.tags.any { it in phase.tags } }
            .sortedWith(
                compareByDescending<BaseStrategy> { StrategyOperatorCatalog.affinity(it, operator, wifi) }
                    .thenByDescending { it.weight },
            )
            .take(limit)
    }

    fun operatorKey(ctx: Context): String {
        val tm = runCatching { ctx.getSystemService(TelephonyManager::class.java) }.getOrNull() ?: return ""
        val names = runCatching {
            listOfNotNull(tm.networkOperatorName, tm.simOperatorName).joinToString(" ")
        }.getOrDefault("")
        val codes = runCatching {
            listOfNotNull(tm.networkOperator, tm.simOperator).joinToString(",")
        }.getOrDefault("")
        val profile = StrategyOperatorCatalog.detect(names, codes) ?: StrategyOperatorCatalog.detect(codes, codes)
        return profile?.key.orEmpty()
    }

    fun classify(successes: Int, completed: Int): String = when {
        completed < 2 -> "cancelled"
        successes >= 2 -> "pass"
        successes == 1 -> "unstable"
        else -> "fail"
    }

    fun score(r: BaseProbeResult): Long {
        if (!r.ok) return Long.MIN_VALUE
        val pqScore = if (r.pqOk) 4000L else -1200L
        val byteBonus = (r.downloadedBytes.coerceIn(0L, 262144L) / 1024L) * 8L
        val stability = if (r.unstable) -1500L else 0L
        return 10_000L + pqScore + byteBonus + stability - r.ms.coerceAtMost(9_000L) - r.phase * 10L
    }

    fun rank(results: List<BaseProbeResult>): String? =
        results.maxByOrNull { score(it) }?.takeIf { it.ok }?.id

    fun isWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    fun storedId(s: AppSettings, wifi: Boolean): String =
        (if (wifi) s.baseStrategyWifi else s.baseStrategyMobile).ifBlank { s.baseStrategy }
            .ifBlank { if (wifi) "preset-balanced" else "preset-mobile" }

    fun withStrategy(s: AppSettings, wifi: Boolean, id: String): AppSettings =
        if (wifi) s.copy(baseStrategyWifi = id) else s.copy(baseStrategyMobile = id)

    fun networkLabel(wifi: Boolean): String = if (wifi) "Wi-Fi" else UiText.get(R.string.ui_mobilnaya)
}
