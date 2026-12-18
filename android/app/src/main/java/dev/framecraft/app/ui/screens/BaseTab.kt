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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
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
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ConnectionHeroCard
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.connectionStatus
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
    val currentId = BaseSmartPicker.storedId(s, wifi)
    val current = strategies.firstOrNull { it.id == currentId }
    val colors = MaterialTheme.colorScheme
    val (stateLabel, stateTone) = connectionStatus(core)
    val running = core.running || core.connected

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(
            title = "Base",
            subtitle = "Локальный SOCKS5 · $netLabel",
        )

        ConnectionHeroCard(
            title = current?.label ?: "Стратегия не выбрана",
            subtitle = when {
                core.error.isNotBlank() && !core.running -> "Ошибка: ${core.error}"
                s.baseAuto -> "Автоподбор стратегии · $netLabel"
                current != null -> "Своя стратегия · $netLabel"
                else -> "Выберите стратегию для запуска"
            },
            statusLabel = stateLabel,
            statusTone = stateTone,
            secondaryLabel = "Стратегии",
            secondaryIcon = Icons.Filled.Settings,
            secondaryEnabled = !core.running,
            onSecondary = {
                haptics.tick()
                showPicker = true
            },
            primaryLabel = when {
                core.connected -> "Стоп"
                core.running -> "Отмена"
                else -> "Запустить"
            },
            primaryIcon = if (running) Icons.Filled.Stop else Icons.Filled.PowerSettingsNew,
            primaryContainerColor = if (running) colors.error else colors.primary,
            primaryContentColor = if (running) colors.onError else colors.onPrimary,
            onPrimary = {
                haptics.tick()
                if (running) onDisconnect() else onConnect()
            },
        )

        ProbeCard(vm = vm)

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Стратегии (${strategies.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            if (current != null) {
                Text(current.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                if (current.description.isNotBlank()) {
                    HintText(current.description, maxLines = 2)
                }
                if (current.tags.isNotEmpty()) {
                    Text(
                        current.tags.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary,
                    )
                }
            } else {
                Text(
                    if (strategies.isEmpty()) "Стратегии не найдены" else "Стратегия не выбрана — откроется список",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (strategies.isEmpty()) colors.error else colors.onSurfaceVariant,
                )
            }
            AppSecondaryButton(
                text = "Добавить стратегию",
                onClick = { showCreate = true },
                modifier = Modifier.fillMaxWidth(),
            )
            if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Автоподбор", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Авто", style = MaterialTheme.typography.bodyLarge)
                    HintText("Перебор стратегий с проверкой ${s.baseProbeHost}")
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

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Умный подбор", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            HintText("3 фазы: TLS/YouTube, TCP/Google, QUIC/Discord. Результат сохраняется для сети «$netLabel».")
            AppPrimaryButton(
                text = if (smartRunning) "Подбор…" else "Умный подбор · $netLabel",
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
                enabled = !core.running && !smartRunning && strategies.isNotEmpty(),
                icon = Icons.Filled.Search,
                modifier = Modifier.fillMaxWidth(),
            )
            if (smartLog.isNotBlank()) {
                Text(
                    smartLog,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.primary,
                )
            }
        }

        BaseTelegramCard(vm)
    }

    if (showPicker) {
        StrategyPickerDialog(
            strategies = strategies,
            selectedId = currentId,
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
