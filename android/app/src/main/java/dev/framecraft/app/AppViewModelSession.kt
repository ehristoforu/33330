package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import android.app.Application
import androidx.lifecycle.viewModelScope
import dev.framecraft.app.base.TgProxyRemote
import dev.framecraft.app.dns.DnsAutoKeys
import dev.framecraft.app.network.FrameCraftNetworkHelper
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.xray.XrayScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun AppViewModel.recoverCrashLog(app: Application) {
    runCatching {
        val f = java.io.File(app.filesDir, "crash.log")
        if (f.exists() && f.length() > 0) {
            CoreController.log(UiText.get(R.string.ui_crash_proshlyy_vylet) + f.readText().takeLast(4000))
            f.renameTo(java.io.File(app.filesDir, "crash.log.read"))
        }
    }
}

internal fun AppViewModel.initViewModel(app: Application) {
    dev.framecraft.app.tor.TorBridges.autoCacheListener = { cache ->
        _cfg.value = store.saveAutoCache(cache)
    }
    DnsAutoKeys.cacheListener = { cache ->
        _cfg.value = store.saveDnsAutoCache(cache)
    }
    TgProxyRemote.cacheListener = { cache ->
        _cfg.value = store.saveTgRemoteCache(cache)
    }
    viewModelScope.launch {
        while (isActive) {
            delay(30_000L)
            autoRefreshTgRemote(getApplication())
        }
    }
    XrayScheduler.applyAutoUpdate(app, false)
}

internal fun AppViewModel.handleVkAuthRequired(hash: String) {
    authFetchJob?.cancel()
    val p = active() ?: return
    val eff = effectiveProfile(p)
    if (eff.vkAccessToken.isBlank()) {
        _message.value = UiText.get(R.string.ui_yadro_prosit_turn_vk_no_token_akkaunta_pust_voyd)
        return
    }
    _message.value = UiText.get(R.string.ui_obnovlenie_turn_kredov_vk)
    authFetchJob = viewModelScope.launch {
        val prepared = withContext(Dispatchers.IO) {
            dev.framecraft.app.carrier.VkTokenRefresh.prepare(getApplication(), eff)
        }
        if (prepared.vkAccessToken != eff.vkAccessToken) _cfg.value = store.load()
        val res = withContext(Dispatchers.IO) {
            FrameCraftNetworkHelper.fetchVkTurnCreds(getApplication(), prepared.vkAccessToken, hash)
        }
        res.onSuccess { creds ->
            CoreController.feedLine(creds.toTurnCredsLine(hash.ifBlank { eff.invite }))
            _message.value = UiText.get(R.string.ui_turn_kredy_vk_obnovleny)
        }.onFailure { e ->
            val msg = e.message.orEmpty()
            if (msg.contains("authorization failed", true) || msg.contains(": 5 ")) {
                clearAuthToken("vk")
                _message.value = UiText.get(R.string.ui_vk_token_nedeystvitelen_voydite_v_vk_zanovo)
            } else {
                _message.value = "TURN VK: ${e.message}"
            }
        }
    }
}
