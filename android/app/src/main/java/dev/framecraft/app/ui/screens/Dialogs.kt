package dev.framecraft.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.BuildConfig
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.ProfileCompat
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.QrCodeDialog
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.LocalShowHints
import dev.framecraft.app.ui.components.SegmentedModeSwitch
import dev.framecraft.app.ui.components.SwitchOption
import dev.framecraft.app.ui.theme.FrameCraftColors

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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Настройки", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Закрыть")
                    }
                }
                Spacer(Modifier.height(8.dp))
                var category by remember { mutableStateOf(0) }
                val categories = listOf("Основные", "Соединение", "Аккаунты", "О сервисе")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    categories.take(2).forEachIndexed { i, label ->
                        ProtocolChip(label, category == i, modifier = Modifier.weight(1f)) { category = i }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    categories.drop(2).forEachIndexed { i, label ->
                        ProtocolChip(label, category == i + 2, modifier = Modifier.weight(1f)) { category = i + 2 }
                    }
                }
                Spacer(Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 500.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (category == 0) {
                    Text("Обновления", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    UpdateSection()

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Text("Оформление", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text("Тема оформления", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("system" to "Сист.", "light" to "Свет.", "dark" to "Тёмн.").forEach { (k, label) ->
                            ProtocolChip(label = label, selected = s.theme == k, modifier = Modifier.weight(1f)) {
                                vm.setTheme(k)
                            }
                        }
                    }

                    val supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    if (supportsDynamic) {
                        SettingSwitchRow(
                            title = "Динамические цвета",
                            subtitle = "Material You (из обоев системы)",
                            checked = s.dynamicColor,
                            onCheckedChange = { vm.setDynamicColor(it) },
                        )
                    }
                    if (!s.dynamicColor || !supportsDynamic) {
                        Text("Цветовая палитра", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            PaletteCircle("indigo", "Индиго", 0xFF4F46E5, s.palette) { vm.setPalette("indigo") }
                            PaletteCircle("forest", "Изумруд", 0xFF059669, s.palette) { vm.setPalette("forest") }
                            PaletteCircle("espresso", "Янтарь", 0xFFB45309, s.palette) { vm.setPalette("espresso") }
                            PaletteCircle("mono", "Моно", 0xFF374151, s.palette) { vm.setPalette("mono") }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Text("Интерфейс", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    SettingSwitchRow(
                        title = "Подсказки",
                        subtitle = "Расширенные описания на экранах",
                        checked = s.showHints,
                        showSubtitleAlways = true,
                        onCheckedChange = { v -> vm.updateSettings { it.copy(showHints = v) } },
                    )
                    SettingSwitchRow(
                        title = "Виброотклик",
                        subtitle = "Короткая вибрация на переключения и кнопки",
                        checked = s.hapticsEnabled,
                        onCheckedChange = { vm.setHaptics(it) },
                    )
                    Text("В режиме пользователя вкладка «Серверы» скрыта.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProtocolChip("Пользователь", s.interfaceRole == "user", modifier = Modifier.weight(1f)) {
                            vm.updateSettings { it.copy(interfaceRole = "user") }
                        }
                        ProtocolChip("Админ", s.interfaceRole != "user", modifier = Modifier.weight(1f)) {
                            vm.updateSettings { it.copy(interfaceRole = "admin") }
                        }
                    }

                    }
                    if (category == 1) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Text("Сеть и соединение", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    SettingSwitchRow(
                        title = "Логи при подключении",
                        subtitle = "Переключаться на вкладку «Логи» при старте",
                        checked = s.autoSwitchToLogs,
                        onCheckedChange = { v -> vm.updateSettings { it.copy(autoSwitchToLogs = v) } },
                    )
                    SettingSwitchRow(
                        title = "Схема подключения",
                        subtitle = "Этапы Провайдер → Канал → Auth → TUN в логах",
                        checked = s.connectionPipelineEnabled,
                        onCheckedChange = { v -> vm.updateSettings { it.copy(connectionPipelineEnabled = v) } },
                    )
                    SettingSwitchRow(
                        title = "Блокировать IPv6",
                        subtitle = "Предотвращает утечку IPv6 мимо IPv4-туннеля",
                        checked = s.blockIPv6,
                        onCheckedChange = { v -> vm.updateSettings { it.copy(blockIPv6 = v) } },
                    )
                    SettingSwitchRow(
                        title = "Kill switch",
                        subtitle = "Блокировать интернет, когда соединение выключено (по умолчанию выкл.)",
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
                    Text("Уровень логов", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("info" to "Info", "debug" to "Debug").forEach { (k, label) ->
                            ProtocolChip(label, s.logLevel == k, modifier = Modifier.weight(1f)) {
                                vm.setLogLevel(k)
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Text("Фон и удержание", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    SettingSwitchRow(
                        title = "Держать соединение",
                        subtitle = "Переподключаться при обрыве и смене сети",
                        checked = s.keepConnected,
                        onCheckedChange = { v -> vm.updateSettings { it.copy(keepConnected = v) } },
                    )
                    SettingSwitchRow(
                        title = "Не давать процессору спать",
                        subtitle = "Wakelock, чтобы keepalive не останавливался в фоне",
                        checked = s.wakeLockEnabled,
                        onCheckedChange = { v -> vm.updateSettings { it.copy(wakeLockEnabled = v) } },
                    )
                    SettingSwitchRow(
                        title = "Wi-Fi lock",
                        subtitle = "Не экономить Wi-Fi при выключенном экране",
                        checked = s.wifiLockEnabled,
                        onCheckedChange = { v -> vm.updateSettings { it.copy(wifiLockEnabled = v) } },
                    )
                    SettingSwitchRow(
                        title = "Автозапуск при загрузке",
                        subtitle = "Подключаться после перезагрузки устройства",
                        checked = s.autoConnect,
                        onCheckedChange = { v -> vm.updateSettings { it.copy(autoConnect = v) } },
                    )
                    SettingSwitchRow(
                        title = "Проверка после подключения",
                        subtitle = "Интернет, IP, страна, пинг и скорость",
                        checked = s.probeEnabled,
                        onCheckedChange = { v -> vm.updateSettings { it.copy(probeEnabled = v) } },
                    )
                    SettingSwitchRow(
                        title = "Авто-тест скорости",
                        subtitle = "Запускать проверку сразу после подключения",
                        checked = s.autoProbeAfterConnect,
                        onCheckedChange = { v -> vm.updateSettings { it.copy(autoProbeAfterConnect = v) } },
                    )
                    SettingSwitchRow(
                        title = "Авто-выбор лучшего профиля",
                        subtitle = "По минимальному пингу перед подключением",
                        checked = s.autoPickBestProfile,
                        onCheckedChange = { v -> vm.updateSettings { it.copy(autoPickBestProfile = v) } },
                    )
                    Text("Максимальная пауза переподключения", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10, 30, 60, 120).forEach { sec ->
                            ProtocolChip("${sec}с", s.reconnectMaxBackoffSeconds == sec, modifier = Modifier.weight(1f)) {
                                vm.updateSettings { it.copy(reconnectMaxBackoffSeconds = sec) }
                            }
                        }
                    }
                    val pm = ctx.getSystemService(PowerManager::class.java)
                    val exempt = pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                ctx.startActivity(
                                    Intent(
                                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        Uri.parse("package:${ctx.packageName}"),
                                    ),
                                )
                            }.onFailure {
                                runCatching {
                                    ctx.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                    ) {
                        Text(if (exempt) "Батарея: ограничений нет" else "Разрешить работу в фоне", fontWeight = FontWeight.SemiBold)
                    }

                    }
                    if (category == 2) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Text("Аккаунты (VK / MAX)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    HintText("Токены шифруются Android Keystore и подставляются в профили автоматически.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = onVkLogin, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).height(46.dp)) {
                            Text(if (vkOk) "VK: обнов." else "Войти в VK", maxLines = 1, fontWeight = FontWeight.SemiBold)
                        }
                        if (vkOk) {
                            OutlinedButton(onClick = { vm.clearAuthToken("vk") }, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(46.dp)) {
                                Text("Выйти")
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = onMaxLogin, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).height(46.dp)) {
                            Text(if (maxOk) "MAX: обнов." else "Войти в MAX", maxLines = 1, fontWeight = FontWeight.SemiBold)
                        }
                        if (maxOk) {
                            OutlinedButton(onClick = { vm.clearAuthToken("max") }, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(46.dp)) {
                                Text("Выйти")
                            }
                        }
                    }

                    }
                    if (category == 3) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Text("О сервисе", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text("FrameCraft v${BuildConfig.VERSION_NAME} · AGPL-3.0-or-later", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    HintText("TURN (VK/OK/MAX/Jitsi/Manual), Direct UDP/TCP, S3, room, RTP-ChaCha / SRTP, raw TUN.")
                    OutlinedButton(
                        onClick = {
                            val report = "FrameCraft v${BuildConfig.VERSION_NAME}\nAndroid API ${Build.VERSION.SDK_INT}\n" +
                                "ABI: ${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"}\n" +
                                "Device: ${Build.MANUFACTURER} ${Build.MODEL}"
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("FrameCraft System Report", report))
                            Toast.makeText(ctx, "Системный отчёт скопирован", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Скопировать системный отчёт") }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                ) { Text("Готово", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    showSubtitleAlways: Boolean = false,
) {
    val hints = LocalShowHints.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            if (hints || showSubtitleAlways) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.scale(0.95f))
    }
}

@Composable
private fun PaletteCircle(id: String, name: String, hex: Long, current: String, onClick: () -> Unit) {
    val selected = id == current
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color(hex))
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(name, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun DiagnosticsDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val diag by vm.diag.collectAsStateWithLifecycle()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Проверка соединения", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Тест проверяет получение TURN-канала и авторизацию на сервере.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (diag.running) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(diag.summary.ifBlank { "Идёт проверка…" }, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                diag.steps.forEach { step ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (step.ok) Icons.Filled.CheckCircle else Icons.Filled.Error,
                                contentDescription = null,
                                tint = if (step.ok) FrameCraftColors.connected else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${step.name} (${step.durationMs} мс)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                Text(step.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (!diag.running && diag.summary.isNotBlank()) {
                    Text(
                        text = diag.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (diag.ok == true) FrameCraftColors.connected else MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(enabled = !diag.running, onClick = { vm.runDiagnostics(ctx) }) {
                Text(if (diag.steps.isEmpty()) "Проверить" else "Повторить")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
fun AddImportDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var mode by remember { mutableStateOf("text") }
    var raw by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val appCfg by vm.cfg.collectAsStateWithLifecycle()
    val netMode = appCfg.settings.netMode

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Импорт профилей", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SegmentedModeSwitch(
                    options = listOf(SwitchOption("text", "Ссылка / JSON"), SwitchOption("sub", "URL подписки")),
                    selected = mode,
                    onSelect = { mode = it },
                )
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it },
                    label = {
                        Text(
                            if (mode == "sub") "https://... (ссылка на подписку)"
                            else if (netMode == "dns") "stormdns://, cottendns://, slipnet://, dnst://, masterdns://, soar:// или JSON"
                            else if (netMode == "tor") "Ссылка профиля, конфигурация или JSON"
                            else "fctt://, qwdtt://, csqtt://, mrtt://, olcrtc://, openflux://, freeturn://, sstp://, aivpn://, tots://, jorey:// или JSON"
                        )
                    },
                    minLines = if (mode == "sub") 1 else 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Пароль (если ссылка зашифрована)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.height(46.dp),
                enabled = !busy && raw.isNotBlank(),
                onClick = {
                    if (mode == "sub") {
                        busy = true
                        vm.importSubscriptionUrl(raw, pass) { ok ->
                            busy = false
                            if (ok) onDismiss()
                        }
                    } else {
                        if (vm.addFromLink(raw, pass)) onDismiss()
                    }
                },
            ) {
                if (busy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text("Импортировать")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
fun ExportProfileDialog(vm: AppViewModel, profile: Profile, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var pass by remember { mutableStateOf("") }
    var showQr by remember { mutableStateOf(false) }
    val uri = remember(profile, pass) { vm.encodeProfile(profile, pass) }

    if (showQr) {
        QrCodeDialog(
            title = profile.name.ifBlank { "Профиль FrameCraft" },
            payload = uri,
            onCopy = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("FrameCraft Link", uri))
                Toast.makeText(ctx, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showQr = false },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Экспорт профиля", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Пароль шифрования (необязательно)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Text(
                        text = uri,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 4,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("FrameCraft Link", uri))
                            Toast.makeText(ctx, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Копировать")
                    }
                    OutlinedButton(
                        onClick = { showQr = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("QR-код")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } },
    )
}

@Composable
private fun TorProfileEditor(vm: AppViewModel, initial: Profile, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Профиль-мост", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Группа: ${initial.torBridgeGroup}", style = MaterialTheme.typography.bodySmall)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                ) {
                    Text(
                        initial.torBridges,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.saveProfile(initial.copy(name = name.trim().ifBlank { initial.name }))
                onDismiss()
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
fun ProfileEditorDialog(
    vm: AppViewModel,
    initial: Profile,
    onDismiss: () -> Unit,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
) {
    if (initial.carrier == "tor") {
        TorProfileEditor(vm, initial, onDismiss)
        return
    }
    if (NativeCarrierRegistry.isNativeProtocol(initial.protocol)) {
        NativeProfileEditorDialog(vm, initial, onDismiss)
        return
    }
    var p by remember { mutableStateOf(initial) }
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val globalVk = cfg.settings.vkAccountToken.isNotBlank()
    val globalMax = cfg.settings.maxAccountToken.isNotBlank()
    var carrierMenu by remember { mutableStateOf(false) }
    var providerMenu by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Редактор профиля", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Закрыть")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "${p.protocol} · ${p.method}" +
                        if (p.carrierConfig.isNotBlank()) " · конфиг ссылки" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 500.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (p.carrier != "tor") {
                    Text("Сервер", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(p.name, { p = p.copy(name = it) }, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(p.server.host, { p = p.copy(server = p.server.copy(host = it.trim())) }, label = { Text("IP / домен") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(
                            p.server.port.toString(),
                            { p = p.copy(server = p.server.copy(port = it.toIntOrNull() ?: 56000)) },
                            label = { Text("Порт") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.width(100.dp),
                        )
                    }
                    if (p.carrier == "turn" || p.carrier == "direct") {
                        OutlinedTextField(
                            p.server.rawPort.takeIf { it != 0 }?.toString().orEmpty(),
                            { p = p.copy(server = p.server.copy(rawPort = it.toIntOrNull() ?: 0)) },
                            label = { Text("Raw-порт пира (пусто = основной; qWDTT raw: 56003)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        p.server.password,
                        { p = p.copy(server = p.server.copy(password = it)) },
                        label = { Text("Пароль соединения") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    }

                    Text("Транспорт до сервера", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Box {
                        OutlinedButton(onClick = { carrierMenu = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(carrierLabel(p.carrier))
                        }
                        DropdownMenu(carrierMenu, { carrierMenu = false }) {
                            DropdownMenuItem(text = { Text(carrierLabel("turn")) }, onClick = {
                                p = p.copy(carrier = "turn")
                                carrierMenu = false
                            })
                        }
                    }
                    if (p.carrier == "turn" || p.carrier == "direct") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf("udp" to "UDP", "tcp" to "TCP", "tls" to "TLS").forEach { (k, label) ->
                                ProtocolChip(label, p.transport == k, modifier = Modifier.weight(1f)) { p = p.copy(transport = k) }
                            }
                        }
                    }

                    if (p.carrier != "tor") {
                    Text("Режим ядра", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    if (p.carrier == "turn" || p.carrier == "direct") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ProtocolChip("Сырой IP (raw)", p.mode == "raw", modifier = Modifier.weight(1f)) { p = p.copy(mode = "raw") }
                            ProtocolChip("WireGuard", p.mode == "wg", modifier = Modifier.weight(1f)) { p = p.copy(mode = "wg") }
                        }
                    } else {
                        Text(
                            "Для ${carrierLabel(p.carrier)} доступен только сырой IP (raw).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    }

                    if (p.carrier == "turn") {
                        Text("Провайдер TURN", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Box {
                            OutlinedButton(onClick = { providerMenu = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                Text(providerLabel(p.provider))
                            }
                            DropdownMenu(providerMenu, { providerMenu = false }) {
                                listOf("vk", "vk-teams").forEach { prov ->
                                    DropdownMenuItem(text = { Text(providerLabel(prov)) }, onClick = {
                                        p = p.copy(provider = prov, authMode = modeForProvider(prov))
                                        providerMenu = false
                                    })
                                }
                            }
                        }
                        if (p.provider == "vk") {
                            ProtocolChip("Аккаунт VK", true, modifier = Modifier.fillMaxWidth()) {
                                p = p.copy(authMode = "account")
                            }
                            OutlinedButton(onClick = onVkLogin, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                                Text(if (p.vkAccessToken.isNotBlank() || globalVk) "VK токен сохранён (обновить)" else "Войти в VK")
                            }
                            OutlinedTextField(p.vkAccessToken, { p = p.copy(vkAccessToken = it) }, label = { Text("VK access_token (необяз. если вошли глобально)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        if (p.provider == "max") {
                            OutlinedButton(onClick = onMaxLogin, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                                Text(if (p.maxToken.isNotBlank() || globalMax) "MAX токен сохранён (обновить)" else "Войти в MAX")
                            }
                            OutlinedTextField(p.maxToken, { p = p.copy(maxToken = it) }, label = { Text("MAX token (необяз. если вошли глобально)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        if (p.provider == "manual") {
                            OutlinedTextField(
                                value = p.turnUrls.joinToString(", "),
                                onValueChange = { txt -> p = p.copy(turnUrls = txt.split(",").map(String::trim).filter(String::isNotEmpty)) },
                                label = { Text("TURN URLs (turn:host:3478?transport=udp)") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(p.turnUser, { p = p.copy(turnUser = it) }, label = { Text("TURN user") }, singleLine = true, modifier = Modifier.weight(1f))
                                OutlinedTextField(p.turnPass, { p = p.copy(turnPass = it) }, label = { Text("TURN pass") }, singleLine = true, modifier = Modifier.weight(1f))
                            }
                        } else if (p.provider == "jitsi") {
                            OutlinedTextField(p.jitsiRoom, { p = p.copy(jitsiRoom = it, invite = it) }, label = { Text("Jitsi host/room") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        } else if (p.provider == "vk-teams") {
                            Text(
                                "Гость регистрируется сам, ссылка и аккаунт не нужны.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val invLabel = when (p.provider) {
                                "ok" -> "Ссылка OK / joincall"
                                "max" -> "MAX group ID"
                                else -> "Ссылка / хэш звонка (необяз. для VK аккаунта)"
                            }
                            OutlinedTextField(p.invite, { p = p.copy(invite = it) }, label = { Text(invLabel) }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        }
                    }

                    if (p.carrier == "turn" || p.carrier == "direct") {
                        Text("Обфускация", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ProtocolChip("ChaCha20", p.obfs == "rtp-chacha", modifier = Modifier.weight(1f)) { p = p.copy(obfs = "rtp-chacha") }
                            ProtocolChip("Голос + видео", p.obfs == "rtp-unified", modifier = Modifier.weight(1f)) { p = p.copy(obfs = "rtp-unified") }
                            ProtocolChip("SRTP", p.obfs == "rtp-srtp", modifier = Modifier.weight(1f)) { p = p.copy(obfs = "rtp-srtp") }
                        }
                        var saltMenu by remember { mutableStateOf(false) }
                        val saltLabel = when (p.wrapSalt) {
                            "mrtt" -> "MRTT"; "csqtt" -> "CSQTT"; "framecraft" -> "FrameCraft (legacy)"; else -> "WDTT / qWDTT / TurnPlus"
                        }
                        Box {
                            OutlinedButton(onClick = { saltMenu = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                Text("Соль: $saltLabel")
                            }
                            DropdownMenu(saltMenu, { saltMenu = false }) {
                                listOf("" to "WDTT / qWDTT / TurnPlus", "mrtt" to "MRTT", "csqtt" to "CSQTT", "framecraft" to "FrameCraft (legacy)").forEach { (v, label) ->
                                    DropdownMenuItem(text = { Text(label) }, onClick = { p = p.copy(wrapSalt = v); saltMenu = false })
                                }
                            }
                        }
                    }

                    if (p.carrier == "s3") {
                        Text("S3 параметры", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        OutlinedTextField(p.s3.endpoint, { p = p.copy(s3 = p.s3.copy(endpoint = it.trim())) }, label = { Text("Endpoint (https://storage.yandexcloud.net)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(p.s3.region, { p = p.copy(s3 = p.s3.copy(region = it.trim())) }, label = { Text("Region") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(p.s3.bucket, { p = p.copy(s3 = p.s3.copy(bucket = it.trim())) }, label = { Text("Bucket") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        OutlinedTextField(p.s3.prefix, { p = p.copy(s3 = p.s3.copy(prefix = it.trim())) }, label = { Text("Prefix") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p.s3.accessKey, { p = p.copy(s3 = p.s3.copy(accessKey = it.trim())) }, label = { Text("Access Key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p.s3.secretKey, { p = p.copy(s3 = p.s3.copy(secretKey = it.trim())) }, label = { Text("Secret Key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }

                    if (p.carrier.startsWith("room-") || p.carrier == "telemost") {
                        Text("Room / WebSocket канал", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        OutlinedTextField(p.room.url, { p = p.copy(room = p.room.copy(url = it.trim())) }, label = { Text("Room / WebSocket URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p.room.token, { p = p.copy(room = p.room.copy(token = it.trim())) }, label = { Text("Room token") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            p.workers.toString(),
                            { p = p.copy(workers = it.toIntOrNull()?.coerceIn(1, 32) ?: 9) },
                            label = { Text("Воркеры") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            p.mtu.toString(),
                            { p = p.copy(mtu = it.toIntOrNull()?.coerceIn(576, 1500) ?: 1280) },
                            label = { Text("MTU") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        p.dns.joinToString(","),
                        { p = p.copy(dns = it.split(",").map(String::trim).filter(String::isNotEmpty)) },
                        label = { Text("DNS (через запятую)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { vm.saveProfile(p); onDismiss() },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(50.dp),
                    ) { Text("Сохранить", fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick = { vm.saveProfile(p); vm.setActive(p.id); onDismiss() },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(50.dp),
                    ) { Text("Активировать", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}
