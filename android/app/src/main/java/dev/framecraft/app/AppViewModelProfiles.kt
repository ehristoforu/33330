package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import android.app.Application
import android.content.Context
import androidx.lifecycle.viewModelScope
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.data.DnsCatalog
import dev.framecraft.app.data.DnsSubscriptions
import dev.framecraft.app.data.LinkEncoder
import dev.framecraft.app.data.LinkParser
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.ProfileCompat
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.dns.DnsScanner
import dev.framecraft.app.xray.RayConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun AppViewModel.isRayMode(): Boolean {
    val mode = _cfg.value.settings.netMode
    return mode == "ray" || mode == "xray"
}

internal fun AppViewModel.addFromLinkImpl(raw: String, passphrase: String = ""): Boolean {
    if (isRayMode()) {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") && (trimmed.contains("\"subscriptions\"") || trimmed.contains("\"keys\""))) {
            return importRayLibrary(trimmed)
        }
        val subscription = RayConfig.normalizeFullUrl(raw)
        if (subscription.isNotEmpty()) {
            addRaySubscription(subscription, "", RayConfig.GROUP_AUTO)
            return true
        }
        return addRayKeys(raw, "")
    }
    return runCatching {
        val list = LinkParser.parseMany(raw, passphrase)
        val app = getApplication<Application>()
        val prepared = list.map { profile ->
            val servers = resolversOf(profile)
            if (servers.isNotEmpty() && NativeCarrierRegistry.isDnsProtocol(profile.protocol)) {
                val name = profile.name.ifBlank { profile.server.host.ifBlank { profile.protocol } }
                DnsCatalog.upsertAndSelect(app, profile.id, name, servers, autoSelect = true)
                if (profile.dns == servers) profile else profile.copy(dns = servers)
            } else {
                profile
            }
        }
        prepared.forEach { store.upsertProfile(it) }
        val loaded = store.load()
        val mode = loaded.settings.netMode
        val current = loaded.profiles.firstOrNull { it.id == loaded.activeId }
        val needsActive = loaded.activeId.isBlank() || current == null || !current.compatibleWithMode(mode)
        val pick = if (needsActive) {
            prepared.firstOrNull { it.compatibleWithMode(mode) }
                ?: prepared.firstOrNull().takeIf { loaded.activeId.isBlank() }
        } else null
        _cfg.value = if (pick != null) store.setActive(pick.id) else loaded
        _message.value = if (prepared.size == 1) {
            UiText.get(R.string.ui_profil_dobavlen_ebee49, prepared.first().name.ifBlank { prepared.first().server.host })
        } else {
            UiText.get(R.string.ui_dobavleno_profiley, prepared.size)
        }
        true
    }.getOrElse {
        _message.value = UiText.get(R.string.ui_ssylka_ne_raspoznana, it.message)
        false
    }
}

internal fun AppViewModel.importSubscriptionUrlImpl(url: String, passphrase: String = "", allowHttp: Boolean = false, onDone: (Boolean) -> Unit = {}) {
    if (isRayMode()) {
        addRaySubscription(url, "", RayConfig.GROUP_AUTO, onDone)
        return
    }
    if (_cfg.value.settings.netMode == "dns") {
        importDnsSubscription(url, allowHttp, onDone)
        return
    }
    viewModelScope.launch {
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val c = java.net.URL(url.trim()).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 10000
                c.readTimeout = 10000
                c.inputStream.bufferedReader().readText()
            }
        }
        res.onSuccess { body ->
            val ok = addFromLink(body, passphrase)
            onDone(ok)
        }.onFailure {
            _message.value = UiText.get(R.string.ui_oshibka_zagruzki, it.message)
            onDone(false)
        }
    }
}

internal fun AppViewModel.importDnsSubscriptionImpl(url: String, allowHttp: Boolean, onDone: (Boolean) -> Unit = {}) {
    viewModelScope.launch {
        val res = withContext(Dispatchers.IO) {
            runCatching { DnsSubscriptions.fetch(url, allowHttp) }
        }
        res.onSuccess { fetched ->
            val sub = fetched.source.copy(autoUpdate = true, lastError = "")
            _cfg.value = store.saveSubscription(sub, fetched.profiles)
            notify(UiText.get(R.string.ui_podpiska_dobavlena_profiley, fetched.profiles.size))
            onDone(true)
        }.onFailure { error ->
            notify(error.message ?: UiText.get(R.string.ui_ne_udalos_zagruzit_podpisku))
            onDone(false)
        }
    }
}

internal fun AppViewModel.refreshDnsSubscriptionImpl(id: String, onDone: (Boolean) -> Unit = {}) {
    val sub = _cfg.value.subscriptions.firstOrNull { it.id == id }
    if (sub == null) {
        onDone(false)
        return
    }
    if (id in _subscriptionBusy.value) {
        onDone(false)
        return
    }
    _subscriptionBusy.value = _subscriptionBusy.value + id
    viewModelScope.launch {
        val res = withContext(Dispatchers.IO) {
            runCatching { DnsSubscriptions.fetch(sub.url, sub.allowHttp) }
        }
        val current = _cfg.value.subscriptions.firstOrNull { it.id == id }
        if (current != null) {
            res.onSuccess { fetched ->
                val updated = fetched.source.copy(
                    id = current.id,
                    name = current.name.ifBlank { fetched.source.name },
                    autoUpdate = current.autoUpdate,
                    lastError = "",
                )
                _cfg.value = store.saveSubscription(updated, fetched.profiles)
                subscriptionFailedAt.remove(id)
                notify(UiText.get(R.string.ui_podpiska_obnovlena_profiley, fetched.profiles.size))
                onDone(true)
            }.onFailure { error ->
                val text = error.message ?: UiText.get(R.string.ui_oshibka_zagruzki_e09a5d)
                _cfg.value = store.saveSubscription(current.copy(lastError = text))
                subscriptionFailedAt[id] = System.currentTimeMillis()
                notify(UiText.get(R.string.ui_podpiska_2cc19e, text))
                onDone(false)
            }
        } else {
            onDone(false)
        }
        _subscriptionBusy.value = _subscriptionBusy.value - id
    }
}

internal fun AppViewModel.removeDnsSubscriptionImpl(id: String) {
    _cfg.value = store.removeSubscription(id)
    subscriptionFailedAt.remove(id)
}

internal fun AppViewModel.setDnsSubscriptionAutoImpl(id: String, enabled: Boolean) {
    val sub = _cfg.value.subscriptions.firstOrNull { it.id == id } ?: return
    _cfg.value = store.saveSubscription(sub.copy(autoUpdate = enabled))
}

internal fun AppViewModel.refreshDueDnsSubscriptionsImpl() {
    val now = System.currentTimeMillis()
    for (sub in _cfg.value.subscriptions) {
        if (!DnsSubscriptions.dueForUpdate(sub, now)) continue
        if (sub.id in _subscriptionBusy.value) continue
        val failed = subscriptionFailedAt[sub.id] ?: 0L
        if (now - failed < 600_000L) continue
        refreshDnsSubscription(sub.id)
    }
}

internal fun AppViewModel.startDnsScanImpl(context: Context, profile: Profile?, resolvers: List<String>) {
    DnsScanner.start(context.applicationContext, profile, resolvers)
}

internal fun AppViewModel.cancelDnsScanImpl() = DnsScanner.stop()

internal fun AppViewModel.encodeProfileImpl(p: Profile, passphrase: String = ""): String =
    LinkEncoder.encode(p)

internal fun AppViewModel.removeBuiltinDnsProfilesImpl() {
    val cfg = store.load()
    val seeded = cfg.profiles.filter { it.id.startsWith("dns-builtin-") }.map { it.id }.toSet()
    if (seeded.isEmpty()) return
    val profiles = cfg.profiles.filterNot { it.id in seeded }
    val next = cfg.copy(
        profiles = profiles,
        activeId = if (cfg.activeId in seeded) profiles.firstOrNull()?.id.orEmpty() else cfg.activeId,
    )
    store.save(next)
    _cfg.value = store.load()
}

internal fun AppViewModel.saveProfileImpl(p: Profile) {
    val clean = ProfileCompat.sanitize(p)
    store.upsertProfile(clean)
    val loaded = store.load()
    _cfg.value = if (loaded.activeId.isBlank()) store.setActive(p.id) else loaded
}

internal fun AppViewModel.resolversOf(profile: Profile): List<String> = runCatching {
    val arr = org.json.JSONObject(profile.carrierConfig).optJSONArray("resolvers")
    if (arr == null) emptyList() else (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.isNotEmpty() }.distinct()
}.getOrDefault(emptyList())
