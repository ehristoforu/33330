package dev.framecraft.app.ui.screens

import android.os.Handler
import android.os.Looper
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
import dev.framecraft.app.base.BaseDiagnostics
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseTestCache
import dev.framecraft.app.base.TgProxyBackground
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSectionCard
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
    val main = remember { Handler(Looper.getMainLooper()) }
    var strategies by remember { mutableStateOf(BaseStrategies.load(ctx).distinctBy { it.id }) }
    var status by remember { mutableStateOf("") }
    var smartRunning by remember { mutableStateOf(false) }
    var smartLog by remember { mutableStateOf("") }
    var showPicker by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    var showCatalog by remember { mutableStateOf(false) }
    var diagReport by remember { mutableStateOf("") }
    var diagBusy by remember { mutableStateOf(false) }
    val wifi = BaseSmartPicker.isWifi(ctx)
    val netLabel = BaseSmartPicker.networkLabel(wifi)
    var lastCheck by remember(netLabel) {
        mutableStateOf(BaseCheckCache.summary(BaseCheckCache.latest(ctx, netLabel)))
    }
    val running = core.running || core.connected
    val auto = s.baseAuto
    val currentId = BaseSmartPicker.storedId(s, wifi)
    val currentStrategy = strategies.firstOrNull { it.id == currentId }
        ?.takeUnless { auto && it.id == BaseMlAnalyzer.DYNAMIC_ID }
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
    val (stateLabel, stateTone) = connectionStatus(core)
    val cooldown = rememberConnectCooldown()
    val heroTitle = currentStrategy?.label ?: when {
        auto -> "Авто-подбор"
        customActive -> "Своя команда"
        else -> "Стратегия не выбрана"
    }
    val heroSubtitle = when {
        core.error.isNotBlank() && !core.running -> "Ошибка: ${core.error}"
        auto -> "Авто-режим · $netLabel"
        customActive -> "Своя команда · $netLabel"
        currentStrategy != null -> "Стратегия сети «$netLabel»"
        else -> "Выберите стратегию"
    }
    val diagEnabled = !running || (s.netMode == "base" && core.connected)
    val currentMeta = buildString {
        if (currentStrategy != null) {
            if (currentStrategy.description.isNotBlank()) append(currentStrategy.description)
            if (currentStrategy.tags.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append(currentStrategy.tags.filterNot { it.startsWith("template:") }.joinToString(" "))
            }
        } else if (customActive) {
            append(custom)
        }
    }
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
            secondaryIcon = Icons.Filled.PowerSettingsNew,
            secondaryEnabled = !core.running && !auto,
            onSecondary = { openStrategyPicker() },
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

        if (s.tgProxyEnabled && TgProxyBackground.isRestricted(ctx)) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BackgroundAccessBanner()
            }
        }

        BaseStrategyCard(
            netLabel = netLabel,
            host = host,
            auto = auto,
            onAutoChange = { v ->
                haptics.tick()
                vm.updateSettings { it.copy(baseAuto = v) }
                smartLog = ""
                status = if (v) "Авто-режим: подбор при сбое и смене сети" else "Выберите стратегию вручную"
                vm.notify(status)
            },
            autoEnabled = !core.running,
            currentLabel = currentStrategy?.label ?: if (auto) "Авто-подбор" else null,
            currentMeta = currentMeta,
            customActive = customActive,
            custom = custom,
            onCustomChange = { value ->
                custom = value
                val id = "cmd:$value"
                vm.updateSettings { st ->
                    BaseSmartPicker.withStrategy(st, wifi, id).copy(baseStrategy = id, baseAuto = false)
                }
            },
            customEnabled = !core.running && !auto,
            smartRunning = smartRunning,
            smartLog = smartLog,
            lastCheck = lastCheck,
            onSmartPick = {
                haptics.tick()
                smartRunning = true
                smartLog = "Подбор стратегии…"
                scope.launch {
                    try {
                        val id = withContext(Dispatchers.IO) {
                            BaseEngine.smartPick(ctx, host, progress = { line -> main.post { smartLog = line } })
                        }
                        if (id == null) {
                            smartLog = "Ничего не подошло"
                        } else {
                            strategies = withContext(Dispatchers.IO) { BaseStrategies.load(ctx).distinctBy { it.id } }
                            vm.updateSettings { st ->
                                BaseSmartPicker.withStrategy(st, wifi, id).copy(baseStrategy = id, baseAuto = false)
                            }
                            custom = baseCommandFor(ctx, strategies, id)
                            lastCheck = BaseCheckCache.summary(BaseCheckCache.latest(ctx, netLabel))
                            smartLog = "Выбрано: ${strategies.firstOrNull { it.id == id }?.label ?: id}"
                            status = smartLog
                            vm.notify(status)
                        }
                    } catch (t: Throwable) {
                        smartLog = "Ошибка подбора: ${t.message ?: t.javaClass.simpleName}"
                    } finally {
                        smartRunning = false
                    }
                }
            },
            smartEnabled = !core.running && !auto && strategies.isNotEmpty(),
            onPick = { openStrategyPicker() },
            onCreate = { showCreate = true },
            onCatalog = { showCatalog = true },
            onDiagnostics = {
                val target = currentStrategy ?: if (customActive) BaseStrategies.custom(currentId.removePrefix("cmd:")) else null
                diagBusy = true
                diagReport = "Проверка…"
                scope.launch {
                    diagReport = try {
                        withContext(Dispatchers.IO) {
                            BaseDiagnostics.run(ctx, target, host, 3500)
                        }.text()
                    } catch (t: Throwable) {
                        "Ошибка диагностики: ${t.message ?: t.javaClass.simpleName}"
                    } finally {
                        diagBusy = false
                    }
                }
            },
            diagEnabled = diagEnabled && !diagBusy,
        )

        BaseTabTestCard(
            vm = vm,
            strategy = currentStrategy ?: if (customActive) BaseStrategies.custom(currentId.removePrefix("cmd:")) else null,
            skipBuildCheck = customActive,
            engineBusy = running,
            lastResult = quickResult,
            status = status,
            onImport = launchImport,
        )

        BaseTelegramCard(vm)
    }

    BasePickerOverlay(
        show = showPicker,
        strategies = strategies,
        selectedId = currentId,
        running = core.running,
        onPick = { st ->
            selectStrategy(st)
            showPicker = false
        },
        onDismiss = { showPicker = false },
    )
    BaseCreateOverlay(
        show = showCreate,
        vm = vm,
        host = host,
        existingCount = BaseStrategies.userStrategies(ctx).size,
        engineBusy = running,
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
        onDismiss = { showCreate = false },
    )
    BaseCatalogOverlay(
        show = showCatalog,
        vm = vm,
        host = host,
        engineBusy = running,
        onSaved = { st ->
            strategies = BaseStrategies.load(ctx).distinctBy { it.id }
            selectStrategy(st)
        },
        onDismiss = { showCatalog = false },
    )
    BaseDiagnosticsOverlay(report = diagReport, onDismiss = { diagReport = "" })
}
