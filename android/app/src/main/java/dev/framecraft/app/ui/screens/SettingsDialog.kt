package dev.framecraft.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import dev.framecraft.app.ui.theme.AppShapes
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.BuildConfig
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.ui.components.FrameCraftMark
import dev.framecraft.app.ui.components.BlurBehindWindow
import dev.framecraft.app.ui.components.dialogEnter
import dev.framecraft.app.ui.components.glassPanelColor
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.LocalShowHints
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
fun SettingsDialog(
    vm: AppViewModel,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val s = cfg.settings
    val active = cfg.profiles.firstOrNull { it.id == cfg.activeId && it.compatibleWithMode(cfg.settings.netMode) }
        ?: cfg.profiles.firstOrNull { it.compatibleWithMode(cfg.settings.netMode) }
    val vkOk = s.vkAccountToken.isNotBlank() || active?.vkAccessToken?.isNotBlank() == true
    val maxOk = s.maxAccountToken.isNotBlank() || active?.maxToken?.isNotBlank() == true
    val categories = listOf("Общие", "Сеть", "TG", "Аккаунты", "Инфо")
    val effectiveTheme = if (s.theme == "system") {
        if (isSystemInDarkTheme()) "dark" else "light"
    } else {
        s.theme
    }
    var confirmReset by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BlurBehindWindow()
        Surface(
            modifier = Modifier.dialogEnter().fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            shape = AppShapes.all(16.dp),
            color = glassPanelColor(MaterialTheme.colorScheme.surfaceContainerHigh),
            tonalElevation = 0.dp,
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Настройки", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Закрыть") }
                }
                Spacer(Modifier.height(6.dp))
                var category by remember { mutableStateOf(0) }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    categories.forEachIndexed { i, label ->
                        ProtocolChip(label, category == i, modifier = Modifier.weight(1f)) { category = i }
                    }
                }
                Spacer(Modifier.height(10.dp))

                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (category == 0) {
                        SettingsSection("Обновления")
                        UpdateSection()
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        SettingsSection("Оформление")
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("light" to "Светлая", "dark" to "Тёмная").forEach { (k, label) ->
                                ProtocolChip(label, effectiveTheme == k, modifier = Modifier.weight(1f)) { vm.setTheme(k) }
                            }
                        }
                        SettingSwitchRow(
                            title = "Виброотклик",
                            subtitle = "Короткая вибрация на нажатия",
                            checked = s.hapticsEnabled,
                            onCheckedChange = { vm.setHaptics(it) },
                        )
                        SettingsAppearanceExtra(vm, s)
                        SettingsSection("Интерфейс")
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ProtocolChip("Обычный", s.interfaceRole == "user", modifier = Modifier.weight(1f)) {
                                vm.updateSettings { it.copy(interfaceRole = "user") }
                            }
                            ProtocolChip("Расширенный", s.interfaceRole != "user", modifier = Modifier.weight(1f)) {
                                vm.updateSettings { it.copy(interfaceRole = "admin") }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        SettingsSection("Резервная копия")
                        HintText("Настройки, профили, подписки и мосты через буфер обмена.")
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val raw = vm.exportSettingsBackup()
                                    cm?.setPrimaryClip(ClipData.newPlainText("framecraft_backup", raw))
                                    vm.notify("Резервная копия скопирована")
                                },
                                shape = AppShapes.all(12.dp),
                                modifier = Modifier.weight(1f).height(44.dp),
                            ) { Text("Экспорт", fontWeight = FontWeight.SemiBold) }
                            OutlinedButton(
                                onClick = {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val raw = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                                    vm.notify(vm.importSettingsBackup(raw))
                                },
                                shape = AppShapes.all(12.dp),
                                modifier = Modifier.weight(1f).height(44.dp),
                            ) { Text("Импорт", fontWeight = FontWeight.SemiBold) }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        SettingsSection("Сброс")
                        OutlinedButton(
                            onClick = { confirmReset = true },
                            shape = AppShapes.all(12.dp),
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                        ) { Text("Сбросить настройки", fontWeight = FontWeight.SemiBold) }
                        HintText("Профили, серверы и входы в аккаунты сохранятся.")
                    }
                    if (category == 1) {
                        SettingSwitchRow(
                            title = "Отключать IPv6",
                            subtitle = "Исключить IPv6 в соединении",
                            checked = s.blockIPv6,
                            onCheckedChange = { v -> vm.updateSettings { it.copy(blockIPv6 = v) } },
                        )
                        SettingSwitchRow(
                            title = "Защита при обрыве",
                            subtitle = "Останавливать доступ при обрыве соединения",
                            checked = s.killSwitch,
                            onCheckedChange = { v ->
                                vm.updateSettings { it.copy(killSwitch = v) }
                                if (!v) {
                                    runCatching {
                                        ctx.startService(
                                            Intent(ctx, dev.framecraft.app.tunnel.FrameCraftVpnService::class.java)
                                                .setAction(dev.framecraft.app.tunnel.FrameCraftVpnService.ACTION_UNBLOCK),
                                        )
                                    }
                                }
                            },
                        )
                        SettingSwitchRow(
                            title = "Держать соединение",
                            subtitle = "Переподключаться при обрыве и смене сети",
                            checked = s.keepConnected,
                            onCheckedChange = { v -> vm.updateSettings { it.copy(keepConnected = v) } },
                        )
                        SettingSwitchRow(
                            title = "Удерживать в фоне",
                            subtitle = "Приоритет сети, пока экран включён",
                            checked = s.wakeLockEnabled || s.wifiLockEnabled,
                            onCheckedChange = { v ->
                                vm.updateSettings { it.copy(wakeLockEnabled = v, wifiLockEnabled = v) }
                            },
                        )
                        SettingSwitchRow(
                            title = "Автозапуск при загрузке",
                            subtitle = "Подключаться после перезагрузки",
                            checked = s.autoConnect,
                            onCheckedChange = { v -> vm.updateSettings { it.copy(autoConnect = v) } },
                        )
                        SettingSwitchRow(
                            title = "Проверка сети после подключения",
                            subtitle = "Проверка доступности и скорости",
                            checked = s.probeEnabled,
                            onCheckedChange = { v ->
                                vm.updateSettings { it.copy(probeEnabled = v, autoProbeAfterConnect = v) }
                            },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        SettingsSection("Скорость DNS-туннеля")
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("balanced" to "Обычный", "fast" to "Быстрый", "turbo" to "Максимум").forEach { (k, label) ->
                                ProtocolChip(label, s.dnsSpeedMode == k, modifier = Modifier.weight(1f)) {
                                    vm.updateSettings { it.copy(dnsSpeedMode = k) }
                                }
                            }
                        }
                        HintText(
                            when (s.dnsSpeedMode) {
                                "fast" -> "Повышенная параллельность запросов."
                                "turbo" -> "Максимальная производительность, выше нагрузка на сеть."
                                else -> "Сбалансированные параметры."
                            },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        SettingsSection("Уровень логов")
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("info" to "Info", "debug" to "Debug").forEach { (k, label) ->
                                ProtocolChip(label, s.logLevel == k, modifier = Modifier.weight(1f)) { vm.setLogLevel(k) }
                            }
                        }
                        SettingsNetworkExtra(vm, s)
                    }
                    if (category == 2) {
                        BackgroundAccessSection()
                        HintText("Фоновый сервис восстанавливается после сна, смены сети и обновления. Режим TG работает параллельно с активным соединением.")
                    }
                    if (category == 3) {
                        SettingsSection("Аккаунты (VK / MAX)")
                        HintText("Токены хранятся в Android Keystore.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            AccountButton(if (vkOk) "VK: обновить" else "Войти в VK", Modifier.weight(1f), onVkLogin)
                            if (vkOk) {
                                AccountButton("Выйти", Modifier.height(44.dp)) { vm.clearAuthToken("vk") }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            AccountButton(if (maxOk) "MAX: обновить" else "Войти в MAX", Modifier.weight(1f), onMaxLogin)
                            if (maxOk) {
                                AccountButton("Выйти", Modifier.height(44.dp)) { vm.clearAuthToken("max") }
                            }
                        }
                    }
                    if (category == 4) {
                        SettingsSection("О сервисе")
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            FrameCraftMark(size = 32.dp)
                            Text("FrameCraft v${BuildConfig.VERSION_NAME} · AGPL-3.0-or-later", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = {
                                val report = "FrameCraft v${BuildConfig.VERSION_NAME}\nAndroid API ${Build.VERSION.SDK_INT}\n" +
                                    "ABI: ${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"}\n" +
                                    "Device: ${Build.MANUFACTURER} ${Build.MODEL}"
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("FrameCraft System Report", report))
                                Toast.makeText(ctx, "Системный отчёт скопирован", Toast.LENGTH_SHORT).show()
                            },
                            shape = AppShapes.all(12.dp),
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                        ) { Text("Скопировать системный отчёт") }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = AppShapes.all(12.dp),
                ) { Text("Готово", fontWeight = FontWeight.Medium) }
            }
        }
    }
    if (confirmReset) {
        ResetSettingsDialog(
            onCancel = { confirmReset = false },
            onConfirm = {
                confirmReset = false
                vm.resetSettingsToDefaults()
                onDismiss()
            },
        )
    }
}
