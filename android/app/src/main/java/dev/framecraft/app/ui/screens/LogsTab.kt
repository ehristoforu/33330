package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.tunnel.LogSeverity
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.SegmentedModeSwitch
import dev.framecraft.app.ui.components.SwitchOption
import dev.framecraft.app.ui.theme.FrameCraftColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogsTab(vm: AppViewModel, onOpenDiagnostics: () -> Unit) {
    val context = LocalContext.current
    val logs by vm.logs.collectAsStateWithLifecycle()
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val probe by vm.probes.collectAsStateWithLifecycle()
    val lastFatalError by vm.lastFatalError.collectAsStateWithLifecycle()
    val pipeline by vm.pipeline.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    var viewMode by rememberSaveable { mutableStateOf("status") }
    var query by remember { mutableStateOf("") }
    var paused by remember { mutableStateOf(false) }

    val activeProfile = cfg.profiles.firstOrNull { it.id == cfg.activeId && it.compatibleWithMode(cfg.settings.netMode) }
        ?: cfg.profiles.firstOrNull { it.compatibleWithMode(cfg.settings.netMode) }
    val modeLabel = when (cfg.settings.netMode) {
        "base" -> "Base"
        "ray", "xray" -> "Ray"
        "tor" -> "Tor"
        "dns" -> "DNS"
        else -> "Turn"
    }
    val protocolLabel = when (cfg.settings.netMode) {
        "base" -> when (val mode = BaseModeCatalog.normalize(cfg.settings.baseMode)) {
            BaseModeCatalog.AETHER -> "Aether · " + BaseModeCatalog.aetherProtocolLabel(cfg.settings.aetherProtocol)
            BaseModeCatalog.PSIPHON -> "Psiphon"
            BaseModeCatalog.LANTERN -> "Lantern"
            else -> if (mode == BaseModeCatalog.PROTON || mode == BaseModeCatalog.MOZILLA) BaseModeCatalog.label(mode) else "Base"
        }
        "ray", "xray" -> "Ray · " + dev.framecraft.app.xray.XrayCatalog.label(cfg.settings.xrayMode)
        "tor" -> listOfNotNull("Tor", activeProfile?.name?.takeIf { it.isNotBlank() }).joinToString(" · ")
        "dns" -> activeProfile?.let { "${it.protocol} · ${it.name}" } ?: core.activeCarrier.ifBlank { "DNS" }
        else -> activeProfile?.let { p ->
            if (NativeCarrierRegistry.isNativeProtocol(p.protocol)) {
                nativeProtocolTitle(p.protocol) + if (p.name.isNotBlank()) " · ${p.name}" else ""
            } else {
                "${providerLabel(p.provider)} · ${carrierLabel(p.carrier)}"
            }
        } ?: core.activeCarrier.ifBlank { "Turn" }
    }

    val headerSubtitle = (listOf(modeLabel) + protocolLabel.split(" · "))
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString(" · ")

    val filtered = remember(logs, query) {
        if (query.isBlank()) logs
        else logs.filter { e ->
            e.message.contains(query, ignoreCase = true) ||
                e.category.title.contains(query, ignoreCase = true)
        }
    }

    LaunchedEffect(filtered.size, viewMode) {
        if (viewMode == "logs" && !paused && filtered.isNotEmpty() && !listState.isScrollInProgress) {
            listState.scrollToItem(filtered.size - 1)
        }
    }

    val fullText = remember(logs, core, telemetry, probe, headerSubtitle, context) {
        buildString {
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
    }

    val errors = logs.count { it.severity == LogSeverity.ERROR }
    val warnings = logs.count { it.severity == LogSeverity.WARN }
    val repeats = logs.sumOf { (it.count - 1).coerceAtLeast(0) }
    val lastLog = remember(logs) { logs.maxByOrNull { maxOf(it.lastAtMs, it.atMs) } }
    val lastLogMs = lastLog?.let { maxOf(it.lastAtMs, it.atMs) } ?: 0L
    val lastTime = if (lastLogMs > 0) timeFormat.format(Date(lastLogMs)) else "—"
    val colors = MaterialTheme.colorScheme
    val fatalText = lastFatalError?.takeIf { it.isNotBlank() }
    val commandText = fatalText ?: lastLog?.message ?: UiText.get(R.string.ui_komand_poka_ne_bylo)
    val commandTone = when {
        fatalText != null -> colors.error
        lastLog == null -> colors.onSurfaceVariant
        lastLog.severity == LogSeverity.ERROR -> colors.error
        lastLog.severity == LogSeverity.WARN -> FrameCraftColors.warning
        lastLog.severity == LogSeverity.OK -> FrameCraftColors.connected
        else -> colors.primary
    }
    val commandLabel = when {
        fatalText != null -> UiText.get(R.string.ui_oshibka)
        lastLog == null -> UiText.get(R.string.ui_ozhidanie)
        lastLog.severity == LogSeverity.ERROR -> UiText.get(R.string.ui_oshibka)
        lastLog.severity == LogSeverity.WARN -> UiText.get(R.string.ui_vnimanie)
        lastLog.severity == LogSeverity.OK -> UiText.get(R.string.ui_gotovo)
        else -> UiText.get(R.string.ui_info)
    }
    val summary = buildString {
        append(UiText.get(R.string.ui_sobytiy_oshibok, logs.size, errors))
        if (warnings > 0) append(UiText.get(R.string.ui_vazhno, warnings))
        if (repeats > 0) append(" · ×$repeats")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppScreenHeader(
            showTitle = false,
            title = UiText.get(R.string.ui_logi),
            subtitle = headerSubtitle,
        ) {
            IconButton(onClick = { vm.runDiagnostics(context); onOpenDiagnostics() }) {
                Icon(Icons.Rounded.NetworkCheck, contentDescription = UiText.get(R.string.ui_diagnostika), tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = { vm.clearLogs() }) {
                Icon(Icons.Rounded.Delete, contentDescription = UiText.get(R.string.ui_ochistit), tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("FrameCraft Logs", fullText))
                Toast.makeText(context, UiText.get(R.string.ui_logi_skopirovany), Toast.LENGTH_SHORT).show()
            }) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = UiText.get(R.string.ui_kopirovat), tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = { shareLogs(context, fullText) }) {
                Icon(Icons.Rounded.Share, contentDescription = UiText.get(R.string.ui_eksport), tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }

        SegmentedModeSwitch(
            options = listOf(
                SwitchOption("status", UiText.get(R.string.ui_status_i_grafiki)),
                SwitchOption("logs", UiText.get(R.string.ui_polnye_logi)),
            ),
            selected = viewMode,
            onSelect = { viewMode = it },
        )

        if (viewMode == "status") {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LastCommandCard(
                    commandText = commandText,
                    statusLabel = commandLabel,
                    statusTone = commandTone,
                    timeText = lastTime,
                    summary = summary,
                )
                if (fatalText != null) {
                    FatalErrorCard(text = fatalText, onDismiss = { vm.dismissFatalError() })
                }
                if (pipeline.visible) {
                    ConnectionPipelineCard(pipeline = pipeline)
                }
                if (telemetry.base != null) {
                    BaseStatusCard(telemetry = telemetry)
                    BaseGraphsCard(telemetry = telemetry)
                }
                LogGraphsCard(telemetry = telemetry, probe = probe, connected = core.connected)
            }
        } else {
            if (fatalText != null) {
                FatalErrorCard(text = fatalText, onDismiss = { vm.dismissFatalError() })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    query,
                    { query = it },
                    placeholder = { Text(UiText.get(R.string.ui_poisk_po_logam)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                ProtocolChip(
                    label = if (paused) UiText.get(R.string.ui_avto) else UiText.get(R.string.ui_pauza),
                    selected = paused,
                    modifier = Modifier.width(86.dp),
                ) { paused = !paused }
            }
            AppSectionCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.Top,
            ) {
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (logs.isEmpty()) UiText.get(R.string.ui_sobytiy_net) else UiText.get(R.string.ui_nichego_ne_naydeno),
                            color = colors.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        items(filtered, key = { it.id }) { entry ->
                            LogRow(
                                entry = entry,
                                timeFormat = timeFormat,
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
    }
}
