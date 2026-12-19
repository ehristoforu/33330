package dev.framecraft.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.MirrlyEngine
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.base.TgProxyBackground
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BaseTelegramCard(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val status by TgProxy.status.collectAsStateWithLifecycle()
    val s = cfg.settings
    val haptics = rememberHaptics(s.hapticsEnabled)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var statusLine by remember { mutableStateOf("") }
    var stats by remember { mutableStateOf("") }
    var applyJob by remember { mutableStateOf<Job?>(null) }
    var networkExpanded by remember { mutableStateOf(false) }
    var tlsExpanded by remember { mutableStateOf(false) }
    var mediaExpanded by remember { mutableStateOf(false) }
    var portText by remember(s.tgProxyPort) { mutableStateOf(s.tgProxyPort.toString()) }
    var bufferText by remember(s.tgProxyBufferKb) { mutableStateOf(s.tgProxyBufferKb.toString()) }
    var workersText by remember(s.tgProxyWorkers) { mutableStateOf(s.tgProxyWorkers) }
    var domainText by remember(s.tgProxyCfDomain) { mutableStateOf(s.tgProxyCfDomain) }

    val available = TgProxy.available
    val running = s.tgProxyEnabled && (status.running || TgProxy.running)
    val displayPort = if (status.port > 0) status.port else s.tgProxyPort
    val secret = s.tgProxySecret
    val link = if (secret.length == 32) TgProxy.link(s.tgProxyPort, secret, s.tgProxyTls) else ""
    val statusMessage = statusLine.ifBlank {
        if (status.error.isNotBlank()) "Ошибка: ${status.error}" else status.message
    }
    val statusIsError = statusMessage.contains("Ошибка", true) || statusMessage.contains("недоступ", true)

    fun startProxy(restart: Boolean) {
        val current = vm.cfg.value.settings
        val sec = TgProxy.ensureSecret(current) { value ->
            vm.updateSettings { it.copy(tgProxySecret = value) }
        }
        val effective = current.copy(tgProxySecret = sec)
        haptics.tick()
        statusLine = if (restart) "Перезапуск…" else "Запуск…"
        scope.launch {
            val rc = withContext(Dispatchers.IO) {
                if (restart) TgProxy.restart(ctx, effective, sec) else TgProxy.start(ctx, effective, sec)
            }
            if (rc == 0) {
                runCatching { TgProxyService.start(ctx) }
                statusLine = (if (restart) "Перезапущен" else "Запущен") + " · 127.0.0.1:${TgProxy.activePort}"
            } else {
                val err = TgProxy.status.value.error.ifBlank { "код $rc" }
                statusLine = "Ошибка запуска: $err"
            }
        }
    }

    fun stopProxy() {
        applyJob?.cancel()
        haptics.tick()
        statusLine = "Остановка…"
        scope.launch {
            val rc = withContext(Dispatchers.IO) { TgProxy.stop() }
            runCatching { TgProxyService.stop(ctx) }
            stats = ""
            statusLine = if (rc == 0 || rc == -1) "Остановлен" else "Остановлен (код $rc)"
        }
    }

    fun scheduleApply(transform: (AppSettings) -> AppSettings) {
        vm.updateSettings(transform)
        if (!vm.cfg.value.settings.tgProxyEnabled) return
        applyJob?.cancel()
        applyJob = scope.launch {
            delay(350L)
            val current = vm.cfg.value.settings
            if (!current.tgProxyEnabled) return@launch
            val sec = TgProxy.ensureSecret(current) { value ->
                vm.updateSettings { it.copy(tgProxySecret = value) }
            }
            val effective = current.copy(tgProxySecret = sec)
            statusLine = "Применение настроек…"
            val rc = withContext(Dispatchers.IO) { TgProxy.restart(ctx, effective, sec) }
            if (rc == 0) {
                runCatching { TgProxyService.sync(ctx) }
                statusLine = "Настройки применены · 127.0.0.1:${TgProxy.activePort}"
            } else {
                val err = TgProxy.status.value.error.ifBlank { "код $rc" }
                statusLine = "Ошибка применения: $err"
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Telegram-сервис", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "127.0.0.1:$displayPort · " +
                            when {
                                !s.tgProxyEnabled -> "выключен"
                                status.starting -> "запуск…"
                                running -> "работает в фоне"
                                status.error.isNotBlank() -> "ошибка"
                                else -> "остановлен"
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = s.tgProxyEnabled,
                    onCheckedChange = { on ->
                        applyJob?.cancel()
                        vm.updateSettings { it.copy(tgProxyEnabled = on) }
                        if (on) startProxy(restart = false) else stopProxy()
                    },
                )
            }
            if (!available) {
                Text(
                    "Движок недоступен: ${MirrlyEngine.loadError.ifBlank { "библиотека не загружена" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (secret.length == 32) {
                Text(
                    link,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton(
                        text = "Ссылка",
                        onClick = {
                            copyToClipboard(ctx, "FrameCraft TG", link)
                            haptics.confirm()
                            Toast.makeText(ctx, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    AppSecondaryButton(
                        text = "Перезапуск",
                        onClick = {
                            applyJob?.cancel()
                            if (!vm.cfg.value.settings.tgProxyEnabled) {
                                vm.updateSettings { it.copy(tgProxyEnabled = true) }
                            }
                            startProxy(restart = true)
                        },
                        modifier = Modifier.weight(1f),
                    )
                    AppSecondaryButton(
                        text = "Статистика",
                        onClick = {
                            scope.launch {
                                val text = withContext(Dispatchers.IO) { runCatching { TgProxy.stats() }.getOrDefault("") }
                                stats = text.ifBlank { "Нет данных: сервис не запущен" }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (stats.isNotBlank()) {
                Text(
                    stats,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (statusMessage.isNotBlank()) {
                Text(
                    statusMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (status.restarts > 0) {
                Text(
                    "Перезапусков: ${status.restarts}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TgAccordionHeader(
                title = "Сетевые параметры",
                summary = "127.0.0.1:$displayPort · ${if (s.tgProxyCf) "CF" else "напрямую"} · ${if (s.tgProxyPort80) "HTTP 80" else "TLS"}",
                expanded = networkExpanded,
                onToggle = { networkExpanded = !networkExpanded },
            )
            if (networkExpanded) {
                TgSwitchRow("Cloudflare / Flowseal Anycast", "Вкл — облачный маршрут или Anycast; выкл — прямое соединение", s.tgProxyCf) { v ->
                    scheduleApply { it.copy(tgProxyCf = v) }
                }
                TgSwitchRow("Порт 80 (HTTP)", "Резервный HTTP-канал при ограничении TLS", s.tgProxyPort80) { v ->
                    scheduleApply { it.copy(tgProxyPort80 = v) }
                }
                OutlinedTextField(
                    value = workersText,
                    onValueChange = { v ->
                        workersText = v
                        scheduleApply { it.copy(tgProxyWorkers = v) }
                    },
                    label = { Text("Свои Worker-домены (через запятую)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = domainText,
                    onValueChange = { v ->
                        domainText = v
                        scheduleApply { it.copy(tgProxyCfDomain = v) }
                    },
                    label = { Text("Свой домен Cloudflare") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { value ->
                        val digits = value.filter { it.isDigit() }.take(5)
                        portText = digits
                        val port = digits.toIntOrNull() ?: return@OutlinedTextField
                        if (port in 1024..65535) scheduleApply { it.copy(tgProxyPort = port) }
                    },
                    label = { Text("Порт (1024–65535)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TgAccordionHeader(
                title = "TLS-параметры",
                summary = "${if (s.tgProxyTls) "TLS вкл" else "TLS выкл"} · ${s.tgProxyFingerprint} · ${if (s.tgProxySplit) "split" else "без split"}",
                expanded = tlsExpanded,
                onToggle = { tlsExpanded = !tlsExpanded },
            )
            if (tlsExpanded) {
                TgSwitchRow("TLS-обёртка", "Защищённое соединение вместо открытого", s.tgProxyTls) { v ->
                    scheduleApply { it.copy(tgProxyTls = v) }
                }
                TgSwitchRow("Split ClientHello", "Разделение стартового пакета TLS", s.tgProxySplit) { v ->
                    scheduleApply { it.copy(tgProxySplit = v) }
                }
                TgSwitchRow("Мусор в записях", "Случайное заполнение записей TLS", s.tgProxyPadding) { v ->
                    scheduleApply { it.copy(tgProxyPadding = v) }
                }
                TgSwitchRow("Split всех доменов", "Разделение для любых доменов, не только Telegram", s.tgProxySplitAll) { v ->
                    scheduleApply { it.copy(tgProxySplitAll = v) }
                }
                TgSwitchRow("Flowseal per-DC", "Резервные Anycast-домены по DC", s.tgProxyFlowseal) { v ->
                    scheduleApply { it.copy(tgProxyFlowseal = v) }
                }
                TgSwitchRow("TCP NoDelay", "Отключить алгоритм Нагла", s.tgProxyTcpNoDelay) { v ->
                    scheduleApply { it.copy(tgProxyTcpNoDelay = v) }
                }
                Text("Профиль TLS-отпечатка", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("auto", "chrome155", "chrome").forEach { fp ->
                        ProtocolChip(fp, s.tgProxyFingerprint == fp, modifier = Modifier.weight(1f)) {
                            haptics.tick()
                            scheduleApply { it.copy(tgProxyFingerprint = fp) }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("firefox", "safari").forEach { fp ->
                        ProtocolChip(fp, s.tgProxyFingerprint == fp, modifier = Modifier.weight(1f)) {
                            haptics.tick()
                            scheduleApply { it.copy(tgProxyFingerprint = fp) }
                        }
                    }
                }
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TgAccordionHeader(
                title = "Медиа и звонки",
                summary = "Шлюз ${s.tgProxyMediaGateway} · буфер ${s.tgProxyBufferKb} КБ · ${if (s.tgProxySafeMedia) "медиа вкл" else "медиа выкл"}",
                expanded = mediaExpanded,
                onToggle = { mediaExpanded = !mediaExpanded },
            )
            if (mediaExpanded) {
                TgSwitchRow("Безопасное медиа", "Аккуратный handshake для звонков и медиа", s.tgProxySafeMedia) { v ->
                    scheduleApply { it.copy(tgProxySafeMedia = v) }
                }
                TgSwitchRow("CDN-полоса", "Разносить медиа по CDN-маршрутам", s.tgProxyCdnStripe) { v ->
                    scheduleApply { it.copy(tgProxyCdnStripe = v) }
                }
                TgSwitchRow("Энергосбережение", "Троттлинг дозвонов при слабой сети", s.tgProxyPowerSave) { v ->
                    scheduleApply { it.copy(tgProxyPowerSave = v) }
                }
                Text("Медиа-шлюз", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(0 to "Авто", 1 to "Flowseal 220", 2 to "Passthrough").forEach { (id, label) ->
                        ProtocolChip(label, s.tgProxyMediaGateway == id, modifier = Modifier.weight(1f)) {
                            haptics.tick()
                            scheduleApply { it.copy(tgProxyMediaGateway = id) }
                        }
                    }
                }
                OutlinedTextField(
                    value = bufferText,
                    onValueChange = { value ->
                        val digits = value.filter { it.isDigit() }.take(4)
                        bufferText = digits
                        val kb = digits.toIntOrNull() ?: return@OutlinedTextField
                        if (kb in 64..2048) scheduleApply { it.copy(tgProxyBufferKb = kb) }
                    },
                    label = { Text("Буфер сокета, КБ (64–2048)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            }
        }

        if (TgProxyBackground.isRestricted(ctx)) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BackgroundAccessBanner()
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                AppSecondaryButton(
                    text = "Настройки фона",
                    onClick = { TgProxyBackground.openAutostartSettings(ctx) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TgAccordionHeader(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
    ) {
        Icon(
            if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = if (expanded) "Свернуть" else "Развернуть",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            HintText(summary, maxLines = 1)
        }
    }
}

@Composable
private fun TgSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            HintText(subtitle, maxLines = 2)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
