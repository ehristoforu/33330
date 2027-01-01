package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import android.app.Application
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RayKey
import dev.framecraft.app.xray.RayLibrary
import dev.framecraft.app.xray.RayLibrarySync
import dev.framecraft.app.xray.RayNodePool
import dev.framecraft.app.xray.RaySubscription
import dev.framecraft.app.xray.XrayCatalog
import dev.framecraft.app.xray.XrayLinks
import dev.framecraft.app.xray.XrayScheduler
import dev.framecraft.app.xray.XrayStore

internal fun AppViewModel.xrayRefreshGroups(settings: AppSettings, activeOnly: Boolean): Set<String> {
    val wifi = BaseSmartPicker.isWifi(getApplication())
    val active = XrayScheduler.activeGroup(settings.xrayMode, wifi)
    return if (activeOnly || XrayCatalog.normalizeMode(settings.xrayMode) != XrayCatalog.MODE_AUTO) {
        setOf(active)
    } else {
        setOf(XrayCatalog.GROUP_WIFI, XrayCatalog.GROUP_LTE)
    }
}

internal fun AppViewModel.ensureXrayFreshImpl(force: Boolean = false, blocking: Boolean = false, onDone: ((Boolean) -> Unit)? = null) {
    val settings = _cfg.value.settings
    val wifi = BaseSmartPicker.isWifi(getApplication())
    val groups = xrayRefreshGroups(settings, activeOnly = blocking)
    XrayScheduler.ensureFresh(getApplication(), groups, settings.xrayYandexProxy, force, blocking, onDone)
}

internal fun AppViewModel.refreshXrayImpl(force: Boolean = true, onDone: (Boolean) -> Unit = {}) = refreshRay(force, onDone)

internal fun AppViewModel.refreshRayImpl(force: Boolean = true, onDone: (Boolean) -> Unit = {}) {
    val app = getApplication<Application>()
    val settings = _cfg.value.settings
    val wifi = BaseSmartPicker.isWifi(app)
    XrayScheduler.refreshRayAsync(app, settings, wifi, force = force) { outcome ->
        applyRayState(outcome.result.cache, outcome.library)
        onDone(outcome.result.updatedSources > 0)
    }
}

internal fun AppViewModel.applyRayState(cache: dev.framecraft.app.xray.XrayCache, library: RayLibrary) {
    _rayLibrary.value = library
    _rayNodes.value = RayNodePool.userNodes(cache, library, _cfg.value.settings)
}

internal fun AppViewModel.refreshRaySubscriptionImpl(id: String, onDone: (Boolean) -> Unit = {}) {
    val app = getApplication<Application>()
    val settings = _cfg.value.settings
    val wifi = BaseSmartPicker.isWifi(app)
    XrayScheduler.refreshRayAsync(app, settings, wifi, force = false, onlySubscriptionId = id) { outcome ->
        applyRayState(outcome.result.cache, outcome.library)
        onDone(outcome.result.updatedSources > 0)
    }
}

internal fun AppViewModel.reloadRayLibraryImpl() {
    val app = getApplication<Application>()
    val store = XrayStore(app)
    val library = store.loadLibrary()
    val cache = RayLibrarySync.syncLibrary(store.load(), library)
    _rayLibrary.value = library
    _rayNodes.value = RayNodePool.userNodes(cache, library, _cfg.value.settings)
}

internal fun AppViewModel.exportRayLibraryImpl(): String =
    runCatching { XrayStore(getApplication()).loadLibrary().toJson().toString(2) }.getOrDefault("{}")

internal fun AppViewModel.importRayLibraryImpl(raw: String): Boolean {
    val obj = runCatching { org.json.JSONObject(raw.trim()) }.getOrNull()
    if (obj == null || (!obj.has("subscriptions") && !obj.has("keys"))) {
        _message.value = UiText.get(R.string.ui_nekorrektnyy_json_biblioteki_ray)
        return false
    }
    val incoming = RayLibrary.fromJson(obj)
    if (incoming.subscriptions.isEmpty() && incoming.keys.isEmpty()) {
        _message.value = UiText.get(R.string.ui_v_biblioteke_net_podpisok_ili_klyuchey)
        return false
    }
    val store = XrayStore(getApplication())
    val current = store.loadLibrary()
    val subUrls = incoming.subscriptions.map { it.url }.toSet()
    val subs = current.subscriptions.filterNot { it.url in subUrls || incoming.subscriptions.any { inc -> inc.id == it.id } } + incoming.subscriptions
    val keys = current.keys.filterNot { k -> incoming.keys.any { it.id == k.id } } + incoming.keys
    persistRayLibrary(current.copy(subscriptions = subs, keys = keys))
    _message.value = UiText.get(R.string.ui_importirovano_podpisok_klyuchey, incoming.subscriptions.size, incoming.keys.size)
    return true
}

internal fun AppViewModel.persistRayLibrary(library: RayLibrary) {
    val app = getApplication<Application>()
    val store = XrayStore(app)
    store.saveLibrary(library)
    val cache = RayLibrarySync.syncLibrary(store.load(), library)
    store.save(cache)
    applyRayState(cache, library)
}

internal fun AppViewModel.addRaySubscriptionImpl(
    url: String,
    name: String = "",
    group: String = RayConfig.GROUP_AUTO,
    onDone: (Boolean) -> Unit = {},
) {
    val trimmed = RayConfig.normalizeFullUrl(url)
    if (trimmed.isEmpty() || !RaySubscription.validUrl(trimmed)) {
        _message.value = UiText.get(R.string.ui_nekorrektnaya_ssylka_na_podpisku)
        onDone(false)
        return
    }
    val app = getApplication<Application>()
    val store = XrayStore(app)
    val host = RayConfig.hostOf(trimmed)
    val sub = RaySubscription(
        id = java.util.UUID.randomUUID().toString(),
        name = name.trim().ifBlank { host.ifBlank { UiText.get(R.string.ui_podpiska) } }.take(80),
        url = trimmed,
        group = RayConfig.normalizeSubscriptionGroup(group),
        autoName = name.trim().isEmpty(),
    )
    val library = store.loadLibrary().upsertSubscription(sub)
    persistRayLibrary(library)
    _message.value = UiText.get(R.string.ui_podpiska_dobavlena)
    refreshRaySubscription(sub.id) { ok ->
        reloadRayLibrary()
        _message.value = if (ok) UiText.get(R.string.ui_podpiska_obnovlena) else UiText.get(R.string.ui_istochnik_ne_otvechaet)
        onDone(ok)
    }
}

internal fun AppViewModel.removeRaySubscriptionImpl(id: String) {
    val library = XrayStore(getApplication()).loadLibrary().removeSubscription(id)
    persistRayLibrary(library)
}

internal fun AppViewModel.setRaySubscriptionEnabledImpl(id: String, enabled: Boolean) {
    val store = XrayStore(getApplication())
    val library = store.loadLibrary()
    val updated = library.copy(subscriptions = library.subscriptions.map { if (it.id == id) it.copy(enabled = enabled) else it })
    persistRayLibrary(updated)
}

internal fun AppViewModel.updateRaySubscriptionImpl(id: String, name: String, group: String, intervalHours: Int) {
    val store = XrayStore(getApplication())
    val library = store.loadLibrary()
    val cleanName = name.trim().take(80)
    val interval = intervalHours.coerceIn(1, 168)
    val updated = library.copy(subscriptions = library.subscriptions.map { sub ->
        if (sub.id != id) sub
        else sub.copy(
            name = cleanName.ifBlank { sub.name },
            group = RayConfig.normalizeSubscriptionGroup(group),
            intervalHours = interval,
            customInterval = sub.customInterval || sub.intervalHours != interval,
            autoName = cleanName.isBlank(),
        )
    })
    persistRayLibrary(updated)
}

internal fun AppViewModel.addRayKeysImpl(raw: String, name: String = ""): Boolean {
    val text = raw.trim()
    if (text.isEmpty()) {
        _message.value = UiText.get(R.string.ui_pustoy_klyuch)
        return false
    }
    val parsed = runCatching { XrayLinks.parseSubscription(text) }.getOrNull().orEmpty()
    if (parsed.isEmpty()) {
        _message.value = UiText.get(R.string.ui_klyuch_ne_raspoznan)
        return false
    }
    val library = XrayStore(getApplication()).loadLibrary()
    val existing = library.keys.size + 1
    val key = RayKey(
        id = java.util.UUID.randomUUID().toString(),
        name = name.trim().ifBlank { parsed.first().name.ifBlank { UiText.get(R.string.ui_klyuch_d11b32, existing) } }.take(80),
        raw = text,
        nodeCount = parsed.size,
        addedAtMs = System.currentTimeMillis(),
    )
    persistRayLibrary(library.upsertKey(key))
    _message.value = if (parsed.size == 1) UiText.get(R.string.ui_klyuch_dobavlen) else UiText.get(R.string.ui_dobavleno_uzlov, parsed.size)
    return true
}

internal fun AppViewModel.removeRayKeyImpl(id: String) {
    val library = XrayStore(getApplication()).loadLibrary().removeKey(id)
    persistRayLibrary(library)
}

internal fun AppViewModel.setRayKeyEnabledImpl(id: String, enabled: Boolean) {
    val library = XrayStore(getApplication()).loadLibrary()
    val updated = library.copy(keys = library.keys.map { if (it.id == id) it.copy(enabled = enabled) else it })
    persistRayLibrary(updated)
}
