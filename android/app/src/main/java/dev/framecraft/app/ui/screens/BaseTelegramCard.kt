package dev.framecraft.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BaseTelegramCard(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val s = cfg.settings
    val haptics = rememberHaptics(s.hapticsEnabled)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(TgProxy.running) }
    var status by remember { mutableStateOf("") }
    var stats by remember { mutableStateOf("") }

    fun toggle(on: Boolean) {
        haptics.tick()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                if (on) {
                    val secret = TgProxy.ensureSecret(s) { v ->
                        vm.updateSettings { it.copy(tgProxySecret = v) }
                    }
                    val rc = TgProxy.start(ctx, s, secret)
                    "запуск: код $rc"
                } else {
                    val rc = TgProxy.stop()
                    "останов: код $rc"
                }
            }
            running = TgProxy.running
            status = res
            vm.updateSettings { it.copy(tgProxyEnabled = running) }
            if (running) stats = runCatching { TgProxy.stats() }.getOrDefault("")
        }
    }

    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Telegram WS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Локальный MTProto-прокси", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "127.0.0.1:${s.tgProxyPort} · ${if (running) "запущен" else "остановлен"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = running,
                enabled = TgProxy.available,
                onCheckedChange = ::toggle,
            )
        }
        if (!TgProxy.available) {
            Text(
                "libtgwsproxy.so недоступна для этого ABI",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (running) {
            val secret = s.tgProxySecret.ifBlank { "—" }
            val link = TgProxy.link(s.tgProxyPort, secret)
            Text(link, style = MaterialTheme.typography.labelSmall, maxLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("FrameCraft TG", link))
                    status = "ссылка скопирована"
                    haptics.confirm()
                }) { Text("Ссылка") }
                Button(onClick = {
                    scope.launch {
                        stats = withContext(Dispatchers.IO) { runCatching { TgProxy.stats() }.getOrDefault("") }
                    }
                }) { Text("Статистика") }
            }
            if (stats.isNotBlank()) {
                Text(stats, style = MaterialTheme.typography.labelSmall, maxLines = 4)
            }
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Cloudflare fallback", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Прокси через CF и порт 80, если прямое WS не проходит",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = s.tgProxyCf,
                enabled = !running,
                onCheckedChange = { v -> vm.updateSettings { it.copy(tgProxyCf = v) } },
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Порт 80 (HTTP)", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Рекомендуется при блокировке TLS-соединений",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = s.tgProxyPort80,
                enabled = !running,
                onCheckedChange = { v -> vm.updateSettings { it.copy(tgProxyPort80 = v) } },
            )
        }
        OutlinedTextField(
            value = s.tgProxyWorkers,
            onValueChange = { v -> vm.updateSettings { it.copy(tgProxyWorkers = v) } },
            enabled = !running,
            label = { Text("Свои Worker-домены (через запятую)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = s.tgProxyCfDomain,
            onValueChange = { v -> vm.updateSettings { it.copy(tgProxyCfDomain = v) } },
            enabled = !running,
            label = { Text("Свой домен Cloudflare") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = s.tgProxyPort.toString(),
            onValueChange = { v ->
                val port = v.filter { it.isDigit() }.toIntOrNull() ?: return@OutlinedTextField
                if (port in 1024..65535) vm.updateSettings { it.copy(tgProxyPort = port) }
            },
            enabled = !running,
            label = { Text("Порт") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
    }
}
