package dev.framecraft.app.base

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.framecraft.app.data.AppSettings

data class BaseProbeResult(
    val id: String,
    val phase: Int,
    val ok: Boolean,
    val ms: Long,
)

object BaseSmartPicker {
    data class Phase(val name: String, val host: String, val tags: Set<String>)

    val phases = listOf(
        Phase("TLS/YouTube", "www.youtube.com", setOf("tls", "youtube", "universal")),
        Phase("TCP/Google", "www.google.com", setOf("tls", "universal", "mobile")),
        Phase("QUIC/Discord", "discord.com", setOf("quic", "discord", "udp")),
    )

    fun candidatesFor(all: List<BaseStrategy>, phase: Phase, limit: Int = 8): List<BaseStrategy> =
        all.filter { it.enabled && it.args.isNotEmpty() }
            .filter { s -> s.protocol == "any" || s.tags.any { it in phase.tags } }
            .sortedByDescending { it.weight }
            .take(limit)

    fun score(r: BaseProbeResult): Long =
        if (!r.ok) Long.MIN_VALUE else 10_000L - r.ms.coerceAtMost(9_000L) - r.phase * 10L

    fun rank(results: List<BaseProbeResult>): String? =
        results.maxByOrNull { score(it) }?.takeIf { it.ok }?.id

    fun isWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    fun storedId(s: AppSettings, wifi: Boolean): String =
        (if (wifi) s.baseStrategyWifi else s.baseStrategyMobile).ifBlank { s.baseStrategy }

    fun withStrategy(s: AppSettings, wifi: Boolean, id: String): AppSettings =
        if (wifi) s.copy(baseStrategyWifi = id) else s.copy(baseStrategyMobile = id)

    fun networkLabel(wifi: Boolean): String = if (wifi) "Wi-Fi" else "Мобильная"
}
