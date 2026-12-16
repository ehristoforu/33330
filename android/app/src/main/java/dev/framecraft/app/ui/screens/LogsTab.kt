package dev.framecraft.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.tunnel.LogCategory
import dev.framecraft.app.tunnel.LogSeverity
import dev.framecraft.app.tunnel.PipelineStatus
import dev.framecraft.app.tunnel.PipelineStepState
import dev.framecraft.app.ui.components.Pill
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.theme.FrameCraftColors
import java.io.File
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

    var filter by rememberSaveable { mutableIntStateOf(0) }
    var categoryFilter by rememberSaveable { mutableStateOf("ALL") }
    var query by remember { mutableStateOf("") }
    var paused by remember { mutableStateOf(false) }
    var showGraphs by rememberSaveable { mutableStateOf(true) }

    val activeProfile = cfg.profiles.firstOrNull { it.id == cfg.activeId && it.compatibleWithMode(cfg.settings.netMode) }
        ?: cfg.profiles.firstOrNull { it.compatibleWithMode(cfg.settings.netMode) }
    val modeLabel = when (cfg.settings.netMode) {
        "base" -> "Base"
        "tor" -> "Tor"
        "dns" -> "DNS"
        else -> "Turn"
    }
    val protocolLabel = when (cfg.settings.netMode) {
        "base" -> "Desync"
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

    val presentCategories = remember(logs) {
        LogCategory.values().filter { cat -> logs.any { it.category == cat } }
    }
    val filtered = remember(logs, filter, categoryFilter, query) {
        logs.filter { e ->
            val bySeverity = when (filter) {
                1 -> e.severity == LogSeverity.ERROR
                2 -> e.severity == LogSeverity.WARN || e.severity == LogSeverity.ERROR
                3 -> e.severity == LogSeverity.INFO || e.severity == LogSeverity.OK
                else -> true
            }
            val byCategory = categoryFilter == "ALL" || e.category.name == categoryFilter
            val byQuery = query.isBlank() ||
                e.message.contains(query, ignoreCase = true) ||
                e.category.title.contains(query, ignoreCase = true)
            bySeverity && byCategory && byQuery
        }
    }

    LaunchedEffect(filtered.size) {
        if (!paused && filtered.isNotEmpty() && !listState.isScrollInProgress) {
            listState.scrollToItem(filtered.size - 1)
        }
    }

    val fullText = remember(logs, core, telemetry, probe, modeLabel, protocolLabel) {
        buildString {
            appendLine("FrameCraft logs · $modeLabel · $protocolLabel")
            if (core.connected) {
                appendLine(
                    "[STATUS] IP=${core.ip} MTU=${core.mtu} ${core.activeCarrier}/${core.activeProvider} " +
                        "down=${telemetry.downBps}B/s up=${telemetry.upBps}B/s ping=${probe.pingMs ?: "-"}ms",
                )
            }
            logs.forEach { e ->
                val suffix = if (e.count > 1) " (x${e.count})" else ""
                val time = if (e.atMs > 0) timeFormat.format(Date(e.atMs)) else "--:--:--"
                appendLine("$time [${e.category.name}/${e.severity}] ${e.message}$suffix")
            }
        }.trim()
    }

    val errors = logs.count { it.severity == LogSeverity.ERROR }
    val warnings = logs.count { it.severity == LogSeverity.WARN }
    val repeats = logs.sumOf { (it.count - 1).coerceAtLeast(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Логи",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    "$modeLabel · $protocolLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { vm.runDiagnostics(context); onOpenDiagnostics() }) {
                Icon(Icons.Rounded.NetworkCheck, contentDescription = "Диагностика", tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = { vm.clearLogs() }) {
                Icon(Icons.Filled.Delete, contentDescription = "Очистить", tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("FrameCraft Logs", fullText))
                Toast.makeText(context, "Логи скопированы", Toast.LENGTH_SHORT).show()
            }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать", tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = { shareLogs(context, fullText) }) {
                Icon(Icons.Filled.Share, contentDescription = "Экспорт", tint = MaterialTheme.colorScheme.primary)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Pill("${logs.size} событий", tone = MaterialTheme.colorScheme.primary)
            Pill("ошибок $errors", tone = if (errors > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (warnings > 0) Pill("важно $warnings", tone = FrameCraftColors.warning)
            if (repeats > 0) Pill("×$repeats", tone = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (showGraphs) {
            LogGraphsCard(telemetry = telemetry, probe = probe, connected = core.connected)
        }

        AnimatedVisibility(visible = pipeline.visible) {
            ConnectionPipelineCard(pipeline = pipeline)
        }

        if (!lastFatalError.isNullOrBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = lastFatalError.orEmpty(),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("FrameCraft Error", lastFatalError.orEmpty()))
                            Toast.makeText(context, "Ошибка скопирована", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать", tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { vm.dismissFatalError() }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Скрыть", tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        OutlinedTextField(
            query,
            { query = it },
            label = { Text("Поиск") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("Все", "Ошибки", "Важно", "События").forEachIndexed { index, label ->
                ProtocolChip(label, filter == index, modifier = Modifier.weight(1f)) { filter = index }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ProtocolChip("Все", categoryFilter == "ALL") { categoryFilter = "ALL" }
                presentCategories.forEach { cat ->
                    ProtocolChip(cat.title, categoryFilter == cat.name) { categoryFilter = cat.name }
                }
            }
            TextButton(onClick = { showGraphs = !showGraphs }) {
                Text(if (showGraphs) "Скрыть графики" else "Графики", style = MaterialTheme.typography.labelSmall)
            }
        }
        ProtocolChip("Пауза", paused, modifier = Modifier.fillMaxWidth()) { paused = !paused }

        val colors = MaterialTheme.colorScheme
        Card(
            modifier = Modifier.fillMaxSize(),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            shape = RoundedCornerShape(14.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) {
            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (logs.isEmpty()) "Событий нет" else "Ничего не найдено",
                        color = colors.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(filtered, key = { it.id }) { entry ->
                        val color = when (entry.severity) {
                            LogSeverity.OK -> FrameCraftColors.connected
                            LogSeverity.ERROR -> colors.error
                            LogSeverity.WARN -> FrameCraftColors.warning
                            LogSeverity.INFO -> colors.onSurface
                        }
                        val catColor = logCategoryColor(entry.category, colors.primary)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("FrameCraft Log", entry.message))
                                    Toast.makeText(context, "Строка скопирована", Toast.LENGTH_SHORT).show()
                                },
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = if (entry.atMs > 0) timeFormat.format(Date(entry.atMs)) else "--:--:--",
                                color = colors.onSurfaceVariant,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.5.sp,
                                modifier = Modifier.width(50.dp).padding(top = 2.dp),
                            )
                            Box(
                                Modifier
                                    .padding(top = 5.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(catColor),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = entry.message,
                                color = color,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.weight(1f),
                            )
                            if (entry.count > 1) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "×${entry.count}",
                                    color = colors.onSurfaceVariant,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun logCategoryColor(category: LogCategory, primary: Color): Color = when (category) {
    LogCategory.CONNECTION -> primary
    LogCategory.NETWORK -> Color(0xFF0EA5E9)
    LogCategory.CARRIER -> Color(0xFFF97316)
    LogCategory.DNS -> Color(0xFF06B6D4)
    LogCategory.TOR -> Color(0xFF8B5CF6)
    LogCategory.BASE -> Color(0xFFEAB308)
    LogCategory.PROBE -> FrameCraftColors.connected
    LogCategory.CORE -> Color(0xFF94A3B8)
    LogCategory.SYSTEM -> Color(0xFF94A3B8)
}

@Composable
private fun ConnectionPipelineCard(pipeline: PipelineStatus, modifier: Modifier = Modifier) {
    val steps = listOf(
        "Конфиг" to pipeline.config,
        "Провайдер" to pipeline.provider,
        "Канал" to pipeline.carrier,
        "Auth" to pipeline.auth,
        "TUN" to pipeline.tun,
    )
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            steps.forEach { (label, st) ->
                val dotColor = when (st) {
                    PipelineStepState.OK -> FrameCraftColors.connected
                    PipelineStepState.RUNNING -> MaterialTheme.colorScheme.primary
                    PipelineStepState.ERROR -> MaterialTheme.colorScheme.error
                    PipelineStepState.IDLE -> MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun shareLogs(context: Context, text: String) {
    if (text.isBlank()) {
        Toast.makeText(context, "Логов пока нет", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        val f = File(context.cacheDir, "framecraft-logs.txt")
        f.writeText(text, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Экспорт логов"))
    }.onFailure {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text.take(32000))
        }
        context.startActivity(Intent.createChooser(intent, "Поделиться логами"))
    }
}
