package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.data.Profile
import dev.framecraft.app.tunnel.CoreState
import dev.framecraft.app.tunnel.LogEntry
import dev.framecraft.app.tunnel.ProbeState
import dev.framecraft.app.tunnel.TelemetryState
import java.text.SimpleDateFormat
import java.util.Date

internal fun logsModeLabel(netMode: String): String = when (netMode) {
    "base" -> "Base"
    "ray", "xray" -> "Ray"
    "tor" -> "Tor"
    "dns" -> "DNS"
    else -> "Turn"
}

internal fun logsProtocolLabel(
    netMode: String,
    baseMode: String,
    aetherProtocol: String,
    xrayMode: String,
    activeProfile: Profile?,
    activeCarrier: String,
): String = when (netMode) {
    "base" -> when (val mode = BaseModeCatalog.normalize(baseMode)) {
        BaseModeCatalog.AETHER -> "Aether · " + BaseModeCatalog.aetherProtocolLabel(aetherProtocol)
        BaseModeCatalog.PSIPHON -> "Psiphon"
        BaseModeCatalog.LANTERN -> "Lantern"
        else -> if (mode == BaseModeCatalog.PROTON || mode == BaseModeCatalog.MOZILLA) BaseModeCatalog.label(mode) else "Base"
    }
    "ray", "xray" -> "Ray · " + dev.framecraft.app.xray.XrayCatalog.label(xrayMode)
    "tor" -> listOfNotNull("Tor", activeProfile?.name?.takeIf { it.isNotBlank() }).joinToString(" · ")
    "dns" -> activeProfile?.let { "${it.protocol} · ${it.name}" } ?: activeCarrier.ifBlank { "DNS" }
    else -> activeProfile?.let { p ->
        if (NativeCarrierRegistry.isNativeProtocol(p.protocol)) {
            nativeProtocolTitle(p.protocol) + if (p.name.isNotBlank()) " · ${p.name}" else ""
        } else {
            "${providerLabel(p.provider)} · ${carrierLabel(p.carrier)}"
        }
    } ?: activeCarrier.ifBlank { "Turn" }
}

internal fun logsHeaderSubtitle(modeLabel: String, protocolLabel: String): String =
    (listOf(modeLabel) + protocolLabel.split(" · "))
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString(" · ")

internal fun buildLogsText(
    logs: List<LogEntry>,
    core: CoreState,
    telemetry: TelemetryState,
    probe: ProbeState,
    headerSubtitle: String,
    timeFormat: SimpleDateFormat,
    context: Context,
): String = buildString {
    appendLine("FrameCraft logs · $headerSubtitle")
    appendLine(dev.framecraft.app.base.DeviceDiagnostics.summary(context))
    if (core.connected) {
        appendLine(
            "[STATUS] IP=${core.ip} MTU=${core.mtu} ${core.activeCarrier}/${core.activeProvider} " +
                "down=${telemetry.downBps}B/s up=${telemetry.upBps}B/s ping=${probe.pingMs ?: "-"}ms",
        )
        appendLine(
            "[EXIT] ip=${probe.exitIp.ifBlank { "-" }} country=${probe.exitCountry.ifBlank { "-" }} " +
                "speed=${probe.downMbps?.let { "%.1f".format(it) } ?: "-"}Mbps",
        )
    }
    logs.forEach { e ->
        val suffix = if (e.count > 1) " (x${e.count})" else ""
        val stamp = maxOf(e.lastAtMs, e.atMs)
        val time = if (stamp > 0) timeFormat.format(Date(stamp)) else "--:--:--"
        appendLine("$time [${e.category.name}/${e.severity}] ${e.message}$suffix")
    }
}.trim()
