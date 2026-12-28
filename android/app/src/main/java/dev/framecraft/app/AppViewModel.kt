package dev.framecraft.app

import android.app.Application
import android.content.Context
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
import dev.framecraft.app.data.LinkParser
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.xray.XrayCatalog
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
import dev.framecraft.app.deploy.AccessEntry
import dev.framecraft.app.deploy.DeployResult
import dev.framecraft.app.deploy.ServerAdminClient
import dev.framecraft.app.deploy.ServerLogEntry
import dev.framecraft.app.deploy.ServerInfo
import dev.framecraft.app.deploy.SshDeployer
import dev.framecraft.app.network.FrameCraftNetworkHelper
import dev.framecraft.app.tunnel.CoreController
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
                CoreController.log("[CRASH] прошлый вылет:\n" + f.readText().takeLast(4000))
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

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val _deployLog = MutableStateFlow("")
    val deployLog: StateFlow<String> = _deployLog

    private val _pings = MutableStateFlow<Map<String, String>>(emptyMap())
    val pings: StateFlow<Map<String, String>> = _pings

    private val _pinging = MutableStateFlow<Set<String>>(emptySet())
    val pinging: StateFlow<Set<String>> = _pinging

    private val _serverInfo = MutableStateFlow<ServerInfo?>(null)
    val serverInfo: StateFlow<ServerInfo?> = _serverInfo

    private val _accessList = MutableStateFlow<List<AccessEntry>>(emptyList())
    val accessList: StateFlow<List<AccessEntry>> = _accessList

    private val _serverLogs = MutableStateFlow<List<ServerLogEntry>>(emptyList())
    val serverLogs: StateFlow<List<ServerLogEntry>> = _serverLogs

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
            _message.value = "Ядро просит TURN VK, но токен аккаунта пуст — войдите в VK"
            return
        }
        _message.value = "Обновление TURN-кредов VK…"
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
                _message.value = "TURN-креды VK обновлены"
            }.onFailure { e ->
                val msg = e.message.orEmpty()
                if (msg.contains("authorization failed", true) || msg.contains(": 5 ")) {
                    clearAuthToken("vk")
                    _message.value = "VK-токен недействителен — войдите в VK заново"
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
        if (mode == "base" || mode == "xray") return null
        val compatible = c.profiles.filter { it.compatibleWithMode(mode) }
        return compatible.firstOrNull { it.id == c.activeId } ?: compatible.firstOrNull()
    }

    fun effectiveProfile(p: Profile): Profile = store.effectiveProfile(p, _cfg.value)

    fun addFromLink(raw: String, passphrase: String = ""): Boolean {
        if (_cfg.value.settings.netMode == "xray") {
            _message.value = "В режиме Ray используются встроенные подписки"
            return false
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
                "Профиль «${prepared.first().name.ifBlank { prepared.first().server.host }}» добавлен"
            } else {
                "Добавлено профилей: ${prepared.size}"
            }
            true
        }.getOrElse {
            _message.value = "Ссылка не распознана: ${it.message}"
            false
        }
    }

    fun importSubscriptionUrl(url: String, passphrase: String = "", allowHttp: Boolean = false, onDone: (Boolean) -> Unit = {}) {
        if (_cfg.value.settings.netMode == "xray") {
            _message.value = "В режиме Ray используются встроенные подписки"
            onDone(false)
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
                _message.value = "Ошибка загрузки: ${it.message}"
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
                notify("Подписка добавлена: ${fetched.profiles.size} профилей")
                onDone(true)
            }.onFailure { error ->
                notify(error.message ?: "Не удалось загрузить подписку")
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
                    notify("Подписка обновлена: ${fetched.profiles.size} профилей")
                    onDone(true)
                }.onFailure { error ->
                    val text = error.message ?: "ошибка загрузки"
                    _cfg.value = store.saveSubscription(current.copy(lastError = text))
                    subscriptionFailedAt[id] = System.currentTimeMillis()
                    notify("Подписка: $text")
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
        LinkParser.encode(p, passphrase)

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
        val group = name.trim().ifBlank { "Мои мосты" }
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
            notify("Нет новых мостов")
            return
        }
        val next = cfg.copy(profiles = cfg.profiles + added)
        store.save(next)
        _cfg.value = next
        notify("Добавлено мостов: ${added.size}")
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
            notify("Проверка отключена в настройках")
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
        if (c.settings.netMode == "xray") {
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
            notify("Нет профилей для проверки")
            return
        }
        viewModelScope.launch {
            _pinging.value = _pinging.value + list.map { it.id }.toSet()
            val results = coroutineScope {
                list.map { p -> async { p to pingOne(p) } }.awaitAll()
            }
            _pings.value = _pings.value + results.associate { (p, r) ->
                p.id to r.fold(
                    onSuccess = { "$it мс" },
                    onFailure = { "Ошибка: ${it.message?.take(32) ?: "нет ответа"}" },
                )
            }
            _pinging.value = _pinging.value - list.map { it.id }.toSet()
            val ok = results.count { it.second.isSuccess }
            notify("Проверено ${list.size}: отвечают $ok")
        }
    }

    fun autoPickBestProfile() {
        val c = _cfg.value
        val list = c.profiles.filter { it.compatibleWithMode(c.settings.netMode) && it.server.host.isNotBlank() }
        if (list.isEmpty()) {
            notify("Нет профилей с сервером для пинга")
            return
        }
        viewModelScope.launch {
            val results = list.map { p -> p to pingOne(p) }
            _pings.value = _pings.value + results.associate { (p, r) ->
                p.id to r.fold(
                    onSuccess = { "$it мс" },
                    onFailure = { "Ошибка: ${it.message?.take(32) ?: "нет ответа"}" },
                )
            }
            val best = results.filter { it.second.isSuccess }
                .minByOrNull { it.second.getOrDefault(Long.MAX_VALUE) }
            if (best == null) {
                notify("Пинг не удался ни для одного профиля")
                return@launch
            }
            setActive(best.first.id)
            notify("Лучший профиль: ${best.first.name.ifBlank { best.first.server.host }} · ${best.second.getOrDefault(0L)} мс")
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
                    onSuccess = { "$it мс" },
                    onFailure = { "Ошибка: ${it.message?.take(32) ?: "нет ответа"}" },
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
                onSuccess = { "${it} мс" },
                onFailure = { "Ошибка: ${it.message?.take(32) ?: "нет ответа"}" },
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
                ping == null -> "Ошибка: нет ответа"
                ping.ms == null -> "Ошибка: ${ping.detail.take(32)}"
                else -> "${ping.ms} мс"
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
            _message.value = "Токен MAX сохранён"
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
            _message.value = "Токен VK сохранён"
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
            _message.value = "Токен MAX удалён"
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
            _message.value = "Токен VK удалён"
        }
    }

    fun createVkCallForActive(onResult: (String?) -> Unit = {}) {
        val p = active() ?: return
        val eff = effectiveProfile(p)
        if (eff.vkAccessToken.isBlank()) {
            _message.value = "Сначала войдите в аккаунт VK"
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
                _message.value = "Звонок VK создан и сохранён"
                onResult(link)
            }.onFailure { e ->
                _message.value = "VK: ${e.message}"
                onResult(null)
            }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        _cfg.value = store.updateSettings(transform)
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
                    "Импортировано: профилей ${summary.profiles}, узлов ${summary.managedHosts}, мостов ${summary.bridgeSets}"
                } else {
                    "Импортированы настройки из совместимого формата: режим ${summary.netMode}"
                }
            },
            onFailure = { error -> "Ошибка импорта: ${error.message ?: error.javaClass.simpleName}" },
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
        _message.value = "Настройки сброшены до значений по умолчанию"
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
        val target = if (mode == "xray") "base" else mode
        val updated = store.updateSettings { it.copy(netMode = target) }
        val compatible = updated.profiles.filter { it.compatibleWithMode(target) }
        _cfg.value = if (target != "base" && compatible.isNotEmpty() &&
            compatible.none { it.id == updated.activeId }
        ) {
            store.setActive(compatible.first().id)
        } else {
            updated
        }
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
        val groups = xrayRefreshGroups(settings, activeOnly = blocking)
        XrayScheduler.ensureFresh(getApplication(), groups, settings.xrayYandexProxy, force, blocking, onDone)
    }

    fun refreshXray(force: Boolean = true, onDone: (Boolean) -> Unit = {}) {
        val settings = _cfg.value.settings
        val groups = xrayRefreshGroups(settings, activeOnly = false)
        XrayScheduler.refreshAsync(getApplication(), groups, settings.xrayYandexProxy) { result ->
            onDone(result.updatedSources > 0)
        }
    }

    fun setXrayMode(mode: String) = updateSettings { it.copy(xrayMode = XrayCatalog.normalizeMode(mode)) }
    fun setXrayYandexProxy(enabled: Boolean) = updateSettings { it.copy(xrayYandexProxy = enabled) }
    fun setXrayAutoUpdate(enabled: Boolean) {
        updateSettings { it.copy(xrayAutoUpdate = false) }
        XrayScheduler.applyAutoUpdate(getApplication(), false)
    }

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
                    if (SlipnetCrypto.isConfigured()) " · slipnet-enc не расшифровано: ${cache.skippedLocked}"
                    else " · slipnet-enc пропущено (нет ключа): ${cache.skippedLocked}"
                } else ""
                notify("DNS-авто: ${cache.keys.size} ключей$extra")
                onDone(true)
            }.onFailure {
                notify("DNS-авто: ${it.message ?: "ошибка"}")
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
                notify("Авто: ${fetched.bridges.size} мостов")
                onDone(true)
            }.onFailure {
                notify("Авто не вышло: ${it.message}")
                onDone(false)
            }
        }
    }

    fun setTheme(theme: String) = updateSettings { it.copy(theme = theme) }
    fun setPalette(palette: String) = updateSettings { it.copy(palette = palette) }
    fun setDynamicColor(enabled: Boolean) = updateSettings { it.copy(dynamicColor = enabled) }
    fun setLogLevel(level: String) = updateSettings { it.copy(logLevel = level) }

    fun saveHost(h: ManagedHost) {
        store.upsertHost(h)
        _cfg.value = store.load()
    }

    fun deleteHost(id: String) {
        _cfg.value = store.removeHost(id)
    }

    fun deploy(
        h: ManagedHost,
        sshPassword: String,
        rawPort: Int,
        dtlsPort: Int,
        dns: String,
        onDone: (DeployResult) -> Unit,
    ) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _deployLog.value = "Подключение к ${h.host}…"
            val result = withContext(Dispatchers.IO) {
                SshDeployer.deploy(
                    ctx = ctx,
                    host = h,
                    sshPassword = sshPassword,
                    connectionPassword = h.password,
                    rawPort = rawPort,
                    dtlsPort = dtlsPort,
                    dns = dns,
                )
            }
            _deployLog.value = result.log
            if (result.ok) {
                val updated = h.copy(
                    sshPassword = sshPassword.ifBlank { h.sshPassword },
                    hostPin = result.pin.ifBlank { h.hostPin },
                    adminPin = result.adminPin.ifBlank { h.adminPin },
                    adminToken = result.adminToken.ifBlank { h.adminToken },
                    rawPort = rawPort,
                    dtlsPort = dtlsPort,
                    version = result.version.ifBlank { h.version },
                )
                saveHost(updated)
                val existing = _cfg.value.profiles.firstOrNull { it.server.host == updated.host }
                if (existing == null) {
                    val p = Profile(
                        name = updated.name.ifBlank { updated.host },
                        server = Server(
                            host = updated.host,
                            port = updated.dtlsPort,
                            rawPort = updated.rawPort,
                            password = updated.password,
                        ),
                        provider = "vk",
                        authMode = "account",
                        dns = dns.split(",").map(String::trim).filter(String::isNotEmpty),
                    )
                    saveProfile(p)
                }
                _message.value = "Сервер установлен. Профиль готов."
            } else {
                _message.value = "Деплой не удался: ${result.error}"
            }
            onDone(result)
        }
    }

    fun createProfileFromHost(h: ManagedHost) {
        val p = Profile(
            name = h.name.ifBlank { h.host },
            server = Server(
                host = h.host,
                port = h.dtlsPort.takeIf { it > 0 } ?: 56000,
                rawPort = h.rawPort.takeIf { it > 0 } ?: 56003,
                password = h.password,
            ),
            provider = "vk",
            authMode = "account",
        )
        saveProfile(p)
        setActive(p.id)
        _message.value = "Профиль «${p.name}» создан и выбран"
    }

    fun refreshServerAdmin(host: ManagedHost) {
        viewModelScope.launch {
            _adminBusy.value = true
            _adminError.value = null
            val infoRes = withContext(Dispatchers.IO) { ServerAdminClient.fetchInfo(host) }
            val accRes = withContext(Dispatchers.IO) { ServerAdminClient.listAccess(host) }
            infoRes.onSuccess { _serverInfo.value = it }
            accRes.onSuccess { _accessList.value = it }
            val err = infoRes.exceptionOrNull() ?: accRes.exceptionOrNull()
            if (err != null) _adminError.value = err.message ?: "Ошибка Admin API"
            _adminBusy.value = false
        }
    }

    fun createServerAccess(
        host: ManagedHost,
        label: String,
        password: String,
        maxDevices: Int,
        protocols: List<String> = emptyList(),
        methods: List<String> = emptyList(),
        days: Int = 0,
    ) {
        viewModelScope.launch {
            _adminBusy.value = true
            val res = withContext(Dispatchers.IO) {
                ServerAdminClient.createAccess(host, label, password, maxDevices, protocols, methods, days)
            }
            res.onSuccess {
                _message.value = "Ключ создан"
                refreshServerAdmin(host)
            }.onFailure {
                _message.value = "Ошибка: ${it.message}"
                _adminBusy.value = false
            }
        }
    }

    fun updateServerAccess(
        host: ManagedHost,
        id: String,
        label: String? = null,
        password: String? = null,
        maxDevices: Int? = null,
        addDays: Int = 0,
        protocols: List<String>? = null,
        methods: List<String>? = null,
    ) {
        viewModelScope.launch {
            _adminBusy.value = true
            val res = withContext(Dispatchers.IO) {
                ServerAdminClient.updateAccess(
                    host = host,
                    id = id,
                    maxDevices = maxDevices,
                    addDays = addDays,
                    protocols = protocols,
                    methods = methods,
                    label = label,
                    password = password,
                )
            }
            res.onSuccess {
                _message.value = "Ключ обновлён"
                refreshServerAdmin(host)
            }.onFailure {
                _message.value = "Ошибка: ${it.message}"
                _adminBusy.value = false
            }
        }
    }

    fun removeServerDevice(host: ManagedHost, id: String, deviceId: String) {
        viewModelScope.launch {
            _adminBusy.value = true
            val res = withContext(Dispatchers.IO) { ServerAdminClient.removeDevice(host, id, deviceId) }
            _adminBusy.value = false
            res.onSuccess {
                _message.value = "Устройство отвязано"
                refreshServerAdmin(host)
            }.onFailure { _message.value = "Устройство: ${it.message}" }
        }
    }

    fun toggleServerAccess(host: ManagedHost, entry: AccessEntry) {
        viewModelScope.launch {
            _adminBusy.value = true
            val res = withContext(Dispatchers.IO) {
                ServerAdminClient.updateAccess(host, entry.id, disabled = !entry.disabled)
            }
            res.onSuccess { refreshServerAdmin(host) }
                .onFailure {
                    _message.value = "Ошибка: ${it.message}"
                    _adminBusy.value = false
                }
        }
    }

    fun extendServerAccess(host: ManagedHost, id: String, days: Int) {
        viewModelScope.launch {
            _adminBusy.value = true
            val res = withContext(Dispatchers.IO) {
                ServerAdminClient.updateAccess(host, id, addDays = days)
            }
            res.onSuccess {
                _message.value = "Продлено на $days дн."
                refreshServerAdmin(host)
            }.onFailure {
                _message.value = "Ошибка: ${it.message}"
                _adminBusy.value = false
            }
        }
    }

    fun deleteServerAccess(host: ManagedHost, id: String) {
        viewModelScope.launch {
            _adminBusy.value = true
            val res = withContext(Dispatchers.IO) { ServerAdminClient.deleteAccess(host, id) }
            res.onSuccess {
                _message.value = "Ключ удалён"
                refreshServerAdmin(host)
            }.onFailure {
                _message.value = "Ошибка: ${it.message}"
                _adminBusy.value = false
            }
        }
    }

    fun generateServerLink(
        host: ManagedHost,
        entry: AccessEntry,
        protocol: String = "qwdtt",
        method: String = "raw",
        provider: String = "",
        carrier: String = "",
        mode: String = "",
        onLink: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                ServerAdminClient.generateLink(
                    host = host,
                    password = entry.password,
                    name = entry.label.ifBlank { host.name.ifBlank { host.host } },
                    invite = active()?.invite.orEmpty(),
                    protocol = protocol,
                    method = method,
                    provider = provider,
                    carrier = carrier,
                    mode = mode,
                )
            }
            res.onSuccess(onLink).onFailure { _message.value = "Ошибка: ${it.message}" }
        }
    }

    fun restartServer(host: ManagedHost) {
        viewModelScope.launch {
            _adminBusy.value = true
            val res = withContext(Dispatchers.IO) { ServerAdminClient.restartServer(host) }
            _adminBusy.value = false
            res.onSuccess {
                _message.value = "Сервер перезапускается"
                refreshServerAdmin(host)
            }.onFailure { _message.value = "Перезапуск: ${it.message}" }
        }
    }

    fun resetServerDevices(host: ManagedHost, id: String) {
        viewModelScope.launch {
            _adminBusy.value = true
            val res = withContext(Dispatchers.IO) { ServerAdminClient.resetDevices(host, id) }
            _adminBusy.value = false
            res.onSuccess {
                _message.value = "Устройства ключа сброшены"
                refreshServerAdmin(host)
            }.onFailure { _message.value = "Сброс устройств: ${it.message}" }
        }
    }

    fun uninstallServer(host: ManagedHost, sshPassword: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            _deployLog.value = "Удаление сервера ${host.host}…"
            val res = withContext(Dispatchers.IO) {
                runCatching { SshDeployer.uninstall(getApplication(), host.copy(sshPassword = sshPassword.ifBlank { host.sshPassword })) }
            }
            val r = res.getOrNull()
            _deployLog.value = r?.log?.ifBlank { "Готово" } ?: "Ошибка: ${res.exceptionOrNull()?.message}"
            val ok = r?.ok == true
            if (ok) {
                saveHost(host.copy(adminToken = "", adminPin = "", version = ""))
                _message.value = "Сервер удалён"
            } else {
                _message.value = "Удаление не выполнено: ${r?.error ?: res.exceptionOrNull()?.message.orEmpty()}"
            }
            onDone(ok)
        }
    }

    fun loadServerLogs(host: ManagedHost) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { ServerAdminClient.fetchLogs(host) }
            res.onSuccess { _serverLogs.value = it }
                .onFailure { _message.value = "Логи сервера: ${it.message}" }
        }
    }

    fun runDiagnostics(ctx: Context) {
        val p = active()
        if (p == null || p.server.host.isBlank()) {
            _message.value = "Сначала выберите профиль с сервером"
            return
        }
        CoreController.runDiagnostics(ctx, p)
    }

    fun disconnect() {
        dev.framecraft.app.tunnel.ConnectionCooldown.arm()
        CoreController.stop(preserveError = false)
        _message.value = "Отключено"
    }
}
