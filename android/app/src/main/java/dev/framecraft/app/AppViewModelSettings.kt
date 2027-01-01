package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dev.framecraft.app.base.TgProxyRemote
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.dns.DnsScanner
import dev.framecraft.app.tunnel.FrameCraftVpnService

internal fun AppViewModel.updateSettingsImpl(transform: (AppSettings) -> AppSettings) {
    val prev = _cfg.value.settings
    val updated = store.updateSettings(transform)
    _cfg.value = updated
    restartIfActive(prev, updated.settings)
}

internal fun AppViewModel.restartIfActive(prev: AppSettings, next: AppSettings) {
    if (!FrameCraftVpnService.serviceRunning) return
    val modeSwitch = prev.netMode != next.netMode
    val runtimeChange = prev.baseMode != next.baseMode ||
        prev.psiphonMode != next.psiphonMode ||
        prev.psiphonRegion != next.psiphonRegion ||
        prev.psiphonDnsPreset != next.psiphonDnsPreset ||
        prev.psiphonDeviceRegion != next.psiphonDeviceRegion ||
        prev.psiphonViaWarp != next.psiphonViaWarp ||
        prev.lanternViaWarp != next.lanternViaWarp ||
        prev.lanternPool != next.lanternPool ||
        prev.lanternDnsRegion != next.lanternDnsRegion ||
        prev.xrayMode != next.xrayMode ||
        prev.xrayYandexProxy != next.xrayYandexProxy ||
        prev.rayUserMode != next.rayUserMode ||
        prev.rayEngine != next.rayEngine ||
        prev.rayProtection != next.rayProtection ||
        prev.rayWarpTransport != next.rayWarpTransport ||
        prev.rayBalancer != next.rayBalancer ||
        prev.raySelectedNode != next.raySelectedNode ||
        prev.rayCdnRotate != next.rayCdnRotate ||
        prev.rayTlsFragment != next.rayTlsFragment ||
        prev.rayBlockQuic != next.rayBlockQuic ||
        prev.rayCdnEdges != next.rayCdnEdges ||
        prev.rayAutoExpected != next.rayAutoExpected ||
        prev.rayAutoTolerance != next.rayAutoTolerance ||
        prev.rayAutoIntervalSec != next.rayAutoIntervalSec ||
        prev.rayUserAgent != next.rayUserAgent ||
        prev.rayHwid != next.rayHwid ||
        prev.rayHwidId != next.rayHwidId ||
        prev.rayFilterInclude != next.rayFilterInclude ||
        prev.rayFilterExclude != next.rayFilterExclude ||
        prev.rayFilterProtocols != next.rayFilterProtocols ||
        prev.rayDropInsecure != next.rayDropInsecure ||
        prev.rayRemoteDns != next.rayRemoteDns ||
        prev.rayRouteRules != next.rayRouteRules ||
        prev.rayMux != next.rayMux ||
        prev.rayMuxCount != next.rayMuxCount ||
        prev.raySniff != next.raySniff ||
        prev.rayFakeDns != next.rayFakeDns ||
        prev.rayAutoStrategy != next.rayAutoStrategy ||
        prev.rayAutoTiers != next.rayAutoTiers ||
        prev.rayAutoBalance != next.rayAutoBalance ||
        prev.rayAutoBalanceMode != next.rayAutoBalanceMode ||
        prev.rayAutoMaxRttMs != next.rayAutoMaxRttMs ||
        prev.rayAutoPinnedNode != next.rayAutoPinnedNode ||
        prev.rayAutoConnectivityUrl != next.rayAutoConnectivityUrl ||
        prev.rayAutoStallCheck != next.rayAutoStallCheck
    if (!modeSwitch && !runtimeChange) return
    val managed = setOf("base", "tor", "dns", "ray")
    if (modeSwitch && (prev.netMode !in managed || next.netMode !in managed)) return
    val app = getApplication<Application>()
    runCatching {
        ContextCompat.startForegroundService(
            app,
            Intent(app, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_START),
        )
    }.onFailure { _message.value = UiText.get(R.string.ui_perezapusk_003e39, it.message ?: it.javaClass.simpleName) }
}

internal fun AppViewModel.exportSettingsBackupImpl(): String =
    dev.framecraft.app.data.SettingsBackup.export(_cfg.value)

internal fun AppViewModel.importSettingsBackupImpl(raw: String): String {
    val result = dev.framecraft.app.data.SettingsBackup.import(_cfg.value, raw)
    return result.fold(
        onSuccess = { (cfg, summary) ->
            store.save(cfg)
            _cfg.value = cfg
            if (summary.source == "framecraft") {
                UiText.get(R.string.ui_importirovano_profiley_uzlov_mostov, summary.profiles, summary.managedHosts, summary.bridgeSets)
            } else {
                UiText.get(R.string.ui_importirovany_nastroyki_iz_sovmestimogo_formata, summary.netMode)
            }
        },
        onFailure = { error -> UiText.get(R.string.ui_oshibka_importa, error.message ?: error.javaClass.simpleName) },
    )
}

internal fun AppViewModel.resetSettingsToDefaultsImpl() {
    val app = getApplication<Application>()
    val previous = _cfg.value.settings
    _cfg.value = store.updateSettings { current ->
        AppSettings(
            vkAccountToken = current.vkAccountToken,
            maxAccountToken = current.maxAccountToken,
        )
    }
    if (previous.tgProxyEnabled || previous.tgProxyAutoStart) TgProxyService.stop(app)
    TgProxyRemote.cancel()
    DnsScanner.stop()
    _message.value = UiText.get(R.string.ui_nastroyki_sbrosheny_do_znacheniy_po_umolchaniyu)
}

internal fun AppViewModel.autoRefreshTgRemoteImpl(ctx: Context) {
    val c = _cfg.value
    if (c.settings.tgProxyMode != "remote") return
    runCatching { TgProxyRemote.autoRefresh(ctx, c.settings, c.tgRemote) }
}

internal fun AppViewModel.refreshTgRemoteImpl(ctx: Context, fetch: Boolean = true, check: Boolean = true, onDone: (Boolean) -> Unit = {}) {
    val c = _cfg.value
    val started = runCatching { TgProxyRemote.refresh(ctx, c.settings, c.tgRemote, fetch, check) }.getOrDefault(false)
    onDone(started)
}

internal fun AppViewModel.cancelTgRemoteImpl() = TgProxyRemote.cancel()

internal fun AppViewModel.setNetModeImpl(mode: String) {
    val target = if (mode == "xray" || mode == "ray") "base" else mode
    val prev = _cfg.value.settings
    val updated = store.updateSettings { it.copy(netMode = target) }
    val compatible = updated.profiles.filter { it.compatibleWithMode(target) }
    _cfg.value = if (target != "base" && compatible.isNotEmpty() &&
        compatible.none { it.id == updated.activeId }
    ) {
        store.setActive(compatible.first().id)
    } else {
        updated
    }
    restartIfActive(prev, _cfg.value.settings)
}

internal fun AppViewModel.setThemeImpl(theme: String) = updateSettings { it.copy(theme = theme) }
internal fun AppViewModel.setPaletteImpl(palette: String) = updateSettings { it.copy(palette = palette) }
internal fun AppViewModel.setDynamicColorImpl(enabled: Boolean) = updateSettings { it.copy(dynamicColor = enabled) }
internal fun AppViewModel.setLogLevelImpl(level: String) = updateSettings { it.copy(logLevel = level) }
