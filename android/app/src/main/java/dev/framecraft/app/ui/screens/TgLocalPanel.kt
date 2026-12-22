package dev.framecraft.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import dev.framecraft.app.base.TgProxyLinks
import dev.framecraft.app.base.TgProxyQueries
import dev.framecraft.app.base.TgProxyBackground
import dev.framecraft.app.base.TgProxySecret
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.base.TgProxyStats
import dev.framecraft.app.base.TgStatsPoint
import dev.framecraft.app.base.TgStatsRaw
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TgLocalPanel(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val status by TgProxy.status.collectAsStateWithLifecycle()
    val s = cfg.settings
    val haptics = rememberHaptics(s.hapticsEnabled)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var statusLine by remember { mutableStateOf("") }
    var applyJob by remember { mutableStateOf<Job?>(null) }
    var settingsExpanded by remember { mutableStateOf(false) }
    var statsOpen by remember { mutableStateOf(false) }
    var statsSamples by remember { mutableStateOf(emptyList<TgStatsPoint>()) }
    var statsRaw by remember { mutableStateOf<TgStatsRaw?>(null) }
    var diagnosticsText by remember { mutableStateOf("") }

    val available = TgProxy.available
    val running = s.tgProxyEnabled && (status.running || TgProxy.running)
    val displayPort = if (status.port > 0) status.port else s.tgProxyPort
    val displayHost = if (s.tgProxyLan) "0.0.0.0" else (if (status.host.isNotBlank()) status.host else "127.0.0.1")
    val secret = s.tgProxySecret
    val link = if (TgProxySecret.valid(secret)) TgProxyLinks.link(displayPort, secret, TgProxy.effectiveTls(s)) else ""
    val statusMessage = statusLine.ifBlank {
        if (status.error.isNotBlank()) "Ошибка: ${status.error}" else status.message
    }
    val statusIsError = statusMessage.contains("Ошибка", true) || statusMessage.contains("недоступ", true)

    LaunchedEffect(statsOpen) {
        if (!statsOpen) return@LaunchedEffect
        statsSamples = emptyList()
        statsRaw = null
        var previous: TgStatsRaw? = null
        var previousAt = 0L
        while (true) {
            val text = withContext(Dispatchers.IO) { runCatching { TgProxy.stats() }.getOrDefault("") }
            diagnosticsText = withContext(Dispatchers.IO) { runCatching { TgProxyQueries.diagnosticSummary() }.getOrDefault("") }
            val raw = TgProxyStats.parse(text)
            val now = System.currentTimeMillis()
            if (raw != null) {
                val point = TgProxyStats.sample(raw, previous, previousAt, now)
                previous = raw
                previousAt = now
                statsRaw = raw
                statsSamples = (statsSamples + point).takeLast(24)
            } else {
                statsRaw = null
            }
            delay(1400L)
        }
    }

    fun startProxy(restart: Boolean) {
        val current = vm.cfg.value.settings
        val sec = TgProxy.ensureSecret(current) { value ->
            vm.updateSettings { it.copy(tgProxySecret = value) }
        }
        val effective = current.copy(tgProxySecret = sec)
        haptics.tick()
        statusLine = if (restart) "Перезапуск…" else "Запуск…"
        scope.launch {
            CoreController.log("[tg] локальный: " + (if (restart) "перезапуск" else "запуск") + " · порт ${effective.tgProxyPort}")
            val rc = withContext(Dispatchers.IO) {
                if (restart) TgProxy.restart(ctx, effective, sec) else TgProxy.start(ctx, effective, sec)
            }
            if (rc == 0) {
                runCatching { TgProxyService.start(ctx) }
                CoreController.log("[tg] локальный: запущен · 127.0.0.1:${TgProxy.activePort}")
                statusLine = (if (restart) "Перезапущен" else "Запущен") + " · 127.0.0.1:${TgProxy.activePort}"
            } else {
                val err = TgProxy.status.value.error.ifBlank { "код $rc" }
                CoreController.log("[tg] локальный: ошибка запуска: $err")
                statusLine = "Ошибка запуска: $err"
            }
        }
    }

    fun rotateSecret() {
        val current = vm.cfg.value.settings
        val next = TgProxy.rotateSecret { value ->
            vm.updateSettings { it.copy(tgProxySecret = value) }
        }
        haptics.tick()
        CoreController.log("[tg] локальный: секрет обновлён")
        if (!current.tgProxyEnabled) {
            statusLine = "Секрет обновлён"
            return
        }
        statusLine = "Применение нового секрета…"
        scope.launch {
            val effective = current.copy(tgProxySecret = next)
            val rc = withContext(Dispatchers.IO) { TgProxy.restart(ctx, effective, next) }
            if (rc == 0) {
                runCatching { TgProxyService.sync(ctx) }
                statusLine = "Секрет обновлён · ${TgProxy.activePort}"
            } else {
                statusLine = "Ошибка применения: ${TgProxy.status.value.error.ifBlank { "код $rc" }}"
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
            CoreController.log("[tg] локальный: остановлен")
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
                CoreController.log("[tg] локальный: настройки применены · 127.0.0.1:${TgProxy.activePort}")
                statusLine = "Настройки применены · 127.0.0.1:${TgProxy.activePort}"
            } else {
                val err = TgProxy.status.value.error.ifBlank { "код $rc" }
                CoreController.log("[tg] локальный: ошибка применения настроек: $err")
                statusLine = "Ошибка применения: $err"
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Локальный Telegram-прокси", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "$displayHost:$displayPort · " +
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
            if (TgProxySecret.valid(secret)) {
                Text(
                    link,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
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
                        text = if (statsOpen) "Скрыть" else "Статистика",
                        onClick = {
                            haptics.tick()
                            statsOpen = !statsOpen
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (statsOpen) {
                TgStatsPanel(samples = statsSamples, raw = statsRaw, running = running)
                if (diagnosticsText.isNotBlank()) {
                    Text(
                        diagnosticsText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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
            TgSettingsAccordion(
                s = s,
                displayPort = displayPort,
                expanded = settingsExpanded,
                onToggle = { settingsExpanded = !settingsExpanded },
                onApply = { transform -> scheduleApply(transform) },
                onTick = { haptics.tick() },
                onRotateSecret = { rotateSecret() },
            )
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
