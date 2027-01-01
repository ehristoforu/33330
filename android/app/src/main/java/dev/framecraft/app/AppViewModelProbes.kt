package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import androidx.lifecycle.viewModelScope
import dev.framecraft.app.carrier.CarrierKind
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.carrier.QwdttPing
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.network.FrameCraftNetworkHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun AppViewModel.rerunProbesImpl() {
    val c = _cfg.value
    if (!c.settings.probeEnabled) {
        notify(UiText.get(R.string.ui_proverka_otklyuchena_v_nastroykah))
        return
    }
    if (dev.framecraft.app.tunnel.ProbeRunner.rerun()) return
    if (dev.framecraft.app.tunnel.CoreController.isRunning()) {
        dev.framecraft.app.tunnel.CoreController.feedLine("PROBE")
        return
    }
    if (dev.framecraft.app.base.BaseEngine.isRunning()) {
        dev.framecraft.app.tunnel.ProbeRunner.runTor(dev.framecraft.app.base.BaseEngine.PORT)
        return
    }
    if (c.settings.netMode == "base" && core.value.activeCarrier == "masque") {
        dev.framecraft.app.tunnel.ProbeRunner.runDirect()
        return
    }
    if (c.settings.netMode == "ray" || c.settings.netMode == "xray") {
        val port = dev.framecraft.app.xray.XrayRunner.activePort()
        val creds = dev.framecraft.app.xray.XrayRunner.activeCredentials()
        if (port > 0) {
            dev.framecraft.app.tunnel.ProbeRunner.runTor(port, creds?.first.orEmpty(), creds?.second.orEmpty())
        } else {
            dev.framecraft.app.tunnel.ProbeRunner.runDirect()
        }
        return
    }
    val tor = c.settings.netMode == "tor" || core.value.activeCarrier == "tor"
    val nativePort = dev.framecraft.app.carrier.CarrierManager.currentSocksPort()
    if (tor) {
        dev.framecraft.app.tunnel.ProbeRunner.runTor(dev.framecraft.app.tor.TorEngine.socksPort)
    } else if (dev.framecraft.app.carrier.CarrierManager.isRunning() && nativePort > 0) {
        val creds = dev.framecraft.app.carrier.CarrierManager.currentCredentials()
        dev.framecraft.app.tunnel.ProbeRunner.runTor(
            nativePort,
            creds?.username.orEmpty(),
            creds?.password.orEmpty(),
        )
    } else {
        dev.framecraft.app.tunnel.ProbeRunner.runDirect()
    }
}

internal fun AppViewModel.refreshProbeIpImpl() {
    dev.framecraft.app.tunnel.ProbeRunner.requestExitRefresh(force = false)
}

internal fun AppViewModel.pingAllProfilesImpl() {
    val c = _cfg.value
    val mode = c.settings.netMode
    if (mode == "tor") {
        c.profiles.filter { it.compatibleWithMode("tor") && it.torBridges.isNotBlank() }.forEach { pingBridge(it) }
        return
    }
    val list = c.profiles.filter { p ->
        p.compatibleWithMode(mode) && (p.server.host.isNotBlank() || NativeCarrierRegistry.isDnsProtocol(p.protocol))
    }
    if (list.isEmpty()) {
        notify(UiText.get(R.string.ui_net_profiley_dlya_proverki))
        return
    }
    viewModelScope.launch {
        _pinging.value = _pinging.value + list.map { it.id }.toSet()
        val results = coroutineScope {
            list.map { p -> async { p to pingOne(p) } }.awaitAll()
        }
        _pings.value = _pings.value + results.associate { (p, r) ->
            p.id to r.fold(
                onSuccess = { UiText.get(R.string.ui_ms, it) },
                onFailure = { UiText.get(R.string.ui_oshibka_523167, it.message?.take(32) ?: UiText.get(R.string.ui_net_otveta)) },
            )
        }
        _pinging.value = _pinging.value - list.map { it.id }.toSet()
        val ok = results.count { it.second.isSuccess }
        notify(UiText.get(R.string.ui_provereno_otvechayut, list.size, ok))
    }
}

internal fun AppViewModel.autoPickBestProfileImpl() {
    val c = _cfg.value
    val list = c.profiles.filter { it.compatibleWithMode(c.settings.netMode) && it.server.host.isNotBlank() }
    if (list.isEmpty()) {
        notify(UiText.get(R.string.ui_net_profiley_s_serverom_dlya_pinga))
        return
    }
    viewModelScope.launch {
        val results = list.map { p -> p to pingOne(p) }
        _pings.value = _pings.value + results.associate { (p, r) ->
            p.id to r.fold(
                onSuccess = { UiText.get(R.string.ui_ms, it) },
                onFailure = { UiText.get(R.string.ui_oshibka_523167, it.message?.take(32) ?: UiText.get(R.string.ui_net_otveta)) },
            )
        }
        val best = results.filter { it.second.isSuccess }
            .minByOrNull { it.second.getOrDefault(Long.MAX_VALUE) }
        if (best == null) {
            notify(UiText.get(R.string.ui_ping_ne_udalsya_ni_dlya_odnogo_profilya))
            return@launch
        }
        setActive(best.first.id)
        notify(UiText.get(R.string.ui_luchshiy_profil_ms, best.first.name.ifBlank { best.first.server.host }, best.second.getOrDefault(0L)))
    }
}

internal fun AppViewModel.autoPickBestThenStartImpl(onReady: () -> Unit) {
    val c = _cfg.value
    val list = c.profiles.filter { it.compatibleWithMode(c.settings.netMode) && it.server.host.isNotBlank() }
    if (list.isEmpty()) {
        onReady()
        return
    }
    viewModelScope.launch {
        val results = list.map { p -> p to pingOne(p) }
        _pings.value = _pings.value + results.associate { (p, r) ->
            p.id to r.fold(
                onSuccess = { UiText.get(R.string.ui_ms, it) },
                onFailure = { UiText.get(R.string.ui_oshibka_523167, it.message?.take(32) ?: UiText.get(R.string.ui_net_otveta)) },
            )
        }
        val best = results.filter { it.second.isSuccess }
            .minByOrNull { it.second.getOrDefault(Long.MAX_VALUE) }
        if (best != null) setActive(best.first.id)
        onReady()
    }
}

internal suspend fun AppViewModel.pingOne(p: Profile): Result<Long> = withContext(Dispatchers.IO) {
    val eff = effectiveProfile(p)
    if (NativeCarrierRegistry.kindForProfile(eff) == CarrierKind.QWDTT) {
        QwdttPing.measure(getApplication(), eff)
    } else {
        FrameCraftNetworkHelper.pingProfile(eff)
    }
}

internal fun AppViewModel.pingProfileImpl(p: Profile) {
    if (_pinging.value.contains(p.id)) return
    _pinging.value = _pinging.value + p.id
    viewModelScope.launch {
        val res = pingOne(p)
        _pings.value = _pings.value + (p.id to res.fold(
            onSuccess = { UiText.get(R.string.ui_ms, it) },
            onFailure = { UiText.get(R.string.ui_oshibka_523167, it.message?.take(32) ?: UiText.get(R.string.ui_net_otveta)) },
        ))
        _pinging.value = _pinging.value - p.id
    }
}

internal fun AppViewModel.pingBridgeImpl(p: Profile) {
    val line = p.torBridges.trim()
    if (line.isBlank() || _pinging.value.contains(p.id)) return
    _pinging.value = _pinging.value + p.id
    viewModelScope.launch {
        val ping = withContext(Dispatchers.IO) {
            runCatching { dev.framecraft.app.tor.TorBridges.test(listOf(line), 3000).firstOrNull() }.getOrNull()
        }
        _pings.value = _pings.value + (p.id to when {
            ping == null -> UiText.get(R.string.ui_oshibka_net_otveta)
            ping.ms == null -> UiText.get(R.string.ui_oshibka_523167, ping.detail.take(32))
            else -> UiText.get(R.string.ui_ms, ping.ms)
        })
        _pinging.value = _pinging.value - p.id
    }
}
