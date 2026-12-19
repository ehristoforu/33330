package dev.framecraft.app.ui.screens

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseCheckCache
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.ConnectionHeroCard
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
    val scope = rememberCoroutineScope()
    val main = remember { Handler(Looper.getMainLooper()) }
    var strategies by remember { mutableStateOf(BaseStrategies.load(ctx)) }
    var status by remember { mutableStateOf("") }
    var smartRunning by remember { mutableStateOf(false) }
    var smartLog by remember { mutableStateOf("") }
    var showPicker by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    val wifi = BaseSmartPicker.isWifi(ctx)
    val netLabel = BaseSmartPicker.networkLabel(wifi)
    var lastCheck by remember(netLabel) {
        mutableStateOf(BaseCheckCache.summary(BaseCheckCache.latest(ctx, netLabel)))
    }
    val running = core.running || core.connected
    val currentId = BaseSmartPicker.storedId(s, wifi)
    val currentStrategy = strategies.firstOrNull { it.id == currentId }
    val customActive = currentId.startsWith("cmd:") && currentId.removePrefix("cmd:").isNotBlank()
    val host = s.baseProbeHost.ifBlank { "www.google.com" }

    fun commandForId(id: String): String = when {
        id.startsWith("cmd:") -> id.removePrefix("cmd:")
        else -> strategies.firstOrNull { it.id == id }?.command
            ?: BaseStrategies.commandFor(ctx, id).orEmpty()
    }

    var custom by remember { mutableStateOf(commandForId(currentId)) }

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
                    val n = withContext(Dispatchers.IO) {
                        val trimmed = text.trimStart()
                        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
                            BaseStrategies.importUserJson(ctx, text)
                        } else {
                            BaseStrategies.saveUser(ctx, text)
                        }
                    }
                    strategies = BaseStrategies.load(ctx)
                    status = if (n > 0) "Импортировано стратегий: $n" else "Неверный формат TOML/JSON"
                }
            }
        }
    }
    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                            it.write(BaseStrategies.exportUserJson(ctx))
                        }
                        true
                    }.getOrDefault(false)
                }
                status = if (ok) "JSON сохранён" else "Не удалось сохранить JSON"
            }
        }
    }

    val colors = MaterialTheme.colorScheme
    val (stateLabel, stateTone) = connectionStatus(core)
    val heroTitle = currentStrategy?.label ?: if (customActive) "Своя команда" else "Стратегия не выбрана"
    val heroSubtitle = when {
        core.error.isNotBlank() && !core.running -> "Ошибка: ${core.error}"
        s.baseAuto -> "Автопилот 24 КБ + PQ-TLS · $netLabel"
        customActive -> "Своя команда · $netLabel"
        currentStrategy != null -> "Стратегия сети «$netLabel»"
        else -> "Выберите стратегию для запуска"
    }
    val diagEnabled = !running || (s.netMode == "base" && core.connected)

    fun selectStrategy(st: BaseStrategy) {
        haptics.tick()
        vm.updateSettings { x ->
            BaseSmartPicker.withStrategy(x, wifi, st.id).copy(baseStrategy = st.id, baseAuto = false)
        }
        custom = st.command
        status = "Выбрана для «$netLabel»: ${st.label}"
    }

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
            title = heroTitle,
            subtitle = heroSubtitle,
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

        BaseAutopilotCard(
            netLabel = netLabel,
            host = host,
            auto = s.baseAuto,
            onAutoChange = { v ->
                haptics.tick()
                vm.updateSettings { it.copy(baseAuto = v) }
            },
            autoEnabled = !core.running,
            currentLabel = currentStrategy?.label,
            customActive = customActive,
            custom = custom,
            onCustomChange = {
                custom = it
                val id = "cmd:$it"
                vm.updateSettings { st ->
                    BaseSmartPicker.withStrategy(st, wifi, id).copy(baseStrategy = id, baseAuto = false)
                }
            },
            customEnabled = !core.running,
            smartRunning = smartRunning,
            smartLog = smartLog,
            lastCheck = lastCheck,
            onSmartPick = {
                haptics.tick()
                smartRunning = true
                smartLog = "Запуск…"
                scope.launch {
                    val id = withContext(Dispatchers.IO) {
                        BaseEngine.smartPick(ctx, host) { line -> main.post { smartLog = line } }
                    }
                    smartRunning = false
                    if (id == null) {
                        smartLog = "Умный подбор: ничего не подошло"
                    } else {
                        vm.updateSettings { st -> BaseSmartPicker.withStrategy(st, wifi, id) }
                        strategies = BaseStrategies.load(ctx)
                        custom = commandForId(id)
                        lastCheck = BaseCheckCache.summary(BaseCheckCache.latest(ctx, netLabel))
                        smartLog = "Сохранено для «$netLabel»: " +
                            (strategies.firstOrNull { it.id == id }?.label ?: id)
                    }
                }
            },
            smartEnabled = !core.running && strategies.isNotEmpty(),
        )

        BaseStrategiesCard(
            total = strategies.size,
            current = currentStrategy,
            customActive = customActive,
            custom = custom,
            status = status,
            running = running,
            onAdd = { showCreate = true },
            onExport = { exporter.launch("framecraft-base-strategies.json") },
            onImport = {
                importer.launch(
                    arrayOf("text/*", "application/json", "application/toml", "application/octet-stream"),
                )
            },
        )

        BaseDiagnosticsCard(
            strategy = currentStrategy ?: if (customActive) BaseStrategies.custom(currentId.removePrefix("cmd:")) else null,
            host = host,
            enabled = diagEnabled,
        )

        BaseCatalogCard(
            engineBusy = running,
            host = host,
            onSaved = { st ->
                strategies = BaseStrategies.load(ctx)
                vm.updateSettings { x ->
                    BaseSmartPicker.withStrategy(x, wifi, st.id).copy(baseStrategy = st.id, baseAuto = false)
                }
                custom = st.command
                status = "Каталог: выбрана ${st.label}"
            },
        )

        BaseTelegramCard(vm)
    }

    if (showPicker) {
        StrategyPickerDialog(
            strategies = strategies,
            selectedId = currentId,
            onPick = { st ->
                if (!core.running) {
                    selectStrategy(st)
                    showPicker = false
                }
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
                    status = "Добавлено стратегий: $n · всего ${BaseStrategies.userStrategies(ctx).size}/${BaseStrategies.MAX_USER_STRATEGIES}"
                }
                n > 0
            },
            onPickFile = {
                showCreate = false
                importer.launch(arrayOf("text/*", "application/toml", "application/octet-stream"))
            },
            engineBusy = running,
            probeHost = host,
            existingCount = BaseStrategies.userStrategies(ctx).size,
        )
    }
}
