package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import android.content.Context
import androidx.lifecycle.viewModelScope
import dev.framecraft.app.data.DnsAutoCache
import dev.framecraft.app.data.SlipnetCrypto
import dev.framecraft.app.dns.DnsAutoKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun AppViewModel.saveBridgeSetImpl(set: dev.framecraft.app.data.BridgeSet) {
    _cfg.value = store.upsertBridgeSet(set)
}

internal fun AppViewModel.deleteBridgeSetImpl(id: String) {
    _cfg.value = store.removeBridgeSet(id)
}

internal fun AppViewModel.saveAutoBridgesImpl(cache: dev.framecraft.app.data.AutoBridgeCache) {
    _cfg.value = store.saveAutoCache(cache)
}

internal fun AppViewModel.clearAutoBridgesImpl() {
    _cfg.value = store.clearAutoCache()
}

internal fun AppViewModel.setDnsAutoImpl(enabled: Boolean) = updateSettings { it.copy(dnsAuto = enabled) }

internal fun AppViewModel.saveDnsAutoCacheImpl(cache: DnsAutoCache) {
    _cfg.value = store.saveDnsAutoCache(cache)
}

internal fun AppViewModel.clearDnsAutoCacheImpl() {
    _cfg.value = store.clearDnsAutoCache()
}

internal fun AppViewModel.refreshAutoDnsImpl(ctx: Context, onDone: (Boolean) -> Unit = {}) {
    viewModelScope.launch {
        val repos = _cfg.value.settings.dnsAutoRepos
        val res = withContext(Dispatchers.IO) { DnsAutoKeys.fetchAuto(ctx, customUrls = repos) }
        res.onSuccess { fetched ->
            val cache = DnsAutoKeys.cacheFrom(fetched)
            saveDnsAutoCache(cache)
            val extra = if (cache.skippedLocked > 0) {
                if (SlipnetCrypto.isConfigured()) UiText.get(R.string.ui_slipnet_enc_ne_rasshifrovano, cache.skippedLocked)
                else UiText.get(R.string.ui_slipnet_enc_propuscheno_net_klyucha, cache.skippedLocked)
            } else ""
            notify(UiText.get(R.string.ui_dns_avto_klyuchey, cache.keys.size, extra))
            onDone(true)
        }.onFailure {
            notify(UiText.get(R.string.ui_dns_avto, it.message ?: UiText.get(R.string.ui_oshibka_de6012)))
            onDone(false)
        }
    }
}

internal fun AppViewModel.refreshAutoBridgesImpl(ctx: Context, onDone: (Boolean) -> Unit = {}) {
    viewModelScope.launch {
        val repos = _cfg.value.settings.torAutoRepos
        val res = withContext(Dispatchers.IO) {
            dev.framecraft.app.tor.TorBridges.fetchAuto(ctx, customRepos = repos)
        }
        res.onSuccess { fetched ->
            saveAutoBridges(
                dev.framecraft.app.data.AutoBridgeCache(
                    bridges = fetched.bridges,
                    fetchedAtMs = System.currentTimeMillis(),
                    source = fetched.source,
                    lastTestedAtMs = System.currentTimeMillis(),
                    lastAliveCount = fetched.bridges.size,
                ),
            )
            notify(UiText.get(R.string.ui_avto_mostov_6f0563, fetched.bridges.size))
            onDone(true)
        }.onFailure {
            notify(UiText.get(R.string.ui_avto_ne_vyshlo, it.message))
            onDone(false)
        }
    }
}
