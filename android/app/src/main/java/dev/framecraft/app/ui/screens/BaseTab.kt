package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseTestCache
import dev.framecraft.app.base.autopilot.AutopilotController
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.ConnectionHeroCard
import dev.framecraft.app.ui.components.connectionStatus
import dev.framecraft.app.ui.components.rememberConnectCooldown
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
    val mode = BaseModeCatalog.normalize(s.baseMode)
    val strategyRelevant = mode in setOf(BaseModeCatalog.BASE, BaseModeCatalog.HYBRID, BaseModeCatalog.AUTO)
    var strategies by remember { mutableStateOf(BaseStrategies.load(ctx).distinctBy { it.id }) }
    var status by remember { mutableStateOf("") }
    var showPicker by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    var showNetTest by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { AutopilotController.refreshCacheCount(ctx) } }
    val wifi = BaseSmartPicker.isWifi(ctx)
    val netLabel = BaseSmartPicker.networkLabel(wifi)
    var lastCheck by remember(netLabel) {
        mutableStateOf(BaseCheckCache.summary(BaseCheckCache.latest(ctx, netLabel)))
    }
    val running = core.running || core.connected
    val auto = s.baseAuto
    val currentId = BaseSmartPicker.storedId(s, wifi)
    val currentStrategy = strategies.firstOrNull { it.id == currentId }?.takeUnless { auto && it.id == BaseMlAnalyzer.DYNAMIC_ID }
    val customActive = !auto && currentId.startsWith("cmd:") && currentId.removePrefix("cmd:").isNotBlank()
    val host = s.baseProbeHost.ifBlank { "www.google.com" }
    var custom by remember { mutableStateOf("") }
    LaunchedEffect(currentId, strategies) {
        custom = baseCommandFor(ctx, strategies, currentId)
    }
    val launchImport = rememberStrategyImportAction(ctx) { msg, n ->
        if (n > 0) strategies = BaseStrategies.load(ctx).distinctBy { it.id }
        status = msg
        vm.notify(msg)
    }
    val launchAwgImport = rememberAwgImportAction(ctx, scope) { msg ->
        status = msg
        vm.notify(msg)
    }
    val (stateLabel, stateTone) = connectionStatus(core)
    val cooldown = rememberConnectCooldown()
    val currentMeta = baseCurrentMeta(currentStrategy, customActive, custom)
    val hero = baseHeroText(strategyRelevant, mode, netLabel, currentStrategy, auto, customActive, core.error, running)
    val selectedStrategy = currentStrategy ?: if (customActive) BaseStrategies.custom(currentId.removePrefix("cmd:")) else null
    val quickResult = remember(strategies, currentId, auto) {
        if (auto) null
        else currentId.takeIf { it.isNotBlank() }?.let { id -> BaseTestCache.latestFor(ctx, id) }
    }

    fun selectStrategy(st: BaseStrategy) {
        haptics.tick()
        vm.updateSettings { x ->
            BaseSmartPicker.withStrategy(x, wifi, st.id).copy(baseStrategy = st.id, baseAuto = false)
        }
        custom = st.command
        status = "Выбрана: ${st.label}"
        vm.notify(status)
    }

    fun openStrategyPicker() {
        if (core.running || auto) return
        haptics.tick()
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { BaseMlAnalyzer.refresh(ctx, probeReachability = false) }
                BaseStrategies.load(ctx).distinctBy { it.id }
            }
            strategies = loaded
            custom = baseCommandFor(ctx, strategies, currentId)
            lastCheck = BaseCheckCache.summary(BaseCheckCache.latest(ctx, netLabel))
            showPicker = true
        }
    }

    fun runModeAction(label: String, block: suspend () -> String) {
        if (running) return
        haptics.tick()
        status = label
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { block() } }
            status = result.getOrElse { "${label.removeSuffix("…")}: ${it.message ?: "ошибка"}" }
            vm.notify(status)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(title = "Base", subtitle = "${BaseModeCatalog.label(mode)} · $netLabel")

        ConnectionHeroCard(
            title = hero.title,
            subtitle = hero.subtitle,
            statusLabel = stateLabel,
            statusTone = stateTone,
            secondaryLabel = if (strategyRelevant) "Стратегии" else "Тест сети",
            secondaryIcon = Icons.Filled.PowerSettingsNew,
            secondaryEnabled = if (strategyRelevant) !core.running && !auto else !running,
            onSecondary = {
                if (strategyRelevant) openStrategyPicker() else {
                    haptics.tick()
                    showNetTest = true
                }
            },
            primaryLabel = when {
                core.connected -> "Стоп"
                core.running -> "Отмена"
                cooldown > 0 -> "Подождите $cooldown с"
                else -> "Запустить"
            },
            primaryEnabled = running || cooldown == 0,
            primaryIcon = if (running) Icons.Filled.Stop else Icons.Filled.PowerSettingsNew,
            primaryContainerColor = if (running) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            primaryContentColor = if (running) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
            onPrimary = {
                haptics.tick()
                if (running) onDisconnect() else onConnect()
            },
        )

        BaseModeCard(
            vm = vm,
            settings = s,
            running = running,
            status = status,
            onStatus = { status = it },
            onEnrollWarp = {
                runModeAction("Получение ключа WARP…") {
                    val identity = WarpEngine.enroll(ctx).getOrThrow()
                    ModeSecrets.saveWarpIdentity(ctx, identity)
                    "Ключ WARP получен · ${identity.addressV4}"
                }
            },
            onImportAwg = launchAwgImport,
            onClearAwg = {
                ModeSecrets.clearAwgConfig(ctx)
                status = "Профиль AWG сброшен"
                vm.notify(status)
            },
            onPrepareMasque = {
                runModeAction("Подготовка профиля MASQUE…") {
                    WarpEngine.startMasque(ctx).getOrThrow()
                    "Профиль MASQUE готов"
                }
            },
            onRunTest = {
                haptics.tick()
                showNetTest = true
            },
        )

        if (strategyRelevant) {
            BaseStrategySection(
                vm = vm,
                netLabel = netLabel,
                host = host,
                wifi = wifi,
                running = running,
                coreRunning = core.running,
                diagAllowed = !running || (s.netMode == "base" && core.connected),
                auto = auto,
                currentLabel = currentStrategy?.label ?: if (auto) "Авто-подбор" else null,
                currentMeta = currentMeta,
                customActive = customActive,
                custom = custom,
                currentId = currentId,
                currentStrategy = currentStrategy,
                lastCheck = lastCheck,
                onAutoChange = { v ->
                    haptics.tick()
                    vm.updateSettings { it.copy(baseAuto = v) }
                    status = if (v) "Авто-подбор: при сбое и смене сети" else "Выберите стратегию вручную"
                    vm.notify(status)
                },
                onCustomChange = { value ->
                    custom = value
                    val id = "cmd:$value"
                    vm.updateSettings { st ->
                        BaseSmartPicker.withStrategy(st, wifi, id).copy(baseStrategy = id, baseAuto = false)
                    }
                },
                onPick = { openStrategyPicker() },
                onCreate = { showCreate = true },
                onStrategies = { strategies = it },
                onStatus = { msg ->
                    status = msg
                    vm.notify(msg)
                },
            )
        }

        BaseTabTestCard(
            vm = vm,
            strategy = selectedStrategy,
            skipBuildCheck = customActive,
            engineBusy = running,
            lastResult = quickResult,
            status = status,
            onTest = {
                haptics.tick()
                showNetTest = true
            },
            onImport = launchImport,
        )
    }
    BaseTabOverlays(
        vm = vm,
        showPicker = showPicker,
        strategies = strategies,
        currentId = currentId,
        coreRunning = core.running,
        onPickStrategy = { st ->
            selectStrategy(st)
            showPicker = false
        },
        onDismissPicker = { showPicker = false },
        showCreate = showCreate,
        host = host,
        existingCount = BaseStrategies.userStrategies(ctx).size,
        running = running,
        onCreate = { text ->
            val n = runCatching { BaseStrategies.saveUser(ctx, text) }.getOrDefault(0)
            if (n > 0) {
                strategies = BaseStrategies.load(ctx).distinctBy { it.id }
                status = "Добавлено: $n"
            }
            n > 0
        },
        onPickFile = {
            showCreate = false
            launchImport()
        },
        onSelectSaved = { st ->
            strategies = BaseStrategies.load(ctx).distinctBy { it.id }
            selectStrategy(st)
        },
        onDismissCreate = { showCreate = false },
        showNetTest = showNetTest,
        strategy = selectedStrategy,
        onDismissNetTest = { showNetTest = false },
        onApplyMode = { picked ->
            vm.updateSettings { it.copy(baseMode = picked) }
            status = "Режим: ${BaseModeCatalog.label(picked)}"
            vm.notify(status)
        },
    )
}
