package dev.framecraft.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BaseTelegramCard(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val s = cfg.settings
    val haptics = rememberHaptics(s.hapticsEnabled)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(TgProxy.running) }
    var status by remember { mutableStateOf("") }
    var stats by remember { mutableStateOf("") }
    var showAdvanced by remember { mutableStateOf(false) }

    DisposableEffect(running, core.running, core.connected) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runCatching { TgProxy.onNetworkChanged() }
            }

            override fun onLost(network: Network) {
                runCatching { TgProxy.onNetworkChanged() }
            }
        }
        val registered = running && !core.running && !core.connected && cm != null &&
            runCatching {
                cm?.registerDefaultNetworkCallback(callback)
                true
            }.getOrDefault(false)
        onDispose {
            if (registered) runCatching { cm?.unregisterNetworkCallback(callback) }
        }
    }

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
                Text("Локальный MTProto-прокси", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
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
            val err = runCatching { dev.framecraft.app.base.MirrlyEngine.lastStartError() }.getOrNull().orEmpty()
            Text(
                "Движок mirrlyengine недоступен${if (err.isNotBlank()) ": $err" else ""}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (running) {
            val secret = s.tgProxySecret.ifBlank { "—" }
            val link = TgProxy.link(s.tgProxyPort, secret)
            Text(link, style = MaterialTheme.typography.labelSmall, maxLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppPrimaryButton(
                    text = "Ссылка",
                    onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("FrameCraft TG", link))
                        status = "ссылка скопирована"
                        haptics.confirm()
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
                Text("Cloudflare / Flowseal Anycast", style = MaterialTheme.typography.bodyMedium)
                HintText(
                    "Вкл — CF Worker или Flowseal Anycast; выкл — прямое WS к DC",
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
                HintText(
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
        AppSecondaryButton(
            text = if (showAdvanced) "Скрыть параметры" else "Дополнительные параметры",
            onClick = { showAdvanced = !showAdvanced },
            modifier = Modifier.fillMaxWidth(),
        )
        if (showAdvanced) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("DPI-маскировка", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            TgSwitch("TLS-обёртка", "WSS вместо WS", s.tgProxyTls, !running) { v ->
                vm.updateSettings { it.copy(tgProxyTls = v) }
            }
            TgSwitch("Split ClientHello", "Режет TLS hello на части против DPI", s.tgProxySplit, !running) { v ->
                vm.updateSettings { it.copy(tgProxySplit = v) }
            }
            TgSwitch("Мусор в записях", "Случайный padding TLS-записей", s.tgProxyPadding, !running) { v ->
                vm.updateSettings { it.copy(tgProxyPadding = v) }
            }
            TgSwitch("Split всех доменов", "Сегментация для любых SNI, не только Telegram", s.tgProxySplitAll, !running) { v ->
                vm.updateSettings { it.copy(tgProxySplitAll = v) }
            }
            TgSwitch("Flowseal per-DC", "Резервные Anycast-домены по DC", s.tgProxyFlowseal, !running) { v ->
                vm.updateSettings { it.copy(tgProxyFlowseal = v) }
            }
            TgSwitch("TCP NoDelay", "Отключить алгоритм Нагла", s.tgProxyTcpNoDelay, !running) { v ->
                vm.updateSettings { it.copy(tgProxyTcpNoDelay = v) }
            }
            TgSwitch("Безопасное медиа", "Аккуратный handshake для звонков и медиа", s.tgProxySafeMedia, !running) { v ->
                vm.updateSettings { it.copy(tgProxySafeMedia = v) }
            }
            TgSwitch("CDN-полоса", "Разносить медиа по CDN-маршрутам", s.tgProxyCdnStripe, !running) { v ->
                vm.updateSettings { it.copy(tgProxyCdnStripe = v) }
            }
            TgSwitch("Энергосбережение", "Троттлинг дозвонов при слабой сети", s.tgProxyPowerSave, !running) { v ->
                vm.updateSettings { it.copy(tgProxyPowerSave = v) }
            }
            Text("Медиа-шлюз", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(0 to "Авто", 1 to "Flowseal 220", 2 to "Passthrough").forEach { (id, label) ->
                    ProtocolChip(label, s.tgProxyMediaGateway == id, enabled = !running, modifier = Modifier.weight(1f)) {
                        haptics.tick()
                        vm.updateSettings { it.copy(tgProxyMediaGateway = id) }
                    }
                }
            }
            Text("Профиль TLS-отпечатка", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf("auto", "chrome155", "firefox", "safari").forEach { fp ->
                    ProtocolChip(fp, s.tgProxyFingerprint == fp, enabled = !running, modifier = Modifier.weight(1f)) {
                        haptics.tick()
                        vm.updateSettings { it.copy(tgProxyFingerprint = fp) }
                    }
                }
            }
            OutlinedTextField(
                value = s.tgProxyBufferKb.toString(),
                onValueChange = { v ->
                    val kb = v.filter { it.isDigit() }.toIntOrNull() ?: return@OutlinedTextField
                    if (kb in 64..2048) vm.updateSettings { it.copy(tgProxyBufferKb = kb) }
                },
                enabled = !running,
                label = { Text("Буфер сокета, КБ (64–2048)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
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
    }
}

@Composable
private fun TgSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            HintText(subtitle, maxLines = 2)
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}
