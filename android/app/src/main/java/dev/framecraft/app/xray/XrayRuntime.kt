package dev.framecraft.app.xray

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.carrier.SocksProbe
import dev.framecraft.app.data.AppSettings
import java.net.ServerSocket
import java.util.UUID

data class XraySession(
    val launch: XrayLaunch,
    val group: String,
    val probeIndex: Int,
    val label: String,
)

object XrayRuntime {
    fun allocatePort(): Int = ServerSocket(0).use { it.localPort }

    fun freshCredentials(): Pair<String, String> =
        UUID.randomUUID().toString() to UUID.randomUUID().toString()

    fun currentGroup(settings: AppSettings, wifiNetwork: Boolean): String =
        XrayCatalog.groupForMode(settings.xrayMode, wifiNetwork)

    fun start(
        context: Context,
        settings: AppSettings,
        wifiNetwork: Boolean,
        forceRefresh: Boolean = false,
        onLog: (String) -> Unit = {},
        onBalancer: (Int, Int) -> Unit = { _, _ -> },
    ): Result<XraySession> = runCatching {
        val group = currentGroup(settings, wifiNetwork)
        val store = XrayStore(context)
        var cache = store.load()
        var nodes = cache.nodesFor(group)
        if (nodes.isEmpty() || forceRefresh || cache.stale(group, System.currentTimeMillis())) {
            val result = XrayScheduler.refreshBlocking(context, setOf(group), settings.xrayYandexProxy)
            cache = result.cache
            nodes = cache.nodesFor(group)
        }
        require(nodes.isNotEmpty()) { "нет подходящих ключей" }
        val socksPort = allocatePort()
        val (username, password) = freshCredentials()
        val probeIndex = store.loadProbeIndex()
        val probeUrl = XrayProbeSelector.urlAt(probeIndex)
        val generated = XrayConfigBuilder.build(nodes, probeUrl, socksPort, username, password).getOrThrow()
        val dnsServers = systemDnsServers(context)
        val launch = XrayRunner.start(context, generated, dnsServers, onLog, onBalancer).getOrThrow()
        val ready = SocksProbe.waitReady(socksPort, username, password, READY_TIMEOUT_MS) { launch.isAlive() }
        if (!ready) {
            val reason = launch.lastError.ifBlank { "ядро не запустилось" }
            runCatching { launch.close() }
            error(reason)
        }
        XraySession(launch, group, probeIndex, XrayCatalog.groupLabel(group))
    }

    fun switchProbe(
        context: Context,
        current: XraySession,
        probeIndex: Int,
        onLog: (String) -> Unit = {},
        onBalancer: (Int, Int) -> Unit = { _, _ -> },
    ): Result<XraySession> = runCatching {
        val group = current.group
        val cache = XrayStore(context).load()
        val nodes = cache.nodesFor(group)
        require(nodes.isNotEmpty()) { "нет подходящих ключей" }
        val port = current.launch.socksPort
        val username = current.launch.username
        val password = current.launch.password
        val probeUrl = XrayProbeSelector.urlAt(probeIndex)
        val generated = XrayConfigBuilder.build(nodes, probeUrl, port, username, password).getOrThrow()
        current.launch.close()
        val dnsServers = systemDnsServers(context)
        val launch = XrayRunner.start(context, generated, dnsServers, onLog, onBalancer).getOrThrow()
        val ready = SocksProbe.waitReady(port, username, password, READY_TIMEOUT_MS) { launch.isAlive() }
        if (!ready) {
            val reason = launch.lastError.ifBlank { "ядро не запустилось" }
            runCatching { launch.close() }
            error(reason)
        }
        XraySession(launch, group, probeIndex, XrayCatalog.groupLabel(group))
    }

    private fun systemDnsServers(context: Context): List<String> {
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
        XrayRunner.stop()
    }

    const val READY_TIMEOUT_MS = 25_000L
}
