package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseBuiltins
import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.ui.components.connectionStatus
import dev.framecraft.app.ui.components.rememberConnectCooldown
import dev.framecraft.app.ui.rememberHaptics
import kotlinx.coroutines.launch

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
    val strategies = remember { BaseStrategies.load(ctx).distinctBy { it.id } }
    var status by remember { mutableStateOf("") }
    var showNetTest by remember { mutableStateOf(false) }
    val wifi = BaseSmartPicker.isWifi(ctx)
    val netLabel = BaseSmartPicker.networkLabel(wifi)
    val running = core.running || core.connected
    val auto = s.baseAuto
    val currentId = BaseSmartPicker.storedId(s, wifi)
    val currentStrategy = strategies.firstOrNull { it.id == currentId }?.takeUnless { auto && it.id == BaseMlAnalyzer.DYNAMIC_ID }
    val customActive = !auto && currentId.startsWith("cmd:") && currentId.removePrefix("cmd:").isNotBlank()
    val host = s.baseProbeHost.ifBlank { "www.youtube.com" }
    val custom = remember(currentId, strategies) {
        if (currentId.startsWith("cmd:")) {
            currentId.removePrefix("cmd:")
        } else {
            strategies.firstOrNull { it.id == currentId }?.command ?: BaseStrategies.commandFor(ctx, currentId).orEmpty()
        }
    }
    val (stateLabel, stateTone) = connectionStatus(core)
    val cooldown = rememberConnectCooldown()
    val hero = baseHeroText(strategyRelevant, mode, netLabel, currentStrategy, auto, customActive, core.error, running)
    val selectedStrategy = currentStrategy ?: if (customActive) BaseStrategies.custom(custom) else null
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
        status = UiText.get(R.string.ui_vybrana, st.label)
        vm.notify(status)
    }
    fun setAuto(v: Boolean) {
        haptics.tick()
        vm.updateSettings { it.copy(baseAuto = v) }
        status = if (v) UiText.get(R.string.ui_avto_podbor_pri_sboe_i_smene_seti) else UiText.get(R.string.ui_vyberite_strategiyu)
        vm.notify(status)
    }
    fun runModeAction(label: String, block: suspend () -> String) {
        if (running) return
        haptics.tick()
        status = label
        scope.launch {
            status = runBaseModeAction(label, block)
            vm.notify(status)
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
        currentId = currentId,
        presets = presets,
        presetsEnabled = !running,
        onPickPreset = { st ->
            if (!running) pickStrategy(st)
        },
    )
    NetworkTestSheet(
        visible = showNetTest,
        strategy = selectedStrategy,
        onDismiss = { showNetTest = false },
        onApplyMode = { picked ->
            status = applyBaseMode(vm, picked)
            vm.notify(status)
        },
        onReport = { report ->
            vm.updateSettings {
                it.copy(
                    modeAutoResult = report.modeRecommendation,
                    modeAutoReason = report.modeReason.take(200),
                )
            }
        },
    )
}
