package dev.framecraft.app.xray
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.mirrly.tgproxy.service.masque.MasqueServiceCallback
import dev.framecraft.app.carrier.SocksProbe
import dev.framecraft.app.connect.RayWarpBridge
import dev.framecraft.app.data.AppSettings
import java.net.ServerSocket
import java.util.UUID

data class XraySession(
    val launch: XrayLaunch,
    val group: String,
    val probeIndex: Int,
    val label: String,
    val nodes: List<XrayNode> = emptyList(),
    val options: RayBuildOptions = RayBuildOptions(),
)

object XrayRuntime {
    fun allocatePort(): Int = ServerSocket(0).use { it.localPort }

    fun freshCredentials(): Pair<String, String> =
        UUID.randomUUID().toString() to UUID.randomUUID().toString()

    fun currentGroup(settings: AppSettings, wifiNetwork: Boolean): String =
        if (RayConfig.normalizeUserMode(settings.rayUserMode) == RayConfig.USER_MANUAL) {
            XrayCatalog.GROUP_CUSTOM
        } else {
            XrayCatalog.groupForMode(settings.xrayMode, wifiNetwork)
        }

    private fun syncedCache(context: Context): Pair<XrayCache, RayLibrary> {
        val store = XrayStore(context)
        var cache = store.load()
        var library = store.loadLibrary()
        val synced = RayLibrarySync.syncLibrary(cache, library)
        if (synced.nodes != cache.nodes) {
            store.save(synced)
            cache = synced
        }
        val keyCounts = synced.nodes.filter { it.group == XrayCatalog.GROUP_CUSTOM && it.source.startsWith("key:") }
            .groupingBy { it.source }.eachCount()
        val updatedLib = library.copy(keys = library.keys.map { it.copy(nodeCount = keyCounts[RayNodePool.keySource(it.id)] ?: 0) })
        if (updatedLib != library) {
            store.saveLibrary(updatedLib)
            library = updatedLib
        }
        return cache to library
    }

    private fun prepareNodes(context: Context, settings: AppSettings, wifiNetwork: Boolean, forceRefresh: Boolean, onLog: (String) -> Unit): Pair<List<XrayNode>, String> {
        var (cache, library) = syncedCache(context)
        val now = System.currentTimeMillis()
        if (forceRefresh || RayNodePool.needsRefresh(cache, library, settings, wifiNetwork, now)) {
            onLog(UiText.get(R.string.ui_obnovlenie_spiskov_038d54))
            val outcome = XrayScheduler.refreshRayBlocking(context, settings, wifiNetwork, force = forceRefresh)
            cache = outcome.result.cache
            library = outcome.library
        }
        var nodes = RayNodePool.available(cache, library, settings, wifiNetwork)
        if (nodes.isEmpty() && !forceRefresh) {
            val outcome = XrayScheduler.refreshRayBlocking(context, settings, wifiNetwork, force = true)
            cache = outcome.result.cache
            library = outcome.library
            nodes = RayNodePool.available(cache, library, settings, wifiNetwork)
        }
        require(nodes.isNotEmpty()) {
            if (RayConfig.normalizeUserMode(settings.rayUserMode) == RayConfig.USER_MANUAL) {
                UiText.get(R.string.ui_net_dostupnyh_klyuchey_dobavte_podpisku_ili_klyu)
            } else {
                UiText.get(R.string.ui_net_podhodyaschih_klyuchey)
            }
        }
        val group = currentGroup(settings, wifiNetwork)
        return nodes to group
    }

    private fun buildOptions(
        context: Context,
        settings: AppSettings,
        masqueCallback: MasqueServiceCallback?,
        onLog: (String) -> Unit,
    ): RayBuildOptions {
        var chainPort = 0
        when (RayConfig.normalizeProtection(settings.rayProtection)) {
            RayConfig.PROTECT_WARP -> {
                val port = RayWarpBridge.start(context, settings, masqueCallback).getOrThrow()
                chainPort = port
                onLog(UiText.get(R.string.ui_zaschita_warp_127_0_0_1, RayConfig.warpTransportLabel(settings.rayWarpTransport), port))
            }
            RayConfig.PROTECT_CDN -> onLog(UiText.get(R.string.ui_zaschita_cdn_cf))
            else -> Unit
        }
        val options = RayBuildOptions(
            engine = RayConfig.normalizeEngine(settings.rayEngine),
            balancer = RayConfig.normalizeBalancer(settings.rayBalancer),
            selectedFingerprint = if (RayConfig.normalizeBalancer(settings.rayBalancer) == RayConfig.BALANCER_MANUAL) {
                settings.raySelectedNode.trim()
            } else "",
            chainPort = chainPort,
            tlsFragment = settings.rayTlsFragment,
            blockQuic = settings.rayBlockQuic,
            autoExpected = RayConfig.normalizeAutoExpected(settings.rayAutoExpected),
            autoToleranceMs = RayConfig.normalizeAutoTolerance(settings.rayAutoTolerance),
            autoIntervalSec = RayConfig.normalizeAutoInterval(settings.rayAutoIntervalSec),
            remoteDns = settings.rayRemoteDns,
            routeRules = settings.rayRouteRules,
            mux = settings.rayMux,
            muxCount = settings.rayMuxCount,
            sniff = settings.raySniff,
            fakeDns = settings.rayFakeDns,
            autoStrategy = settings.rayAutoStrategy,
            autoTiers = settings.rayAutoTiers,
            autoBalance = settings.rayAutoBalance,
            autoBalanceMode = settings.rayAutoBalanceMode,
            autoMaxRttMs = settings.rayAutoMaxRttMs,
            autoPinnedFingerprint = settings.rayAutoPinnedNode,
            autoConnectivityUrl = settings.rayAutoConnectivityUrl,
            autoStallCheck = settings.rayAutoStallCheck,
        )
        return options
    }

    private fun protectNodes(nodes: List<XrayNode>, settings: AppSettings, onLog: (String) -> Unit): List<XrayNode> {
        if (RayConfig.normalizeProtection(settings.rayProtection) != RayConfig.PROTECT_CDN) return nodes
        if (!settings.rayCdnRotate) return nodes
        val customEdges = RayCdn.parseEdges(settings.rayCdnEdges)
        val expanded = if (customEdges.isNotEmpty()) RayCdn.expand(nodes, edges = customEdges) else RayCdn.expand(nodes)
        if (expanded.size != nodes.size) onLog(UiText.get(R.string.ui_cdn_cf_uzlov, nodes.size, expanded.size))
        return expanded
    }

    fun start(
        context: Context,
        settings: AppSettings,
        wifiNetwork: Boolean,
        forceRefresh: Boolean = false,
        masqueCallback: MasqueServiceCallback? = null,
        onLog: (String) -> Unit = {},
        onBalancer: (Int, Int) -> Unit = { _, _ -> },
    ): Result<XraySession> = runCatching {
        require(!XrayScheduler.FROZEN) { UiText.get(R.string.ui_rezhim_ray_zamorozhen) }
        val (nodes, group) = prepareNodes(context, settings, wifiNetwork, forceRefresh, onLog)
        val options = buildOptions(context, settings, masqueCallback, onLog)
        val protectedNodes = protectNodes(nodes, settings, onLog)
        val socksPort = allocatePort()
        val (username, password) = freshCredentials()
        val probeIndex = XrayStore(context).loadProbeIndex()
        val probeUrl = XrayProbeSelector.urlAt(probeIndex)
        val generated = XrayConfigBuilder.build(
            protectedNodes, probeUrl, socksPort, username, password, null, options,
        ).getOrThrow()
        val dnsServers = systemDnsServers(context)
        val launchResult = XrayRunner.start(context, generated, dnsServers, onLog, onBalancer)
        val launch = launchResult.getOrElse { failure ->
            RayWarpBridge.stop()
            error(failure.message ?: UiText.get(R.string.ui_yadro_ne_zapustilos))
        }
        val ready = SocksProbe.waitReady(socksPort, username, password, READY_TIMEOUT_MS) { launch.isAlive() }
        if (!ready) {
            val reason = launch.lastError.ifBlank { UiText.get(R.string.ui_yadro_ne_zapustilos) }
            runCatching { launch.close() }
            RayWarpBridge.stop()
            error(reason)
        }
        val label = when {
            RayConfig.normalizeUserMode(settings.rayUserMode) == RayConfig.USER_MANUAL -> UiText.get(R.string.ui_vruchnuyu)
            else -> XrayCatalog.groupLabel(group)
        }
        XraySession(launch, group, probeIndex, label, protectedNodes, options)
    }.onFailure { RayWarpBridge.stop() }

    fun switchProbe(
        context: Context,
        current: XraySession,
        probeIndex: Int,
        onLog: (String) -> Unit = {},
        onBalancer: (Int, Int) -> Unit = { _, _ -> },
    ): Result<XraySession> = runCatching {
        val nodes = current.nodes.filter { it.engine == XrayCatalog.ENGINE_XRAY || it.engine == XrayCatalog.ENGINE_SINGBOX }
        require(nodes.isNotEmpty()) { UiText.get(R.string.ui_net_podhodyaschih_klyuchey) }
        val port = current.launch.socksPort
        val username = current.launch.username
        val password = current.launch.password
        val probeUrl = XrayProbeSelector.urlAt(probeIndex)
        val generated = XrayConfigBuilder.build(
            nodes, probeUrl, port, username, password, null, current.options,
        ).getOrThrow()
        current.launch.close()
        val dnsServers = systemDnsServers(context)
        val launch = XrayRunner.start(context, generated, dnsServers, onLog, onBalancer).getOrThrow()
        val ready = SocksProbe.waitReady(port, username, password, READY_TIMEOUT_MS) { launch.isAlive() }
        if (!ready) {
            val reason = launch.lastError.ifBlank { UiText.get(R.string.ui_yadro_ne_zapustilos) }
            runCatching { launch.close() }
            error(reason)
        }
        current.copy(launch = launch, probeIndex = probeIndex)
    }

    internal fun systemDnsServers(context: Context): List<String> {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (cm != null) {
            val candidates = ArrayList<android.net.Network>()
            cm.activeNetwork?.let { candidates += it }
            runCatching { candidates += cm.allNetworks.toList() }
            for (network in candidates) {
                val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull() ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                val props = runCatching { cm.getLinkProperties(network) }.getOrNull() ?: continue
                val servers = props.dnsServers.mapNotNull { it.hostAddress }
                val gateways = props.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress }
                val usable = (servers + gateways).map { it.substringBefore('%') }
                    .filter { it.isNotBlank() && it != "127.0.0.1" && it != "::1" && it != "198.18.0.2" }
                    .filterNot { it.startsWith("fe80:", ignoreCase = true) }
                    .distinct()
                if (usable.isNotEmpty()) return usable
            }
        }
        return listOf("1.1.1.1", "8.8.8.8")
    }

    fun stop() {
        RayWarpBridge.stop()
        XrayRunner.stop()
    }

    const val READY_TIMEOUT_MS = 25_000L
}
