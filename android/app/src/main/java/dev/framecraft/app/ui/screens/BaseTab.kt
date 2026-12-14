package dev.framecraft.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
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
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BaseTab(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val s = cfg.settings
    val ctx = LocalContext.current
    val haptics = rememberHaptics(s.hapticsEnabled)
    var strategies by remember { mutableStateOf(BaseStrategies.load(ctx)) }
    var status by remember { mutableStateOf("") }
    var smartRunning by remember { mutableStateOf(false) }
    var smartLog by remember { mutableStateOf("") }
    var showPicker by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val wifi = remember { BaseSmartPicker.isWifi(ctx) }
    val netLabel = BaseSmartPicker.networkLabel(wifi)
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (text.isNullOrBlank()) {
                    status = "Файл не прочитан"
                } else {
                    val n = withContext(Dispatchers.IO) { BaseStrategies.saveUser(ctx, text) }
                    strategies = BaseStrategies.load(ctx)
                    status = if (n > 0) "Добавлено стратегий: $n" else "В файле нет [[strategy]]"
                }
            }
        }
    }
    var custom by remember {
        mutableStateOf(
            if (s.baseStrategy.startsWith("cmd:")) s.baseStrategy.removePrefix("cmd:")
            else BaseStrategies.commandFor(ctx, s.baseStrategy).orEmpty(),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Base",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "Локальный SOCKS5 для маршрутизации трафика",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (core.running) {
                OutlinedButton(onClick = {
                    haptics.tick()
                    onDisconnect()
                }) { Text(if (core.connected) "Остановить" else "Отменить") }
            } else {
                Button(onClick = {
                    haptics.tick()
                    onConnect()
                }) { Text("Запустить") }
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Умный подбор", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "3 фазы за ~30 с: TLS/YouTube, TCP/Google, QUIC/Discord. Результат сохраняется для сети «$netLabel».",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                enabled = !core.running && !smartRunning && strategies.isNotEmpty(),
                onClick = {
                    haptics.tick()
                    smartRunning = true
                    smartLog = "Запуск…"
                    scope.launch {
                        val id = withContext(Dispatchers.IO) {
                            BaseEngine.smartPick(ctx, s.baseProbeHost) { smartLog = it }
                        }
                        smartRunning = false
                        if (id == null) {
                            smartLog = "Умный подбор: ничего не подошло"
                        } else {
                            vm.updateSettings { st -> BaseSmartPicker.withStrategy(st, wifi, id) }
                            custom = BaseStrategies.commandFor(ctx, id).orEmpty()
                            smartLog = "Сохранено для «$netLabel»: " +
                                BaseStrategies.load(ctx).firstOrNull { it.id == id }?.label.orEmpty()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (smartRunning) "Подбор…" else "Умный подбор · $netLabel") }
            if (smartLog.isNotBlank()) {
                Text(
                    smartLog,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 3,
                )
            }
            Text("Подбор стратегии", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Авто", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "По очереди запускает стратегии и проверяет ${s.baseProbeHost}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = s.baseAuto,
                    enabled = !core.running,
                    onCheckedChange = { v ->
                        haptics.tick()
                        vm.updateSettings { it.copy(baseAuto = v) }
                    },
                )
            }
            OutlinedTextField(
                value = if (s.baseAuto) "" else custom,
                onValueChange = {
                    custom = it
                    vm.updateSettings { st -> st.copy(baseStrategy = "cmd:$it", baseAuto = false) }
                },
                enabled = !core.running && !s.baseAuto,
                label = { Text("Своя команда") },
                placeholder = { Text("-s1+h -d3+s ...") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }

        BaseTelegramCard(vm)

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val currentId = BaseSmartPicker.storedId(s, wifi)
            val current = strategies.firstOrNull { it.id == currentId }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Стратегии (${strategies.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    enabled = !core.running,
                    onClick = {
                        haptics.tick()
                        showPicker = true
                    },
                ) { Text("Выбрать") }
            }
            if (current != null) {
                Text(current.label, style = MaterialTheme.typography.bodyMedium)
                if (current.description.isNotBlank()) {
                    Text(
                        current.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
                if (current.tags.isNotEmpty()) {
                    Text(
                        current.tags.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                Text(
                    if (strategies.isEmpty()) "Стратегии не найдены" else "Стратегия не выбрана — откроется список",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (strategies.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = { showCreate = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Добавить свою стратегию")
            }
            if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (core.connected) "Подключено · 127.0.0.1:1080" else "Не подключено",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                if (core.error.isNotBlank()) {
                    Text(
                        core.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    "Трафик идёт в TUN и через hev-socks5-tunnel уходит в локальный движок; " +
                        "стратегия маскирует TLS/QUIC-пакеты. Профили и TURN не используются.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (showPicker) {
            StrategyPickerDialog(
                strategies = strategies,
                selectedId = BaseSmartPicker.storedId(s, wifi),
                onPick = { st ->
                    if (!core.running) {
                        haptics.tick()
                        vm.updateSettings { x ->
                            BaseSmartPicker.withStrategy(x, wifi, st.id).copy(baseStrategy = st.id, baseAuto = false)
                        }
                        custom = st.command
                    }
                    showPicker = false
                },
                onDismiss = { showPicker = false },
            )
        }
        if (showCreate) {
            StrategyCreateDialog(
                onDismiss = { showCreate = false },
                onCreate = { text ->
                    val n = runCatching { BaseStrategies.saveUser(ctx, text) }.getOrDefault(0)
                    if (n > 0) {
                        strategies = BaseStrategies.load(ctx)
                        status = "Добавлено стратегий: $n"
                    }
                    n > 0
                },
                onPickFile = {
                    showCreate = false
                    importer.launch(arrayOf("text/*", "application/toml", "application/octet-stream"))
                },
            )
        }
    }
}
