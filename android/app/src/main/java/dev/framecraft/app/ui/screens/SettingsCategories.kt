package dev.framecraft.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.BuildConfig
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.FrameCraftMark

@Composable
internal fun GeneralSettingsCategory(
    vm: AppViewModel,
    s: AppSettings,
    effectiveTheme: String,
    onRequestReset: () -> Unit,
) {
    val ctx = LocalContext.current
    SettingsCard("Обновления") {
        UpdateSection()
    }
    SettingsCard("Оформление") {
        SettingChoiceRow(
            title = "Тема",
            options = listOf("light" to "Светлая", "dark" to "Тёмная"),
            selected = effectiveTheme,
            onSelect = { vm.setTheme(it) },
        )
        SettingDivider()
        SettingSwitchRow(
            title = "Виброотклик",
            subtitle = "Отклик на нажатия и переключатели",
            checked = s.hapticsEnabled,
            onCheckedChange = { vm.setHaptics(it) },
        )
        SettingSwitchRow(
            title = "Подсказки",
            subtitle = "Пояснения к параметрам",
            checked = s.showHints,
            onCheckedChange = { v -> vm.updateSettings { it.copy(showHints = v) } },
        )
    }
    SettingsCard("Интерфейс") {
        SettingChoiceRow(
            title = "Набор экранов",
            subtitle = "Расширенный показывает серверы и профили",
            options = listOf("user" to "Обычный", "admin" to "Расширенный"),
            selected = if (s.interfaceRole == "user") "user" else "admin",
            onSelect = { role -> vm.updateSettings { it.copy(interfaceRole = role) } },
        )
    }
    SettingsCard("Резервная копия") {
        Text(
            "Настройки, профили и мосты через буфер обмена",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = "Экспорт",
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val raw = vm.exportSettingsBackup()
                    cm?.setPrimaryClip(ClipData.newPlainText("framecraft_backup", raw))
                    vm.notify("Резервная копия скопирована")
                },
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Импорт",
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val raw = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                    vm.notify(vm.importSettingsBackup(raw))
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
    SettingsCard("Сброс") {
        Text(
            "Профили, серверы и аккаунты сохранятся",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AppSecondaryButton(
            text = "Сбросить настройки",
            onClick = onRequestReset,
            toneError = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun NetworkSettingsCategory(vm: AppViewModel, s: AppSettings) {
    val ctx = LocalContext.current
    SettingsCard("Соединение") {
        SettingSwitchRow(
            title = "Отключать IPv6",
            subtitle = "Не использовать IPv6 в туннеле",
            checked = s.blockIPv6,
            onCheckedChange = { v -> vm.updateSettings { it.copy(blockIPv6 = v) } },
        )
        SettingDivider()
        SettingSwitchRow(
            title = "Защита при обрыве",
            subtitle = "Блокировать сеть при обрыве соединения",
            checked = s.killSwitch,
            onCheckedChange = { v ->
                vm.updateSettings { it.copy(killSwitch = v) }
                if (!v) {
                    runCatching {
                        ctx.startService(
                            android.content.Intent(ctx, dev.framecraft.app.tunnel.FrameCraftVpnService::class.java)
                                .setAction(dev.framecraft.app.tunnel.FrameCraftVpnService.ACTION_UNBLOCK),
                        )
                    }
                }
            },
        )
        SettingDivider()
        SettingSwitchRow(
            title = "Держать соединение",
            subtitle = "Переподключаться при сбое и смене сети",
            checked = s.keepConnected,
            onCheckedChange = { v -> vm.updateSettings { it.copy(keepConnected = v) } },
        )
        SettingDivider()
        SettingSwitchRow(
            title = "Удерживать в фоне",
            subtitle = "Не отпускать блокировку во время работы",
            checked = s.wakeLockEnabled || s.wifiLockEnabled,
            onCheckedChange = { v -> vm.updateSettings { it.copy(wakeLockEnabled = v, wifiLockEnabled = v) } },
        )
        SettingDivider()
        SettingSwitchRow(
            title = "Автозапуск при загрузке",
            subtitle = "Подключаться после перезагрузки",
            checked = s.autoConnect,
            onCheckedChange = { v -> vm.updateSettings { it.copy(autoConnect = v) } },
        )
        SettingDivider()
        SettingSwitchRow(
            title = "Проверка сети после подключения",
            subtitle = "IP, задержка и скорость сразу после старта",
            checked = s.probeEnabled,
            onCheckedChange = { v -> vm.updateSettings { it.copy(probeEnabled = v, autoProbeAfterConnect = v) } },
        )
    }
    SettingsCard("DNS-туннель") {
        SettingChoiceRow(
            title = "Скорость DNS",
            subtitle = "Влияет на скорость разрешения имён",
            options = listOf("balanced" to "Обычный", "fast" to "Быстрый", "turbo" to "Максимум"),
            selected = s.dnsSpeedMode,
            onSelect = { k -> vm.updateSettings { it.copy(dnsSpeedMode = k) } },
        )
    }
    SettingsCard("Журнал и запуск") {
        SettingChoiceRow(
            title = "Уровень логов",
            subtitle = "Debug пишет подробный журнал",
            options = listOf("info" to "Info", "debug" to "Debug"),
            selected = s.logLevel,
            onSelect = { vm.setLogLevel(it) },
        )
        SettingDivider()
        SettingSwitchRow(
            title = "Этапы подключения",
            subtitle = "Показывать шаги запуска",
            checked = s.connectionPipelineEnabled,
            onCheckedChange = { v -> vm.updateSettings { it.copy(connectionPipelineEnabled = v) } },
        )
    }
    SettingsCard("Таймеры") {
        SettingChoiceRow(
            title = "Keepalive, секунд",
            options = listOf(
                "0" to "Выкл", "10" to "10", "30" to "30", "60" to "60",
            ),
            selected = s.keepAliveSeconds.toString(),
            onSelect = { v -> vm.updateSettings { it.copy(keepAliveSeconds = v.toIntOrNull() ?: 0) } },
        )
        SettingDivider()
        SettingChoiceRow(
            title = "Максимальная пауза переподключения",
            subtitle = "Секунд",
            options = listOf(15, 30, 60, 120).map { it.toString() to it.toString() },
            selected = s.reconnectMaxBackoffSeconds.toString(),
            onSelect = { v -> vm.updateSettings { it.copy(reconnectMaxBackoffSeconds = v.toIntOrNull() ?: 30) } },
        )
    }
}

@Composable
internal fun TgSettingsCategory() {
    SettingsCard {
        BackgroundAccessSection()
        Text(
            "Сервис восстанавливается после сна и смены сети. TG работает вместе с основным соединением.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun AccountsSettingsCategory(
    vm: AppViewModel,
    vkOk: Boolean,
    maxOk: Boolean,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
) {
    SettingsCard("Аккаунты") {
        Text(
            "Токены хранятся в Android Keystore",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AccountRow("VK", vkOk, onVkLogin) { vm.clearAuthToken("vk") }
        SettingDivider()
        AccountRow("MAX", maxOk, onMaxLogin) { vm.clearAuthToken("max") }
    }
}

@Composable
private fun AccountRow(label: String, connected: Boolean, onLogin: () -> Unit, onLogout: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                if (connected) "Подключён" else "Не подключён",
                style = MaterialTheme.typography.bodySmall,
                color = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = if (connected) "Обновить" else "Войти",
                onClick = onLogin,
                modifier = Modifier.weight(1f),
            )
            if (connected) {
                AppSecondaryButton(
                    text = "Выйти",
                    onClick = onLogout,
                    toneError = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun InfoSettingsCategory() {
    val ctx = LocalContext.current
    SettingsCard("О приложении") {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            FrameCraftMark(size = 32.dp)
            Column {
                Text(
                    "FrameCraft v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "AGPL-3.0-or-later",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        SettingDivider()
        AppSecondaryButton(
            text = "Скопировать системный отчёт",
            onClick = {
                val report = "FrameCraft v${BuildConfig.VERSION_NAME}\nAndroid API ${Build.VERSION.SDK_INT}\n" +
                    "ABI: ${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"}\n" +
                    "Device: ${Build.MANUFACTURER} ${Build.MODEL}"
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("FrameCraft System Report", report))
                Toast.makeText(ctx, "Отчёт скопирован", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth().height(44.dp),
        )
    }
}
