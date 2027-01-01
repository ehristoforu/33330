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
        recoverCrashLog(app)
    }

    internal val store = FrameCraftStore(app)
    internal val _cfg = MutableStateFlow(store.load())
    val cfg: StateFlow<AppConfig> = _cfg

    init {
        initViewModel(app)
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
    internal val _rayLibrary = MutableStateFlow(XrayStore(app).loadLibrary())
    val rayLibrary: StateFlow<RayLibrary> = _rayLibrary
    internal val _rayNodes = MutableStateFlow<List<dev.framecraft.app.xray.XrayNode>>(emptyList())
    val rayNodes: StateFlow<List<dev.framecraft.app.xray.XrayNode>> = _rayNodes

    internal val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    val deployState: StateFlow<DeployState> = DeployEngine.state

    internal val _adminClients = MutableStateFlow<List<ManagedClient>>(emptyList())
    val adminClients: StateFlow<List<ManagedClient>> = _adminClients

    internal val _pings = MutableStateFlow<Map<String, String>>(emptyMap())
    val pings: StateFlow<Map<String, String>> = _pings

    internal val _pinging = MutableStateFlow<Set<String>>(emptySet())
    val pinging: StateFlow<Set<String>> = _pinging

    internal val _adminBusy = MutableStateFlow(false)
    val adminBusy: StateFlow<Boolean> = _adminBusy

    internal val _subscriptionBusy = MutableStateFlow<Set<String>>(emptySet())
    val subscriptionBusy: StateFlow<Set<String>> = _subscriptionBusy
    internal val subscriptionFailedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    internal val _adminError = MutableStateFlow<String?>(null)
    val adminError: StateFlow<String?> = _adminError

    fun clearMessage() { _message.value = null }

    fun notify(msg: String) { _message.value = msg }

    fun clearLogs() = CoreController.clearLogs()

    fun clearUnreadErrors() = CoreController.clearUnreadErrors()

    fun dismissFatalError() = CoreController.dismissFatalError()

    init {
        CoreController.onVkAuthRequired = { hash -> handleVkAuthRequired(hash) }
    }

    internal var authFetchJob: kotlinx.coroutines.Job? = null

    fun profilesForMode(mode: String = _cfg.value.settings.netMode): List<Profile> =
        _cfg.value.profiles.filter { it.compatibleWithMode(mode) }

    fun active(mode: String = _cfg.value.settings.netMode): Profile? {
        val c = _cfg.value
        if (mode == "base" || mode == "xray" || mode == "ray") return null
        val compatible = c.profiles.filter { it.compatibleWithMode(mode) }
        return compatible.firstOrNull { it.id == c.activeId } ?: compatible.firstOrNull()
    }

    fun effectiveProfile(p: Profile): Profile = store.effectiveProfile(p, _cfg.value)

    fun disconnect() {
        dev.framecraft.app.tunnel.ConnectionCooldown.arm()
        CoreController.stop(preserveError = false)
        _message.value = UiText.get(R.string.ui_otklyucheno)
    }

    fun refreshServerClients(host: ManagedHost) = refreshServerClientsImpl(host)
    fun createServerClient(host: ManagedHost, label: String, hashes: String, days: Int, maxDevices: Int, password: String, docUrl: String = "", onDone: (Boolean) -> Unit = {}) = createServerClientImpl(host, label, hashes, days, maxDevices, password, docUrl, onDone)
    fun updateServerClient(host: ManagedHost, client: ManagedClient, label: String, hashes: String, days: Int, maxDevices: Int, newPassword: String = "", disabled: Boolean? = null, onDone: (Boolean) -> Unit = {}) = updateServerClientImpl(host, client, label, hashes, days, maxDevices, newPassword, disabled, onDone)
    fun deleteServerClient(host: ManagedHost, client: ManagedClient) = deleteServerClientImpl(host, client)
    fun unbindServerClient(host: ManagedHost, client: ManagedClient, deviceId: String) = unbindServerClientImpl(host, client, deviceId)
    fun serverClientLink(host: ManagedHost, client: ManagedClient, onLink: (String) -> Unit) = serverClientLinkImpl(host, client, onLink)
    fun saveAuthToken(kind: String, token: String) = saveAuthTokenImpl(kind, token)
    fun clearAuthToken(kind: String) = clearAuthTokenImpl(kind)
    fun createVkCallForActive(onResult: (String?) -> Unit = {}) = createVkCallForActiveImpl(onResult)
    fun saveBridgeSet(set: dev.framecraft.app.data.BridgeSet) = saveBridgeSetImpl(set)
    fun deleteBridgeSet(id: String) = deleteBridgeSetImpl(id)
    fun saveAutoBridges(cache: dev.framecraft.app.data.AutoBridgeCache) = saveAutoBridgesImpl(cache)
    fun clearAutoBridges() = clearAutoBridgesImpl()
    fun setDnsAuto(enabled: Boolean) = setDnsAutoImpl(enabled)
    fun saveDnsAutoCache(cache: DnsAutoCache) = saveDnsAutoCacheImpl(cache)
    fun clearDnsAutoCache() = clearDnsAutoCacheImpl()
    fun refreshAutoDns(ctx: Context, onDone: (Boolean) -> Unit = {}) = refreshAutoDnsImpl(ctx, onDone)
    fun refreshAutoBridges(ctx: Context, onDone: (Boolean) -> Unit = {}) = refreshAutoBridgesImpl(ctx, onDone)
    fun addBridgeGroup(name: String, lines: List<String>) = addBridgeGroupImpl(name, lines)
    fun removeBridgeGroup(group: String) = removeBridgeGroupImpl(group)
    fun renameBridgeGroup(old: String, newName: String) = renameBridgeGroupImpl(old, newName)
    fun deleteProfile(id: String) = deleteProfileImpl(id)
    fun setActive(id: String) = setActiveImpl(id)
    fun saveHost(h: ManagedHost) = saveHostImpl(h)
    fun deleteHost(id: String) = deleteHostImpl(id)
    fun createServerGroup(name: String, host: String, sshPort: Int, sshUser: String, sshPassword: String, sshKey: String, keyPassword: String, sudoPassword: String, kinds: List<String>) : String = createServerGroupImpl(name, host, sshPort, sshUser, sshPassword, sshKey, keyPassword, sudoPassword, kinds)
    fun addServerProtocol(groupId: String, kind: String) : String? = addServerProtocolImpl(groupId, kind)
    fun serverProtocolError(groupId: String, kind: String) : String? = serverProtocolErrorImpl(groupId, kind)
    fun deployServer(h: ManagedHost, uninstall: Boolean = false, removeData: Boolean = false, onDone: (DeployOutcome) -> Unit = {}) = deployServerImpl(h, uninstall, removeData, onDone)
    fun cancelDeploy() = cancelDeployImpl()
    fun runDiagnostics(ctx: Context) = runDiagnosticsImpl(ctx)
    fun rerunProbes() = rerunProbesImpl()
    fun refreshProbeIp() = refreshProbeIpImpl()
    fun pingAllProfiles() = pingAllProfilesImpl()
    fun autoPickBestProfile() = autoPickBestProfileImpl()
    fun autoPickBestThenStart(onReady: () -> Unit) = autoPickBestThenStartImpl(onReady)
    fun pingProfile(p: Profile) = pingProfileImpl(p)
    fun pingBridge(p: Profile) = pingBridgeImpl(p)
    fun addFromLink(raw: String, passphrase: String = "") : Boolean = addFromLinkImpl(raw, passphrase)
    fun importSubscriptionUrl(url: String, passphrase: String = "", allowHttp: Boolean = false, onDone: (Boolean) -> Unit = {}) = importSubscriptionUrlImpl(url, passphrase, allowHttp, onDone)
    fun importDnsSubscription(url: String, allowHttp: Boolean, onDone: (Boolean) -> Unit = {}) = importDnsSubscriptionImpl(url, allowHttp, onDone)
    fun refreshDnsSubscription(id: String, onDone: (Boolean) -> Unit = {}) = refreshDnsSubscriptionImpl(id, onDone)
    fun removeDnsSubscription(id: String) = removeDnsSubscriptionImpl(id)
    fun setDnsSubscriptionAuto(id: String, enabled: Boolean) = setDnsSubscriptionAutoImpl(id, enabled)
    fun refreshDueDnsSubscriptions() = refreshDueDnsSubscriptionsImpl()
    fun startDnsScan(context: Context, profile: Profile?, resolvers: List<String>) = startDnsScanImpl(context, profile, resolvers)
    fun cancelDnsScan() = cancelDnsScanImpl()
    fun encodeProfile(p: Profile, passphrase: String = "") : String = encodeProfileImpl(p, passphrase)
    fun removeBuiltinDnsProfiles() = removeBuiltinDnsProfilesImpl()
    fun saveProfile(p: Profile) = saveProfileImpl(p)
    fun ensureXrayFresh(force: Boolean = false, blocking: Boolean = false, onDone: ((Boolean) -> Unit)? = null) = ensureXrayFreshImpl(force, blocking, onDone)
    fun refreshXray(force: Boolean = true, onDone: (Boolean) -> Unit = {}) = refreshXrayImpl(force, onDone)
    fun refreshRay(force: Boolean = true, onDone: (Boolean) -> Unit = {}) = refreshRayImpl(force, onDone)
    fun refreshRaySubscription(id: String, onDone: (Boolean) -> Unit = {}) = refreshRaySubscriptionImpl(id, onDone)
    fun reloadRayLibrary() = reloadRayLibraryImpl()
    fun exportRayLibrary() : String = exportRayLibraryImpl()
    fun importRayLibrary(raw: String) : Boolean = importRayLibraryImpl(raw)
    fun addRaySubscription(url: String, name: String = "", group: String = RayConfig.GROUP_AUTO, onDone: (Boolean) -> Unit = {}) = addRaySubscriptionImpl(url, name, group, onDone)
    fun removeRaySubscription(id: String) = removeRaySubscriptionImpl(id)
    fun setRaySubscriptionEnabled(id: String, enabled: Boolean) = setRaySubscriptionEnabledImpl(id, enabled)
    fun updateRaySubscription(id: String, name: String, group: String, intervalHours: Int) = updateRaySubscriptionImpl(id, name, group, intervalHours)
    fun addRayKeys(raw: String, name: String = "") : Boolean = addRayKeysImpl(raw, name)
    fun removeRayKey(id: String) = removeRayKeyImpl(id)
    fun setRayKeyEnabled(id: String, enabled: Boolean) = setRayKeyEnabledImpl(id, enabled)
    fun setXrayMode(mode: String) = setXrayModeImpl(mode)
    fun setXrayYandexProxy(enabled: Boolean) = setXrayYandexProxyImpl(enabled)
    fun setXrayAutoUpdate(enabled: Boolean) = setXrayAutoUpdateImpl(enabled)
    fun setRayUserMode(mode: String) = setRayUserModeImpl(mode)
    fun setRayEngine(engine: String) = setRayEngineImpl(engine)
    fun setRayProtection(protection: String) = setRayProtectionImpl(protection)
    fun setRayWarpTransport(transport: String) = setRayWarpTransportImpl(transport)
    fun setRayBalancer(balancer: String) = setRayBalancerImpl(balancer)
    fun setRaySelectedNode(fingerprint: String) = setRaySelectedNodeImpl(fingerprint)
    fun setRayCdnRotate(enabled: Boolean) = setRayCdnRotateImpl(enabled)
    fun setRayTlsFragment(enabled: Boolean) = setRayTlsFragmentImpl(enabled)
    fun setRayBlockQuic(enabled: Boolean) = setRayBlockQuicImpl(enabled)
    fun setRayCdnEdges(raw: String) = setRayCdnEdgesImpl(raw)
    fun setRayAutoExpected(value: Int) = setRayAutoExpectedImpl(value)
    fun setRayAutoTolerance(value: Int) = setRayAutoToleranceImpl(value)
    fun setRayAutoInterval(value: Int) = setRayAutoIntervalImpl(value)
    fun setRayUserAgent(raw: String) = setRayUserAgentImpl(raw)
    fun setRayHwid(enabled: Boolean) = setRayHwidImpl(enabled)
    fun setRayHwidId(raw: String) = setRayHwidIdImpl(raw)
    fun regenerateRayHwid() = regenerateRayHwidImpl()
    fun setRayFilterInclude(raw: String) = setRayFilterIncludeImpl(raw)
    fun setRayFilterExclude(raw: String) = setRayFilterExcludeImpl(raw)
    fun setRayFilterProtocols(raw: String) = setRayFilterProtocolsImpl(raw)
    fun setRayDropInsecure(enabled: Boolean) = setRayDropInsecureImpl(enabled)
    fun setRayRemoteDns(raw: String) = setRayRemoteDnsImpl(raw)
    fun setRayRouteRules(raw: String) = setRayRouteRulesImpl(raw)
    fun setRayMux(raw: String) = setRayMuxImpl(raw)
    fun setRayMuxCount(raw: Int) = setRayMuxCountImpl(raw)
    fun setRaySniff(enabled: Boolean) = setRaySniffImpl(enabled)
    fun setRayFakeDns(enabled: Boolean) = setRayFakeDnsImpl(enabled)
    fun setRayAutoStrategy(raw: String) = setRayAutoStrategyImpl(raw)
    fun setRayAutoTiers(raw: String) = setRayAutoTiersImpl(raw)
    fun setRayAutoBalance(enabled: Boolean) = setRayAutoBalanceImpl(enabled)
    fun setRayAutoBalanceMode(raw: String) = setRayAutoBalanceModeImpl(raw)
    fun setRayAutoMaxRttMs(raw: Int) = setRayAutoMaxRttMsImpl(raw)
    fun setRayAutoPinnedNode(raw: String) = setRayAutoPinnedNodeImpl(raw)
    fun setRayAutoConnectivityUrl(raw: String) = setRayAutoConnectivityUrlImpl(raw)
    fun setRayAutoStallCheck(enabled: Boolean) = setRayAutoStallCheckImpl(enabled)
    fun setTorTransport(v: String) = setTorTransportImpl(v)
    fun setTorBridges(v: String) = setTorBridgesImpl(v)
    fun setTorExit(v: String) = setTorExitImpl(v)
    fun setHaptics(enabled: Boolean) = setHapticsImpl(enabled)
    fun setTorCustomBridgeSet(id: String) = setTorCustomBridgeSetImpl(id)
    fun updateSettings(transform: (AppSettings) -> AppSettings) = updateSettingsImpl(transform)
    fun exportSettingsBackup() : String = exportSettingsBackupImpl()
    fun importSettingsBackup(raw: String) : String = importSettingsBackupImpl(raw)
    fun resetSettingsToDefaults() = resetSettingsToDefaultsImpl()
    fun autoRefreshTgRemote(ctx: Context) = autoRefreshTgRemoteImpl(ctx)
    fun refreshTgRemote(ctx: Context, fetch: Boolean = true, check: Boolean = true, onDone: (Boolean) -> Unit = {}) = refreshTgRemoteImpl(ctx, fetch, check, onDone)
    fun cancelTgRemote() = cancelTgRemoteImpl()
    fun setNetMode(mode: String) = setNetModeImpl(mode)
    fun setTheme(theme: String) = setThemeImpl(theme)
    fun setPalette(palette: String) = setPaletteImpl(palette)
    fun setDynamicColor(enabled: Boolean) = setDynamicColorImpl(enabled)
    fun setLogLevel(level: String) = setLogLevelImpl(level)
}
