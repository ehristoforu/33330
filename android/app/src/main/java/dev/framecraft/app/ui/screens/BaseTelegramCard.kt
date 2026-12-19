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
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.base.TgProxyBackground
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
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
    val running = s.tgProxyEnabled && (status.running || TgProxy.running)
    val limited = TgProxyBackground.isRestricted(ctx)

    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Telegram-сервис", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "127.0.0.1:${if (status.port > 0) status.port else s.tgProxyPort} · " +
                        when {
                            !s.tgProxyEnabled -> "выключен"
                            running -> "работает в фоне"
                            else -> "запуск…"
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = s.tgProxyEnabled,
                enabled = TgProxy.available,
                onCheckedChange = { on ->
                    haptics.tick()
                    vm.updateSettings { it.copy(tgProxyEnabled = on) }
                    if (on) {
                        TgProxy.ensureSecret(s) { v -> vm.updateSettings { it.copy(tgProxySecret = v) } }
                        TgProxyService.start(ctx)
                        statusLine = "Запуск фонового сервиса…"
                    } else {
                        TgProxyService.stop(ctx)
                        statusLine = "Остановлен"
                        stats = ""
                    }
                },
            )
        }
        if (!TgProxy.available) {
            Text(
                "Модуль Telegram-сервиса недоступен",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (s.tgProxyEnabled) {
            val secret = s.tgProxySecret
            if (secret.length == 32) {
                val link = TgProxy.link(s.tgProxyPort, secret)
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
                        text = "Статистика",
                        onClick = {
                            scope.launch {
                                stats = withContext(Dispatchers.IO) { runCatching { TgProxy.stats() }.getOrDefault("") }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    AppSecondaryButton(
                        text = "Перезапуск",
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { TgProxyService.restart(ctx) }
                                statusLine = "Перезапуск…"
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (stats.isNotBlank()) {
                Text(stats, style = MaterialTheme.typography.labelSmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            if (status.message.isNotBlank() && (!running || status.message.contains("Ошибка"))) {
                Text(status.message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 2)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Cloudflare / Flowseal Anycast", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Switch(
                    checked = s.tgProxyCf,
                    enabled = !running,
                    onCheckedChange = { v ->
                        vm.updateSettings { it.copy(tgProxyCf = v) }
                        if (TgProxy.running) TgProxyService.restart(ctx)
                    },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Порт 80 (HTTP)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Switch(
                    checked = s.tgProxyPort80,
                    enabled = !running,
                    onCheckedChange = { v ->
                        vm.updateSettings { it.copy(tgProxyPort80 = v) }
                        if (TgProxy.running) TgProxyService.restart(ctx)
                    },
                )
            }
            if (limited) {
                BackgroundAccessBanner()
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
        if (statusLine.isNotBlank()) {
            Text(statusLine, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (status.restarts > 0 && running) {
            Text("Автовосстановлений: ${status.restarts}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
