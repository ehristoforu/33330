package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.DnsAutoCache
import dev.framecraft.app.data.DnsCatalog
import dev.framecraft.app.data.DnsSubscription
import dev.framecraft.app.data.DnsSubscriptions
import dev.framecraft.app.base.TgProxyRemote
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.carrier.CarrierKind
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.carrier.QwdttPing
import dev.framecraft.app.carrier.NativeSchema
import dev.framecraft.app.data.LinkEncoder
import dev.framecraft.app.data.LinkParser
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RayKey
import dev.framecraft.app.xray.RayLibrary
import dev.framecraft.app.xray.RayLibrarySync
import dev.framecraft.app.xray.RayNodePool
import dev.framecraft.app.xray.RaySubMeta
import dev.framecraft.app.xray.RayTuning
import dev.framecraft.app.xray.RaySubscription
import dev.framecraft.app.xray.XrayCatalog
import dev.framecraft.app.xray.XrayLinks
import dev.framecraft.app.xray.XrayStore
import dev.framecraft.app.xray.XrayRefreshState
import dev.framecraft.app.xray.XrayScheduler
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.SlipnetCrypto
import dev.framecraft.app.dns.DnsAutoKeys
import dev.framecraft.app.dns.DnsRouter
import dev.framecraft.app.dns.DnsScanner
import dev.framecraft.app.dns.DnsScanState
import dev.framecraft.app.dns.DnsTelemetry
import dev.framecraft.app.dns.DnsRuntimeState
import dev.framecraft.app.data.ProfileCompat
import dev.framecraft.app.data.Server
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.deploy.DeployAdmin
import dev.framecraft.app.deploy.DeployBundle
import dev.framecraft.app.deploy.DeployEngine
import dev.framecraft.app.deploy.DeployKinds
import dev.framecraft.app.deploy.DeployOutcome
import dev.framecraft.app.deploy.DeployState
import dev.framecraft.app.deploy.ManagedClient
import dev.framecraft.app.network.FrameCraftNetworkHelper
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.tunnel.FrameCraftVpnService
import dev.framecraft.app.tunnel.CoreState
import dev.framecraft.app.tunnel.DiagResult
import dev.framecraft.app.tunnel.LogEntry
import dev.framecraft.app.tunnel.PipelineStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppViewModel(app: Application) : AndroidViewModel(app) {
    init {
        runCatching {
            val f = java.io.File(app.filesDir, "crash.log")
            if (f.exists() && f.length() > 0) {
                CoreController.log(UiText.get(R.string.ui_crash_proshlyy_vylet) + f.readText().takeLast(4000))
                f.renameTo(java.io.File(app.filesDir, "crash.log.read"))
            }
        }
    }

    private val store = FrameCraftStore(app)
    private val _cfg = MutableStateFlow(store.load())
    val cfg: StateFlow<AppConfig> = _cfg

    init {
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

    val core: StateFlow<CoreState> = CoreController.state
    val logs: StateFlow<List<LogEntry>> = CoreController.logs
    val lastFatalError: StateFlow<String?> = CoreController.lastFatalError
    val unreadErrors: StateFlow<Int> = CoreController.unreadErrors
    val torProgress: StateFlow<Int> = CoreController.torProgress
    val torRouter: StateFlow<dev.framecraft.app.tor.TorRouter.State> = dev.framecraft.app.tor.TorRouter.state
    val dnsRouter: StateFlow<DnsRouter.State> = DnsRouter.state
    val dnsRuntime: StateFlow<DnsRuntimeState> = DnsTelemetry.state
    val dnsScan: StateFlow<DnsScanState> = DnsScanner.state
    val tgRemoteState: StateFlow<TgProxyRemote.State> = TgProxyRemote.state
    val telemetry: StateFlow<dev.framecraft.app.tunnel.TelemetryState> = dev.framecraft.app.tunnel.Telemetry.state
    val probes: StateFlow<dev.framecraft.app.tunnel.ProbeState> = dev.framecraft.app.tunnel.ProbeRunner.state
    val pipeline: StateFlow<PipelineStatus> = CoreController.pipeline
    val diag: StateFlow<DiagResult> = CoreController.diag
    val xrayRefresh: StateFlow<XrayRefreshState> = XrayScheduler.state
    private val _rayLibrary = MutableStateFlow(XrayStore(app).loadLibrary())
    val rayLibrary: StateFlow<RayLibrary> = _rayLibrary
    private val _rayNodes = MutableStateFlow<List<dev.framecraft.app.xray.XrayNode>>(emptyList())
    val rayNodes: StateFlow<List<dev.framecraft.app.xray.XrayNode>> = _rayNodes

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    val deployState: StateFlow<DeployState> = DeployEngine.state

    private val _adminClients = MutableStateFlow<List<ManagedClient>>(emptyList())
    val adminClients: StateFlow<List<ManagedClient>> = _adminClients

    private val _pings = MutableStateFlow<Map<String, String>>(emptyMap())
    val pings: StateFlow<Map<String, String>> = _pings

    private val _pinging = MutableStateFlow<Set<String>>(emptySet())
    val pinging: StateFlow<Set<String>> = _pinging

    private val _adminBusy = MutableStateFlow(false)
    val adminBusy: StateFlow<Boolean> = _adminBusy

    private val _subscriptionBusy = MutableStateFlow<Set<String>>(emptySet())
    val subscriptionBusy: StateFlow<Set<String>> = _subscriptionBusy
    private val subscriptionFailedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val _adminError = MutableStateFlow<String?>(null)
    val adminError: StateFlow<String?> = _adminError

    fun clearMessage() { _message.value = null }

    fun notify(msg: String) { _message.value = msg }

    fun clearLogs() = CoreController.clearLogs()

    fun clearUnreadErrors() = CoreController.clearUnreadErrors()

    fun dismissFatalError() = CoreController.dismissFatalError()

    init {
        CoreController.onVkAuthRequired = { hash -> handleVkAuthRequired(hash) }
    }

    private var authFetchJob: kotlinx.coroutines.Job? = null

    private fun handleVkAuthRequired(hash: String) {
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

    fun profilesForMode(mode: String = _cfg.value.settings.netMode): List<Profile> =
        _cfg.value.profiles.filter { it.compatibleWithMode(mode) }

    fun active(mode: String = _cfg.value.settings.netMode): Profile? {
        val c = _cfg.value
        if (mode == "base" || mode == "xray" || mode == "ray") return null
        val compatible = c.profiles.filter { it.compatibleWithMode(mode) }
        return compatible.firstOrNull { it.id == c.activeId } ?: compatible.firstOrNull()
    }

    fun effectiveProfile(p: Profile): Profile = store.effectiveProfile(p, _cfg.value)

    private fun isRayMode(): Boolean {
        val mode = _cfg.value.settings.netMode
        return mode == "ray" || mode == "xray"
    }

    fun addFromLink(raw: String, passphrase: String = ""): Boolean {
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

    fun importSubscriptionUrl(url: String, passphrase: String = "", allowHttp: Boolean = false, onDone: (Boolean) -> Unit = {}) {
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

    fun importDnsSubscription(url: String, allowHttp: Boolean, onDone: (Boolean) -> Unit = {}) {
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

    fun refreshDnsSubscription(id: String, onDone: (Boolean) -> Unit = {}) {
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

    fun removeDnsSubscription(id: String) {
        _cfg.value = store.removeSubscription(id)
        subscriptionFailedAt.remove(id)
    }

    fun setDnsSubscriptionAuto(id: String, enabled: Boolean) {
        val sub = _cfg.value.subscriptions.firstOrNull { it.id == id } ?: return
        _cfg.value = store.saveSubscription(sub.copy(autoUpdate = enabled))
    }

    fun refreshDueDnsSubscriptions() {
        val now = System.currentTimeMillis()
        for (sub in _cfg.value.subscriptions) {
            if (!DnsSubscriptions.dueForUpdate(sub, now)) continue
            if (sub.id in _subscriptionBusy.value) continue
            val failed = subscriptionFailedAt[sub.id] ?: 0L
            if (now - failed < 600_000L) continue
            refreshDnsSubscription(sub.id)
        }
    }

    fun startDnsScan(context: Context, profile: Profile?, resolvers: List<String>) {
        DnsScanner.start(context.applicationContext, profile, resolvers)
    }

    fun cancelDnsScan() = DnsScanner.stop()

    fun encodeProfile(p: Profile, passphrase: String = ""): String =
        LinkEncoder.encode(p)

    fun removeBuiltinDnsProfiles() {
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

    fun saveProfile(p: Profile) {
        val clean = ProfileCompat.sanitize(p)
        store.upsertProfile(clean)
        val loaded = store.load()
        _cfg.value = if (loaded.activeId.isBlank()) store.setActive(p.id) else loaded
    }

    fun addBridgeGroup(name: String, lines: List<String>) {
        val cfg = _cfg.value
        val group = name.trim().ifBlank { UiText.get(R.string.ui_moi_mosty) }
        val seen = cfg.profiles.map { it.torBridgeGroup to it.torBridges }.toMutableSet()
        val added = lines.map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") && seen.add(group to it) }
            .map { line ->
                Profile(
                    name = "$group · ${dev.framecraft.app.data.bridgeLabel(line)}",
                    carrier = "tor",
                    provider = "",
                    authMode = "",
                    mode = "raw",
                    torTransport = "custom",
                    torBridges = line,
                    torBridgeGroup = group,
                )
            }
        if (added.isEmpty()) {
            notify(UiText.get(R.string.ui_net_novyh_mostov))
            return
        }
        val next = cfg.copy(profiles = cfg.profiles + added)
        store.save(next)
        _cfg.value = next
        notify(UiText.get(R.string.ui_dobavleno_mostov, added.size))
    }

    fun removeBridgeGroup(group: String) {
        _cfg.value = store.removeBridgeGroup(group)
    }

    fun renameBridgeGroup(old: String, newName: String) {
        _cfg.value = store.renameBridgeGroup(old, newName)
    }

    fun deleteProfile(id: String) {
        _cfg.value = store.removeProfile(id)
    }

    fun setActive(id: String) {
        _cfg.value = store.setActive(id)
    }

    fun rerunProbes() {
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

    fun refreshProbeIp() {
        dev.framecraft.app.tunnel.ProbeRunner.requestExitRefresh(force = false)
    }

    private fun resolversOf(profile: Profile): List<String> = runCatching {
        val arr = org.json.JSONObject(profile.carrierConfig).optJSONArray("resolvers")
        if (arr == null) emptyList() else (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.isNotEmpty() }.distinct()
    }.getOrDefault(emptyList())

    fun pingAllProfiles() {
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

    fun autoPickBestProfile() {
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

    fun autoPickBestThenStart(onReady: () -> Unit) {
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

    private suspend fun pingOne(p: Profile): Result<Long> = withContext(Dispatchers.IO) {
        val eff = effectiveProfile(p)
        if (NativeCarrierRegistry.kindForProfile(eff) == CarrierKind.QWDTT) {
            QwdttPing.measure(getApplication(), eff)
        } else {
            FrameCraftNetworkHelper.pingProfile(eff)
        }
    }

    fun pingProfile(p: Profile) {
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

    fun pingBridge(p: Profile) {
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

    fun saveAuthToken(kind: String, token: String) {
        if (kind == "max") {
            _cfg.value = store.updateSettings { it.copy(maxAccountToken = token) }
            active()?.let { profile ->
                val updated = if (NativeCarrierRegistry.isNativeProtocol(profile.protocol)) {
                    val cfg = NativeSchema.initialConfig(profile)
                    if (NativeSchema.protocolKey(profile) == "mrtt") {
                        cfg.put("provider", "max")
                        cfg.put("prefer_teams", false)
                    }
                    val base = profile.copy(provider = "max", authMode = "account", maxToken = token, preferTeams = false)
                    NativeSchema.syncProfile(base, cfg, base.name, base.mtu)
                } else {
                    profile.copy(provider = "max", authMode = "account", maxToken = token)
                }
                saveProfile(updated)
            }
            _message.value = UiText.get(R.string.ui_token_max_sohranen)
        } else {
            _cfg.value = store.updateSettings { it.copy(vkAccountToken = token) }
            active()?.let { profile ->
                val updated = if (NativeCarrierRegistry.isNativeProtocol(profile.protocol)) {
                    val cfg = NativeSchema.initialConfig(profile)
                    val protocol = NativeSchema.protocolKey(profile)
                    cfg.put("prefer_teams", false)
                    if (protocol in setOf("qwdtt", "csqtt", "wdttplus", "freeturn")) {
                        cfg.put("vk_access_token", token)
                        if (protocol == "csqtt") {
                            cfg.put("hash_source", "auto_js")
                            cfg.put("vk_anon_path", "auto_js")
                        }
                    }
                    if (protocol == "mrtt") cfg.put("provider", "vk")
                    val base = profile.copy(
                        provider = "vk",
                        authMode = "account",
                        vkAccessToken = token,
                        preferTeams = false,
                    )
                    NativeSchema.syncProfile(base, cfg, base.name, base.mtu)
                } else {
                    profile.copy(provider = "vk", authMode = "account", vkAccessToken = token)
                }
                saveProfile(updated)
            }
            _message.value = UiText.get(R.string.ui_token_vk_sohranen)
        }
    }

    fun clearAuthToken(kind: String) {
        if (kind == "max") {
            _cfg.value = store.updateSettings { it.copy(maxAccountToken = "") }
            active()?.let { profile ->
                if (profile.maxToken.isNotBlank()) {
                    val updated = if (NativeCarrierRegistry.isNativeProtocol(profile.protocol)) {
                        val cfg = NativeSchema.initialConfig(profile)
                        cfg.remove("max_token")
                        cfg.remove("vk_access_token")
                        NativeSchema.syncProfile(profile.copy(maxToken = ""), cfg, profile.name, profile.mtu)
                    } else profile.copy(maxToken = "")
                    saveProfile(updated)
                }
            }
            _message.value = UiText.get(R.string.ui_token_max_udalen)
        } else {
            dev.framecraft.app.carrier.VkTokenRefresh.clear(getApplication())
            _cfg.value = store.updateSettings { it.copy(vkAccountToken = "") }
            active()?.let { profile ->
                if (profile.vkAccessToken.isNotBlank()) {
                    val updated = if (NativeCarrierRegistry.isNativeProtocol(profile.protocol)) {
                        val cfg = NativeSchema.initialConfig(profile)
                        cfg.remove("vk_access_token")
                        if (NativeSchema.protocolKey(profile) in setOf("qwdtt", "csqtt", "wdttplus", "freeturn")) {
                            cfg.put("hash_source", "manual")
                        }
                        NativeSchema.syncProfile(profile.copy(vkAccessToken = ""), cfg, profile.name, profile.mtu)
                    } else profile.copy(vkAccessToken = "")
                    saveProfile(updated)
                }
            }
            _message.value = UiText.get(R.string.ui_token_vk_udalen)
        }
    }

    fun createVkCallForActive(onResult: (String?) -> Unit = {}) {
        val p = active() ?: return
        val eff = effectiveProfile(p)
        if (eff.vkAccessToken.isBlank()) {
            _message.value = UiText.get(R.string.ui_snachala_voydite_v_akkaunt_vk)
            onResult(null)
            return
        }
        viewModelScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                dev.framecraft.app.carrier.VkTokenRefresh.prepare(getApplication(), eff)
            }
            if (prepared.vkAccessToken != eff.vkAccessToken) _cfg.value = store.load()
            val res = withContext(Dispatchers.IO) { FrameCraftNetworkHelper.createVkCallLink(prepared.vkAccessToken) }
            res.onSuccess { link ->
                val nativeKey = if (NativeCarrierRegistry.isNativeProtocol(p.protocol)) NativeSchema.protocolKey(p) else ""
                val updated = when (nativeKey) {
                    "qwdtt", "csqtt", "wdttplus" -> {
                        val nativeCfg = NativeSchema.initialConfig(p)
                        val limit = if (nativeKey == "wdttplus") 4 else 6
                        val allHashes = (listOf(link) + NativeSchema.hashesFrom(nativeCfg)).distinct().take(limit)
                        nativeCfg.put("hashes", org.json.JSONArray(allHashes))
                        nativeCfg.put("prefer_teams", false)
                        NativeSchema.syncProfile(p, nativeCfg, p.name, p.mtu)
                    }
                    "freeturn" -> {
                        val nativeCfg = NativeSchema.initialConfig(p)
                        val existing = nativeCfg.optString("links").ifBlank { p.invite }
                            .split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }
                        nativeCfg.put("links", (listOf(link) + existing).distinct().joinToString("\n"))
                        nativeCfg.put("prefer_teams", false)
                        NativeSchema.syncProfile(p, nativeCfg, p.name, p.mtu)
                    }
                    else -> p.copy(invite = link)
                }
                saveProfile(updated)
                _message.value = UiText.get(R.string.ui_zvonok_vk_sozdan_i_sohranen)
                onResult(link)
            }.onFailure { e ->
                _message.value = "VK: ${e.message}"
                onResult(null)
            }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val prev = _cfg.value.settings
        val updated = store.updateSettings(transform)
        _cfg.value = updated
        restartIfActive(prev, updated.settings)
    }

    private fun restartIfActive(prev: AppSettings, next: AppSettings) {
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

    fun exportSettingsBackup(): String =
        dev.framecraft.app.data.SettingsBackup.export(_cfg.value)

    fun importSettingsBackup(raw: String): String {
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

    fun resetSettingsToDefaults() {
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

    fun autoRefreshTgRemote(ctx: Context) {
        val c = _cfg.value
        if (c.settings.tgProxyMode != "remote") return
        runCatching { TgProxyRemote.autoRefresh(ctx, c.settings, c.tgRemote) }
    }

    fun refreshTgRemote(ctx: Context, fetch: Boolean = true, check: Boolean = true, onDone: (Boolean) -> Unit = {}) {
        val c = _cfg.value
        val started = runCatching { TgProxyRemote.refresh(ctx, c.settings, c.tgRemote, fetch, check) }.getOrDefault(false)
        onDone(started)
    }

    fun cancelTgRemote() = TgProxyRemote.cancel()

    fun setNetMode(mode: String) {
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
    private fun xrayRefreshGroups(settings: AppSettings, activeOnly: Boolean): Set<String> {
        val wifi = BaseSmartPicker.isWifi(getApplication())
        val active = XrayScheduler.activeGroup(settings.xrayMode, wifi)
        return if (activeOnly || XrayCatalog.normalizeMode(settings.xrayMode) != XrayCatalog.MODE_AUTO) {
            setOf(active)
        } else {
            setOf(XrayCatalog.GROUP_WIFI, XrayCatalog.GROUP_LTE)
        }
    }

    fun ensureXrayFresh(force: Boolean = false, blocking: Boolean = false, onDone: ((Boolean) -> Unit)? = null) {
        val settings = _cfg.value.settings
        val wifi = BaseSmartPicker.isWifi(getApplication())
        val groups = xrayRefreshGroups(settings, activeOnly = blocking)
        XrayScheduler.ensureFresh(getApplication(), groups, settings.xrayYandexProxy, force, blocking, onDone)
    }

    fun refreshXray(force: Boolean = true, onDone: (Boolean) -> Unit = {}) = refreshRay(force, onDone)

    fun refreshRay(force: Boolean = true, onDone: (Boolean) -> Unit = {}) {
        val app = getApplication<Application>()
        val settings = _cfg.value.settings
        val wifi = BaseSmartPicker.isWifi(app)
        XrayScheduler.refreshRayAsync(app, settings, wifi, force = force) { outcome ->
            applyRayState(outcome.result.cache, outcome.library)
            onDone(outcome.result.updatedSources > 0)
        }
    }

    private fun applyRayState(cache: dev.framecraft.app.xray.XrayCache, library: RayLibrary) {
        _rayLibrary.value = library
        _rayNodes.value = RayNodePool.userNodes(cache, library, _cfg.value.settings)
    }

    fun refreshRaySubscription(id: String, onDone: (Boolean) -> Unit = {}) {
        val app = getApplication<Application>()
        val settings = _cfg.value.settings
        val wifi = BaseSmartPicker.isWifi(app)
        XrayScheduler.refreshRayAsync(app, settings, wifi, force = false, onlySubscriptionId = id) { outcome ->
            applyRayState(outcome.result.cache, outcome.library)
            onDone(outcome.result.updatedSources > 0)
        }
    }

    fun reloadRayLibrary() {
        val app = getApplication<Application>()
        val store = XrayStore(app)
        val library = store.loadLibrary()
        val cache = RayLibrarySync.syncLibrary(store.load(), library)
        _rayLibrary.value = library
        _rayNodes.value = RayNodePool.userNodes(cache, library, _cfg.value.settings)
    }

    fun exportRayLibrary(): String =
        runCatching { XrayStore(getApplication()).loadLibrary().toJson().toString(2) }.getOrDefault("{}")

    fun importRayLibrary(raw: String): Boolean {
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

    private fun persistRayLibrary(library: RayLibrary) {
        val app = getApplication<Application>()
        val store = XrayStore(app)
        store.saveLibrary(library)
        val cache = RayLibrarySync.syncLibrary(store.load(), library)
        store.save(cache)
        applyRayState(cache, library)
    }

    fun addRaySubscription(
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

    fun removeRaySubscription(id: String) {
        val library = XrayStore(getApplication()).loadLibrary().removeSubscription(id)
        persistRayLibrary(library)
    }

    fun setRaySubscriptionEnabled(id: String, enabled: Boolean) {
        val store = XrayStore(getApplication())
        val library = store.loadLibrary()
        val updated = library.copy(subscriptions = library.subscriptions.map { if (it.id == id) it.copy(enabled = enabled) else it })
        persistRayLibrary(updated)
    }

    fun updateRaySubscription(id: String, name: String, group: String, intervalHours: Int) {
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

    fun addRayKeys(raw: String, name: String = ""): Boolean {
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

    fun removeRayKey(id: String) {
        val library = XrayStore(getApplication()).loadLibrary().removeKey(id)
        persistRayLibrary(library)
    }

    fun setRayKeyEnabled(id: String, enabled: Boolean) {
        val library = XrayStore(getApplication()).loadLibrary()
        val updated = library.copy(keys = library.keys.map { if (it.id == id) it.copy(enabled = enabled) else it })
        persistRayLibrary(updated)
    }

    fun setXrayMode(mode: String) = updateSettings { it.copy(xrayMode = XrayCatalog.normalizeMode(mode)) }
    fun setXrayYandexProxy(enabled: Boolean) = updateSettings { it.copy(xrayYandexProxy = enabled) }
    fun setXrayAutoUpdate(enabled: Boolean) {
        val allowed = enabled && !XrayScheduler.FROZEN
        updateSettings { it.copy(xrayAutoUpdate = allowed) }
        val settings = _cfg.value.settings
        val active = settings.xrayAutoUpdate && (settings.netMode == "ray" || settings.netMode == "xray")
        XrayScheduler.applyAutoUpdate(getApplication(), active)
    }
    fun setRayUserMode(mode: String) = updateSettings { it.copy(rayUserMode = RayConfig.normalizeUserMode(mode)) }
    fun setRayEngine(engine: String) = updateSettings { it.copy(rayEngine = RayConfig.normalizeEngine(engine)) }
    fun setRayProtection(protection: String) = updateSettings { it.copy(rayProtection = RayConfig.normalizeProtection(protection)) }
    fun setRayWarpTransport(transport: String) = updateSettings { it.copy(rayWarpTransport = RayConfig.normalizeWarpTransport(transport)) }
    fun setRayBalancer(balancer: String) = updateSettings { it.copy(rayBalancer = RayConfig.normalizeBalancer(balancer)) }
    fun setRaySelectedNode(fingerprint: String) = updateSettings { it.copy(raySelectedNode = fingerprint.trim()) }
    fun setRayCdnRotate(enabled: Boolean) = updateSettings { it.copy(rayCdnRotate = enabled) }
    fun setRayTlsFragment(enabled: Boolean) = updateSettings { it.copy(rayTlsFragment = enabled) }
    fun setRayBlockQuic(enabled: Boolean) = updateSettings { it.copy(rayBlockQuic = enabled) }
    fun setRayCdnEdges(raw: String) = updateSettings { it.copy(rayCdnEdges = raw.trim().take(1024)) }
    fun setRayAutoExpected(value: Int) = updateSettings { it.copy(rayAutoExpected = RayConfig.normalizeAutoExpected(value)) }
    fun setRayAutoTolerance(value: Int) = updateSettings { it.copy(rayAutoTolerance = RayConfig.normalizeAutoTolerance(value)) }
    fun setRayAutoInterval(value: Int) = updateSettings { it.copy(rayAutoIntervalSec = RayConfig.normalizeAutoInterval(value)) }
    fun setRayUserAgent(raw: String) = updateSettings { it.copy(rayUserAgent = raw.trim().take(256)) }
    fun setRayHwid(enabled: Boolean) {
        val current = _cfg.value.settings
        val id = if (current.rayHwidId.isBlank()) RaySubMeta.randomHwid() else current.rayHwidId
        updateSettings { it.copy(rayHwid = enabled, rayHwidId = id) }
    }
    fun setRayHwidId(raw: String) = updateSettings { it.copy(rayHwidId = raw.trim().take(256)) }
    fun regenerateRayHwid() = updateSettings { it.copy(rayHwidId = RaySubMeta.randomHwid()) }
    fun setRayFilterInclude(raw: String) = updateSettings { it.copy(rayFilterInclude = raw.trim().take(2048)) }
    fun setRayFilterExclude(raw: String) = updateSettings { it.copy(rayFilterExclude = raw.trim().take(2048)) }
    fun setRayFilterProtocols(raw: String) = updateSettings { it.copy(rayFilterProtocols = raw.trim().take(512)) }
    fun setRayDropInsecure(enabled: Boolean) = updateSettings { it.copy(rayDropInsecure = enabled) }
    fun setRayRemoteDns(raw: String) = updateSettings { it.copy(rayRemoteDns = raw.trim().take(256)) }
    fun setRayRouteRules(raw: String) = updateSettings { it.copy(rayRouteRules = raw.trim().take(8192)) }
    fun setRayMux(raw: String) = updateSettings { it.copy(rayMux = RayTuning.normalizeMux(raw)) }
    fun setRayMuxCount(raw: Int) = updateSettings { it.copy(rayMuxCount = RayTuning.normalizeMuxCount(raw)) }
    fun setRaySniff(enabled: Boolean) = updateSettings { it.copy(raySniff = enabled) }
    fun setRayFakeDns(enabled: Boolean) = updateSettings { it.copy(rayFakeDns = enabled) }
    fun setRayAutoStrategy(raw: String) = updateSettings { it.copy(rayAutoStrategy = RayTuning.normalizeAutoStrategy(raw)) }
    fun setRayAutoTiers(raw: String) = updateSettings { it.copy(rayAutoTiers = RayTuning.normalizeAutoTiers(raw)) }
    fun setRayAutoBalance(enabled: Boolean) = updateSettings { it.copy(rayAutoBalance = enabled) }
    fun setRayAutoBalanceMode(raw: String) = updateSettings { it.copy(rayAutoBalanceMode = RayTuning.normalizeAutoBalanceMode(raw)) }
    fun setRayAutoMaxRttMs(raw: Int) = updateSettings { it.copy(rayAutoMaxRttMs = RayTuning.normalizeAutoMaxRtt(raw)) }
    fun setRayAutoPinnedNode(raw: String) = updateSettings { it.copy(rayAutoPinnedNode = RayTuning.normalizePin(raw)) }
    fun setRayAutoConnectivityUrl(raw: String) = updateSettings { it.copy(rayAutoConnectivityUrl = RayTuning.normalizeConnectivityUrl(raw)) }
    fun setRayAutoStallCheck(enabled: Boolean) = updateSettings { it.copy(rayAutoStallCheck = enabled) }

    fun setTorTransport(v: String) = updateSettings { it.copy(torTransport = v) }
    fun setTorBridges(v: String) = updateSettings { it.copy(torBridges = v) }
    fun setTorExit(v: String) = updateSettings { it.copy(torExit = v.trim().lowercase()) }
    fun setHaptics(enabled: Boolean) = updateSettings { it.copy(hapticsEnabled = enabled) }
    fun setTorCustomBridgeSet(id: String) {
        _cfg.value = store.setCustomBridgeSet(id)
    }

    fun saveBridgeSet(set: dev.framecraft.app.data.BridgeSet) {
        _cfg.value = store.upsertBridgeSet(set)
    }

    fun deleteBridgeSet(id: String) {
        _cfg.value = store.removeBridgeSet(id)
    }

    fun saveAutoBridges(cache: dev.framecraft.app.data.AutoBridgeCache) {
        _cfg.value = store.saveAutoCache(cache)
    }

    fun clearAutoBridges() {
        _cfg.value = store.clearAutoCache()
    }

    fun setDnsAuto(enabled: Boolean) = updateSettings { it.copy(dnsAuto = enabled) }

    fun saveDnsAutoCache(cache: DnsAutoCache) {
        _cfg.value = store.saveDnsAutoCache(cache)
    }

    fun clearDnsAutoCache() {
        _cfg.value = store.clearDnsAutoCache()
    }

    fun refreshAutoDns(ctx: Context, onDone: (Boolean) -> Unit = {}) {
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

    fun refreshAutoBridges(ctx: Context, onDone: (Boolean) -> Unit = {}) {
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

    fun setTheme(theme: String) = updateSettings { it.copy(theme = theme) }
    fun setPalette(palette: String) = updateSettings { it.copy(palette = palette) }
    fun setDynamicColor(enabled: Boolean) = updateSettings { it.copy(dynamicColor = enabled) }
    fun setLogLevel(level: String) = updateSettings { it.copy(logLevel = level) }

    fun saveHost(h: ManagedHost) {
        if (h.groupId.isNotBlank()) {
            val now = _cfg.value.managedHosts
            for (s in now) {
                if (s.id == h.id || s.groupId != h.groupId) continue
                store.upsertHost(
                    s.copy(
                        host = h.host,
                        sshPort = h.sshPort,
                        sshUser = h.sshUser,
                        sshPassword = h.sshPassword,
                        sshKey = h.sshKey,
                        keyPassword = h.keyPassword,
                        sudoPassword = h.sudoPassword,
                        hostPin = h.hostPin.ifBlank { s.hostPin },
                        groupName = h.groupName.ifBlank { s.groupName },
                    ),
                )
            }
        }
        store.upsertHost(h)
        _cfg.value = store.load()
    }

    fun deleteHost(id: String) {
        _cfg.value = store.removeHost(id)
    }

    fun createServerGroup(
        name: String,
        host: String,
        sshPort: Int,
        sshUser: String,
        sshPassword: String,
        sshKey: String,
        keyPassword: String,
        sudoPassword: String,
        kinds: List<String>,
    ): String {
        val groupId = java.util.UUID.randomUUID().toString()
        val groupName = name.trim().ifBlank { host.trim() }
        var created = emptyList<ManagedHost>()
        for (kind in kinds.distinct()) {
            if (DeployBundle.conflicts(kind, created) != null) continue
            val base = DeployKinds.defaults(kind).copy(
                groupId = groupId,
                groupName = groupName,
                name = "$groupName · ${DeployKinds.title(kind)}",
                host = host.trim(),
                sshPort = sshPort,
                sshUser = sshUser.trim().ifBlank { "root" },
                sshPassword = sshPassword,
                sshKey = sshKey,
                keyPassword = keyPassword,
                sudoPassword = sudoPassword,
            )
            val module = DeployBundle.allocate(base, created)
            created += module
            saveHost(module)
        }
        if (created.isNotEmpty()) _message.value = UiText.get(R.string.ui_server_dobavlen_protokolov, created.size)
        return groupId
    }

    fun addServerProtocol(groupId: String, kind: String): String? {
        val members = _cfg.value.managedHosts.filter { it.groupId == groupId }
        val template = members.firstOrNull() ?: return null
        val error = DeployBundle.conflicts(kind, members)
        if (error != null) {
            _message.value = error
            return null
        }
        val module = DeployBundle.createModule(template, kind, members)
        saveHost(module)
        _message.value = UiText.get(R.string.ui_dobavlen_protokol, DeployKinds.title(kind))
        return module.id
    }

    fun serverProtocolError(groupId: String, kind: String): String? =
        DeployBundle.conflicts(kind, _cfg.value.managedHosts.filter { it.groupId == groupId })

    fun deployServer(
        h: ManagedHost,
        uninstall: Boolean = false,
        removeData: Boolean = false,
        onDone: (DeployOutcome) -> Unit = {},
    ) {
        val ctx = getApplication<Application>()
        saveHost(h)
        val siblings = if (h.groupId.isNotBlank()) _cfg.value.managedHosts.filter { it.groupId == h.groupId } else emptyList()
        DeployEngine.start(ctx, h, uninstall, removeData, siblings) { outcome ->
            viewModelScope.launch {
                if (outcome.host != h) saveHost(outcome.host)
                if (outcome.ok) {
                    val link = outcome.config.ifBlank { outcome.host.profileLink }
                    if (uninstall) {
                        _message.value = outcome.message.ifBlank { UiText.get(R.string.ui_server_udalen) }
                    } else if (link.isNotBlank()) {
                        val added = addFromLink(link)
                        _message.value = if (added) UiText.get(R.string.ui_profil_dobavlen_2e4a47, outcome.message.ifBlank { UiText.get(R.string.ui_server_ustanovlen) })
                        else outcome.message.ifBlank { UiText.get(R.string.ui_server_ustanovlen) }
                    } else {
                        _message.value = outcome.message.ifBlank { UiText.get(R.string.ui_server_ustanovlen) }
                    }
                } else {
                    _message.value = UiText.get(R.string.ui_deploy_ne_udalsya, outcome.message)
                }
                onDone(outcome)
            }
        }
    }

    fun cancelDeploy() = DeployEngine.cancel()

    fun refreshServerClients(host: ManagedHost) {
        viewModelScope.launch {
            _adminBusy.value = true
            _adminError.value = null
            val res = withContext(Dispatchers.IO) { DeployAdmin.list(host) }
            res.onSuccess { _adminClients.value = it }
                .onFailure { _adminError.value = it.message ?: UiText.get(R.string.ui_oshibka_polucheniya_spiska_klientov) }
            _adminBusy.value = false
        }
    }

    fun createServerClient(
        host: ManagedHost,
        label: String,
        hashes: String,
        days: Int,
        maxDevices: Int,
        password: String,
        docUrl: String = "",
        onDone: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            _adminBusy.value = true
            _adminError.value = null
            val res = withContext(Dispatchers.IO) {
                DeployAdmin.create(host, label, hashes, days, maxDevices, password, docUrl)
            }
            res.onSuccess { link ->
                _message.value = if (link.isNotBlank()) UiText.get(R.string.ui_klient_sozdan_ssylka_gotova) else UiText.get(R.string.ui_klient_sozdan)
                refreshServerClients(host)
                if (link.isNotBlank()) addFromLink(link)
                onDone(true)
            }.onFailure {
                _adminError.value = it.message
                _adminBusy.value = false
                onDone(false)
            }
        }
    }

    fun updateServerClient(
        host: ManagedHost,
        client: ManagedClient,
        label: String,
        hashes: String,
        days: Int,
        maxDevices: Int,
        newPassword: String = "",
        disabled: Boolean? = null,
        onDone: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            _adminBusy.value = true
            _adminError.value = null
            val res = withContext(Dispatchers.IO) {
                DeployAdmin.update(host, client, label, hashes, days, maxDevices, newPassword, disabled)
            }
            res.onSuccess { refreshServerClients(host); onDone(true) }
                .onFailure {
                    _adminError.value = it.message
                    _adminBusy.value = false
                    onDone(false)
                }
        }
    }

    fun deleteServerClient(host: ManagedHost, client: ManagedClient) {
        viewModelScope.launch {
            _adminBusy.value = true
            _adminError.value = null
            val res = withContext(Dispatchers.IO) { DeployAdmin.delete(host, client) }
            res.onSuccess {
                _message.value = UiText.get(R.string.ui_klient_udalen)
                refreshServerClients(host)
            }.onFailure {
                _adminError.value = it.message
                _adminBusy.value = false
            }
        }
    }

    fun unbindServerClient(host: ManagedHost, client: ManagedClient, deviceId: String) {
        viewModelScope.launch {
            _adminBusy.value = true
            val res = withContext(Dispatchers.IO) { DeployAdmin.unbind(host, client, deviceId) }
            res.onSuccess { refreshServerClients(host) }
                .onFailure {
                    _adminError.value = it.message
                    _adminBusy.value = false
                }
        }
    }

    fun serverClientLink(host: ManagedHost, client: ManagedClient, onLink: (String) -> Unit) {
        viewModelScope.launch {
            _adminBusy.value = true
            val res = withContext(Dispatchers.IO) { DeployAdmin.link(host, client) }
            _adminBusy.value = false
            res.onSuccess(onLink).onFailure { _adminError.value = it.message }
        }
    }

    fun runDiagnostics(ctx: Context) {
        val p = active()
        if (p == null || p.server.host.isBlank()) {
            _message.value = UiText.get(R.string.ui_snachala_vyberite_profil_s_serverom)
            return
        }
        CoreController.runDiagnostics(ctx, p)
    }

    fun disconnect() {
        dev.framecraft.app.tunnel.ConnectionCooldown.arm()
        CoreController.stop(preserveError = false)
        _message.value = UiText.get(R.string.ui_otklyucheno)
    }
}
