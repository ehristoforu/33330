package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun TgSettingsEngineSection(
    s: AppSettings,
    onApply: ((AppSettings) -> AppSettings) -> Unit,
    onTick: () -> Unit,
    onRotateSecret: () -> Unit,
) {
    var socksUser by remember(s.tgProxySocksUser) { mutableStateOf(s.tgProxySocksUser) }
    var socksPass by remember(s.tgProxySocksPass) { mutableStateOf(s.tgProxySocksPass) }

    TgGroupLabel("TLS и транспорт")
    TgSwitchRow("Split ClientHello", "Разделение стартового пакета TLS", s.tgProxySplit) { v ->
        onApply { it.copy(tgProxySplit = v) }
    }
    TgSwitchRow("Мусор в записях", "Случайное заполнение записей TLS", s.tgProxyPadding) { v ->
        onApply { it.copy(tgProxyPadding = v) }
    }
    TgSwitchRow("Split всех доменов", "Разделение для любых доменов, не только Telegram", s.tgProxySplitAll) { v ->
        onApply { it.copy(tgProxySplitAll = v) }
    }
    TgSwitchRow("Flowseal per-DC", "Резервные Anycast-домены по DC", s.tgProxyFlowseal) { v ->
        onApply { it.copy(tgProxyFlowseal = v) }
    }
    TgSwitchRow("TCP NoDelay", "Отключить алгоритм Нагла", s.tgProxyTcpNoDelay) { v ->
        onApply { it.copy(tgProxyTcpNoDelay = v) }
    }
    Text("Режим разделения TLS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf("auto" to "Авто", "multisplit" to "MultiSplit", "sni_mid" to "SNI Mid").forEach { (id, label) ->
            ProtocolChip(label, s.tgProxySplitMode == id, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxySplitMode = id) }
            }
        }
    }
    TgNumberField("Задержка split, мс (0–50)", s.tgProxySplitDelayMs, 0..50, allowZero = true) { v ->
        onApply { it.copy(tgProxySplitDelayMs = v) }
    }
    TgSwitchRow("Фрагментация записей", "Дробить TLS-записи при разделении", s.tgProxyRecordFragment) { v ->
        onApply { it.copy(tgProxyRecordFragment = v) }
    }
    Text("Профиль TLS-отпечатка", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    listOf("auto", "chrome", "chrome155", "firefox", "safari", "ios", "android", "randomized").chunked(4).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            row.forEach { fp ->
                ProtocolChip(fp, s.tgProxyFingerprint == fp, modifier = Modifier.weight(1f)) {
                    onTick()
                    onApply { it.copy(tgProxyFingerprint = fp) }
                }
            }
        }
    }
    TgNumberField("MSS, байт (0 — авто)", s.tgProxyTcpMss, 500..1460, allowZero = true) { v ->
        onApply { it.copy(tgProxyTcpMss = v) }
    }
    TgNumberField("Пул соединений (1–16)", s.tgProxyPoolSize, 1..16) { v ->
        onApply { it.copy(tgProxyPoolSize = v) }
    }
    TgNumberField("Резерв на слот (1–4)", s.tgProxyStandby, 1..4) { v ->
        onApply { it.copy(tgProxyStandby = v) }
    }
    TgNumberField("Буфер сокета, КБ (32–2048)", s.tgProxyBufferKb, 32..2048) { v ->
        onApply { it.copy(tgProxyBufferKb = v) }
    }
    TgNumberField("Возраст пула, с (0 — авто)", s.tgProxyZombieAgeSec, 15..600, allowZero = true) { v ->
        onApply { it.copy(tgProxyZombieAgeSec = v) }
    }
    TgNumberField("Keep-alive WS, с (0 — авто)", s.tgProxyKeepAliveSec, 15..120, allowZero = true) { v ->
        onApply { it.copy(tgProxyKeepAliveSec = v) }
    }
    TgNumberField("Задержка Happy Eyeballs, мс (100–1000)", s.tgProxyHappyEyeballsMs, 100..1000) { v ->
        onApply { it.copy(tgProxyHappyEyeballsMs = v) }
    }
    Text("Семейство адресов", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf("auto" to "Авто", "ipv4_only" to "IPv4", "ipv6_first" to "IPv6-first").forEach { (id, label) ->
            ProtocolChip(label, s.tgProxyIpFamily == id, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxyIpFamily = id) }
            }
        }
    }

    TgGroupLabel("Медиа и энергия")
    TgSwitchRow("Совместимость медиа", "Плавный handshake для звонков и медиа", s.tgProxySafeMedia) { v ->
        onApply { it.copy(tgProxySafeMedia = v) }
    }
    TgSwitchRow("CDN-полоса", "Разносить медиа по CDN-маршрутам", s.tgProxyCdnStripe) { v ->
        onApply { it.copy(tgProxyCdnStripe = v) }
    }
    TgSwitchRow("Энергосбережение", "Троттлинг дозвонов при слабой сети", s.tgProxyPowerSave) { v ->
        onApply { it.copy(tgProxyPowerSave = v) }
    }
    Text("Медиа-шлюз", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(0 to "Авто", 1 to "Flowseal 220", 2 to "Passthrough").forEach { (id, label) ->
            ProtocolChip(label, s.tgProxyMediaGateway == id, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxyMediaGateway = id) }
            }
        }
    }
    Text("Фоновая QoS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf("auto" to "Авто", "off" to "Выкл", "moderate" to "Средняя", "severe" to "Сильная").forEach { (id, label) ->
            ProtocolChip(label, s.tgProxyBatteryQos == id, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxyBatteryQos = id) }
            }
        }
    }
    TgSwitchRow("Оптимистичный SOCKS5", "Быстрый ответ до установления соединения", s.tgProxySocksOptimistic) { v ->
        onApply { it.copy(tgProxySocksOptimistic = v) }
    }
    Text("Канал SOCKS5", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(-1 to "Авто", 1 to "Anycast", 0 to "Worker").forEach { (id, label) ->
            ProtocolChip(label, s.tgProxyUplinkMode == id, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxyUplinkMode = id) }
            }
        }
    }
    OutlinedTextField(
        value = socksUser,
        onValueChange = { v ->
            val clean = v.trim().take(128)
            socksUser = clean
            onApply { it.copy(tgProxySocksUser = clean) }
        },
        label = { Text("Логин SOCKS5") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
    OutlinedTextField(
        value = socksPass,
        onValueChange = { v ->
            val clean = v.trim().take(128)
            socksPass = clean
            onApply { it.copy(tgProxySocksPass = clean) }
        },
        label = { Text("Пароль SOCKS5") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )

    TgGroupLabel("Сервис")
    TgSwitchRow("Запуск вместе с соединением", "Запускать и останавливать сервис вместе с подключением", s.tgProxySyncVpn) { v ->
        onApply { it.copy(tgProxySyncVpn = v) }
    }
    TgSwitchRow("Автозапуск", "Запускать при открытии приложения и после перезагрузки", s.tgProxyAutoStart) { v ->
        onApply { it.copy(tgProxyAutoStart = v) }
    }
    TgSwitchRow("Остановка по простою", "Выключаться после 15 минут без соединений при погашенном экране", s.tgProxyAutoStop) { v ->
        onApply { it.copy(tgProxyAutoStop = v) }
    }
    TgSwitchRow("Подробные логи", "Записывать диагностику движка в журнал", s.tgProxyVerbose) { v ->
        onApply { it.copy(tgProxyVerbose = v) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        ProtocolChip("Новый секрет", false, modifier = Modifier.weight(1f)) {
            onTick()
            onRotateSecret()
        }
    }
}
