package dev.unitt.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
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
import dev.unitt.app.AppViewModel
import dev.unitt.app.tunnel.LogSeverity
import dev.unitt.app.tunnel.PipelineStatus
import dev.unitt.app.tunnel.PipelineStepState
import dev.unitt.app.ui.theme.UnittColors
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun LogsTab(vm: AppViewModel) {
    val context = LocalContext.current
    val logs by vm.logs.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val lastFatalError by vm.lastFatalError.collectAsStateWithLifecycle()
    val pipeline by vm.pipeline.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(core.connected, core.connectedSinceMs) {
        if (!core.connected || core.connectedSinceMs <= 0L) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(5000)
        }
    }

    // shortcut: мгновенный скролл вместо анимации — animateScrollToItem на каждую
    // строку вешал UI при шторме логов; апгрейд до анимации когда шторм утихнет.
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty() && !listState.isScrollInProgress) {
            listState.scrollToItem(logs.size - 1)
        }
    }

    val uptimeText = if (core.connected && core.connectedSinceMs > 0L) {
        formatUptime(nowMs - core.connectedSinceMs)
    } else {
        null
    }

    val fullText = remember(logs, core.ip, core.activeCarrier) {
        buildString {
            if (core.connected) {
                appendLine("[STATUS] IP=${core.ip} MTU=${core.mtu} ${core.activeCarrier}/${core.activeProvider}")
            }
            logs.forEach { entry ->
                val suffix = if (entry.count > 1) " (x${entry.count})" else ""
                appendLine("${entry.message}$suffix")
            }
        }.trim()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Лог событий",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Row {
                IconButton(onClick = { vm.clearLogs() }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Очистить", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Unitt Logs", fullText))
                    Toast.makeText(context, "Логи скопированы", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = { shareLogs(context, fullText) }) {
                    Icon(Icons.Filled.Share, contentDescription = "Экспорт", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }

        AnimatedVisibility(visible = pipeline.visible) {
            ConnectionPipelineCard(
                pipeline = pipeline,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        if (!lastFatalError.isNullOrBlank()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(16.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = lastFatalError.orEmpty(),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Unitt Error", lastFatalError.orEmpty()))
                        Toast.makeText(context, "Ошибка скопирована", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать", tint = MaterialTheme.colorScheme.onErrorContainer)
                    }
                    IconButton(onClick = { vm.dismissFatalError() }) {
                        Icon(Icons.Filled.Close, contentDescription = "Скрыть", tint = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }

        val isDark = isSystemInDarkTheme()
        val terminalBg = if (isDark) UnittColors.terminalBgDark else UnittColors.terminalBg

        Card(
            modifier = Modifier.fillMaxSize(),
            colors = CardDefaults.cardColors(containerColor = terminalBg),
            shape = RoundedCornerShape(22.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (core.connected || uptimeText != null) {
                    Surface(
                        color = Color(0xFF14223B),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "IP ${core.ip} · MTU ${core.mtu} · ${core.activeCarrier}/${core.activeProvider}",
                                color = UnittColors.terminalBlue,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (uptimeText != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Filled.Timer,
                                        contentDescription = null,
                                        tint = UnittColors.terminalGreen,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = uptimeText,
                                        color = UnittColors.terminalGreen,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                }

                if (logs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Событий пока нет.\nНажмите «Подключить» на вкладке «Туннель».",
                            color = UnittColors.terminalText.copy(alpha = 0.55f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(logs, key = { it.id }) { entry ->
                            val color = when (entry.severity) {
                                LogSeverity.OK -> UnittColors.terminalGreen
                                LogSeverity.ERROR -> UnittColors.terminalRed
                                LogSeverity.WARN -> UnittColors.warning
                                LogSeverity.INFO -> UnittColors.terminalText
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                            ) {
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
                                        color = UnittColors.terminalBlue,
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
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            steps.forEach { (label, st) ->
                val dotColor = when (st) {
                    PipelineStepState.OK -> UnittColors.connected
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
        val f = File(context.cacheDir, "unitt-logs.txt")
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
