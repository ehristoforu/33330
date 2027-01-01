package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseBuiltins
import dev.framecraft.app.base.BaseCheckCache
import dev.framecraft.app.base.BaseDiagnostics
import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.autopilot.AutopilotController
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.WarpEngine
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
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val s = cfg.settings
    val ctx = LocalContext.current
    val haptics = rememberHaptics(s.hapticsEnabled)
    val scope = rememberCoroutineScope()
    val mode = BaseModeCatalog.normalize(s.baseMode)
    val strategyRelevant = mode in setOf(BaseModeCatalog.BASE, BaseModeCatalog.HYBRID, BaseModeCatalog.AUTO)
    val presets = remember { BaseBuiltins.presets() }
    var strategies by remember { mutableStateOf(BaseStrategies.load(ctx).distinctBy { it.id }) }
    var status by remember { mutableStateOf("") }
    var showPicker by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    var showNetTest by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showFlows by remember { mutableStateOf(false) }
    var diagReport by remember { mutableStateOf("") }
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
    val host = s.baseProbeHost.ifBlank { "www.youtube.com" }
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
    val currentMeta = baseCurrentMeta(currentStrategy, customActive, custom)
    val hero = baseHeroText(strategyRelevant, mode, netLabel, currentStrategy, auto, customActive, core.error, running)
    val selectedStrategy = currentStrategy ?: if (customActive) BaseStrategies.custom(currentId.removePrefix("cmd:")) else null
    val currentLabel = currentStrategy?.label ?: when {
        auto -> UiText.get(R.string.ui_avto_podbor)
        customActive -> UiText.get(R.string.ui_svoya_komanda)
        else -> UiText.get(R.string.ui_ne_vybrana)
    }
    fun pickStrategy(st: BaseStrategy) {
        haptics.tick()
        vm.updateSettings { x ->
            BaseSmartPicker.withStrategy(x, wifi, st.id).copy(baseStrategy = st.id, baseAuto = false)
        }
        custom = st.command
        status = UiText.get(R.string.ui_vybrana, st.label)
        vm.notify(status)
    }

    fun openStrategyPicker() {
        if (core.running) return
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

    fun setAuto(v: Boolean) {
        haptics.tick()
        vm.updateSettings { it.copy(baseAuto = v) }
        status = if (v) UiText.get(R.string.ui_avto_podbor_pri_sboe_i_smene_seti) else UiText.get(R.string.ui_vyberite_strategiyu)
        vm.notify(status)
    }

    fun applyCustom(value: String) {
        custom = value
        val id = "cmd:$value"
        vm.updateSettings { st ->
            BaseSmartPicker.withStrategy(st, wifi, id).copy(baseStrategy = id, baseAuto = false)
        }
        status = UiText.get(R.string.ui_svoya_komanda_primenena)
        vm.notify(status)
    }

    fun runModeAction(label: String, block: suspend () -> String) {
        if (running) return
        haptics.tick()
        status = label
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { block() } }
            status = result.getOrElse { "${label.removeSuffix("…")}: ${it.message ?: UiText.get(R.string.ui_oshibka_de6012)}" }
            vm.notify(status)
        }
    }

    fun runDiagnostics() {
        val target = selectedStrategy ?: if (customActive) BaseStrategies.custom(custom) else null
        showMore = false
        diagReport = UiText.get(R.string.ui_proverka)
        scope.launch {
            diagReport = try {
                withContext(Dispatchers.IO) { BaseDiagnostics.run(ctx, target, host, 3500) }.text()
            } catch (t: Throwable) {
                UiText.get(R.string.ui_oshibka_diagnostiki, t.message ?: t.javaClass.simpleName)
            }
        }
    }
    BaseTabMain(
        vm = vm,
        modeLabel = BaseModeCatalog.label(mode),
        netLabel = netLabel,
        heroTitle = hero.title,
        heroSubtitle = hero.subtitle,
        stateLabel = stateLabel,
        stateTone = stateTone,
        base = telemetry.base,
        downBps = telemetry.downBps,
        upBps = telemetry.upBps,
        coreRunning = core.running,
        coreConnected = core.connected,
        cooldown = cooldown,
        running = running,
        settings = s,
        status = status,
        onStatus = { status = it },
        onPrimary = {
            haptics.tick()
            if (running) onDisconnect() else onConnect()
        },
        onSecondary = {
            haptics.tick()
            showNetTest = true
        },
        onEnrollWarp = {
            runModeAction(UiText.get(R.string.ui_poluchenie_klyucha_warp)) {
                val identity = WarpEngine.enroll(ctx).getOrThrow()
                ModeSecrets.saveWarpIdentity(ctx, identity)
                UiText.get(R.string.ui_klyuch_warp_poluchen, identity.addressV4)
            }
        },
        onPrepareMasque = {
            runModeAction(UiText.get(R.string.ui_podgotovka_profilya_masque)) {
                WarpEngine.startMasque(ctx).getOrThrow()
                UiText.get(R.string.ui_profil_masque_gotov)
            }
        },
        onRunTest = {
            haptics.tick()
            showNetTest = true
        },
        strategyRelevant = strategyRelevant,
        auto = auto,
        onAutoChange = { setAuto(it) },
        currentLabel = currentLabel,
        currentMeta = currentMeta,
        lastCheck = lastCheck,
        currentId = currentId,
        presets = presets,
        presetsEnabled = !running,
        onPickPreset = { st ->
            if (!running) {
                pickStrategy(st)
                lastCheck = BaseCheckCache.summary(BaseCheckCache.latest(ctx, netLabel))
            }
        },
        onAll = { openStrategyPicker() },
        onMore = {
            haptics.tick()
            showMore = true
        },
    )
    BaseTabDialogs(
        vm = vm,
        ctx = ctx,
        state = BaseTabDialogState(
            showMore = showMore,
            running = running,
            coreRunning = core.running,
            diagAllowed = !running || (s.netMode == "base" && core.connected),
            host = host,
            wifi = wifi,
            auto = auto,
            currentLabel = if (currentStrategy != null || auto || customActive) currentLabel else null,
            currentMeta = currentMeta,
            lastCheck = lastCheck,
            customActive = customActive,
            custom = custom,
            currentId = currentId,
            currentStrategy = selectedStrategy,
            diagReport = diagReport,
            showPicker = showPicker,
            strategies = strategies,
            showCreate = showCreate,
            existingCount = BaseStrategies.userStrategies(ctx).size,
            showNetTest = showNetTest,
            showFlows = showFlows,
            flows = telemetry.base?.flows.orEmpty(),
        ),
        onDismissMore = { showMore = false },
        onAutoChange = { setAuto(it) },
        onCustomApply = { applyCustom(it) },
        onPickFromMore = {
            showMore = false
            openStrategyPicker()
        },
        onCreateFromMore = {
            showMore = false
            showCreate = true
        },
        onImportFromMore = {
            showMore = false
            launchImport()
        },
        onDiagnostics = { runDiagnostics() },
        onFlows = {
            showMore = false
            showFlows = true
        },
        onPinFlow = { host, action ->
            val rule = "$host=$action"
            vm.updateSettings { st ->
                val existing = st.engineDomainRules.split(',', '\n', ';').map { it.trim() }.filter { it.isNotEmpty() }
                val kept = existing.filterNot { it.substringBeforeLast('=', "").trim().equals(host, ignoreCase = true) }
                st.copy(engineDomainRules = (kept + rule).joinToString("\n"))
            }
            status = UiText.get(R.string.ui_pravilo, host, action)
            vm.notify(status)
        },
        onDismissFlows = { showFlows = false },
        onStrategies = { strategies = it },
        onStatus = { msg ->
            status = msg
            vm.notify(msg)
        },
        onPickStrategy = { st ->
            pickStrategy(st)
            showPicker = false
        },
        onDismissPicker = { showPicker = false },
        onCreate = { text ->
            val n = runCatching { BaseStrategies.saveUser(ctx, text) }.getOrDefault(0)
            if (n > 0) {
                strategies = BaseStrategies.load(ctx).distinctBy { it.id }
                status = UiText.get(R.string.ui_dobavleno, n)
            }
            n > 0
        },
        onPickFile = {
            showCreate = false
            launchImport()
        },
        onSelectSaved = { st ->
            strategies = BaseStrategies.load(ctx).distinctBy { it.id }
            pickStrategy(st)
        },
        onDismissCreate = { showCreate = false },
        onDismissNetTest = { showNetTest = false },
        onApplyMode = { picked ->
            vm.updateSettings { it.copy(baseMode = picked) }
            status = UiText.get(R.string.ui_rezhim, BaseModeCatalog.label(picked))
            vm.notify(status)
        },
        onDismissDiagnostics = { diagReport = "" },
    )
}
