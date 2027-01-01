package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.carrier.CarrierManager
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.LanternEngine
import dev.framecraft.app.connect.WarpEngine
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import dev.framecraft.app.carrier.TotsRunner
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.registerNetworkCallback() {
    if (netCallback != null) return
    val cm = getSystemService(ConnectivityManager::class.java) ?: return
    val cb = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (stopping || userStopped || isVpnNetwork(network)) return
            runCatching { refreshNetwork() }
        }

        override fun onLost(network: Network) {
            if (stopping || userStopped || isVpnNetwork(network)) return
            runCatching { refreshNetwork() }
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (stopping || userStopped || isVpnNetwork(network)) return
            runCatching { refreshNetwork() }
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) {
            if (stopping || userStopped || isVpnNetwork(network)) return
            runCatching { refreshNetwork() }
        }

        override fun onUnavailable() {
            if (stopping || userStopped) return
            runCatching { refreshNetwork() }
        }
    }
    val request = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        .build()
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            cm.registerBestMatchingNetworkCallback(request, cb, mainHandler)
        } else {
            cm.registerNetworkCallback(request, cb)
        }
    }
    netCallback = cb
}

internal fun FrameCraftVpnService.transportKey(network: Network?): String {
    if (network == null) return ""
    val cm = getSystemService(ConnectivityManager::class.java) ?: return "${network.hashCode()}:0"
    val c = cm.getNetworkCapabilities(network) ?: return "${network.hashCode()}:0"
    val t = when {
        c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 4
        c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 3
        c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 2
        else -> 1
    }
    return "${network.hashCode()}:$t"
}

internal fun FrameCraftVpnService.refreshNetwork() {
    synchronized(networkLock) {
    val best = physicalNetwork()
    if (best == null) {
        if (defaultNetwork != null) {
            defaultNetwork = null
            lastNetKey = ""
            underlyingGen += 1
            if (masqueActive()) {
                runCatching { MasqueNativeEngine.nativeNotifyNetworkChanged(underlyingGen) }
            }
            if (!systemUnderlying()) runCatching { setUnderlyingNetworks(null) }
        }
        lastLinkKey = ""
        if (!networkDown) {
            networkDown = true
            CoreController.log(UiText.get(R.string.ui_net_set_propala_zhdu_vosstanovleniya))
            runCatching { TgProxy.onNetworkChanged() }
            if (activeModeKey == BaseModeCatalog.MOZILLA) notifyMozillaNetwork(false)
        }
        return
    }
    val key = transportKey(best)
    val wasDown = networkDown
    val prev = lastNetKey
    val cm = getSystemService(ConnectivityManager::class.java)
    val lp = runCatching { cm?.getLinkProperties(best) }.getOrNull()
    val linkKey = lp?.let { prop ->
        val dns = prop.dnsServers.joinToString(",") { it.hostAddress.orEmpty() }
        "${prop.interfaceName.orEmpty()}:$dns"
    }.orEmpty()
    val linkChanged = prev.isNotEmpty() && lastLinkKey.isNotBlank() && lastLinkKey != linkKey
    defaultNetwork = best
    lastNetKey = key
    lastLinkKey = linkKey
    if (!systemUnderlying()) runCatching { setUnderlyingNetworks(arrayOf(best)) }
    networkDown = false
    if (prev.isNotEmpty() && prev == key && !wasDown && !linkChanged) return
    if (prev.isEmpty() && !wasDown) return
    val reason = when {
        prev.isEmpty() || wasDown -> UiText.get(R.string.ui_set_vernulas)
        prev.substringAfter(':') != key.substringAfter(':') -> UiText.get(R.string.ui_smena_seti_wi_fi_mobilnaya)
        linkChanged -> UiText.get(R.string.ui_set_parametry_podklyucheniya)
        else -> UiText.get(R.string.ui_set_izmenilas)
    }
    underlyingGen += 1
    if (masqueActive()) {
        runCatching { MasqueNativeEngine.nativeNotifyNetworkChanged(underlyingGen) }
    }
    CoreController.log("[net] $reason")
    runCatching { TgProxy.onNetworkChanged() }
    runCatching { ProbeRunner.onNetworkChanged() }
    if (activeModeKey == BaseModeCatalog.MOZILLA && modeOn) {
        notifyMozillaNetwork(true)
    } else {
        scheduleNetworkSettle(reason)
    }
    }
}

internal fun FrameCraftVpnService.scheduleNetworkSettle(reason: String) {
    val gen = ++netGen
    thread(name = "framecraft-net-settle", isDaemon = true) {
        if (!sleepQuietly(2200)) return@thread
        if (stopping || userStopped || gen != netGen) return@thread
        runCatching { handleNetworkSettle(reason) }
    }
}

internal fun FrameCraftVpnService.handleNetworkSettle(reason: String) {
    val s = currentSettings()
    if (!s.keepConnected) return
    val rayMode = s.netMode == "ray" || s.netMode == "xray"
    val torMode = s.netMode == "tor" || torProfile?.carrier == "tor"
    if (torMode) {
        if (hevOn) {
            if (dev.framecraft.app.tor.TorEngine.probe() != null) reconnectTor(UiText.get(R.string.ui_set_3857fe, reason))
        } else if (!reconnecting && reconnectThread?.isAlive != true) {
            scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
        }
        return
    }
    if (rayMode) {
        if (hevOn || xraySession != null) {
            scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
        } else if (!reconnecting && reconnectThread?.isAlive != true) {
            scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
        }
        return
    }
    if (s.netMode == "base") {
        if (baseOn || BaseEngine.isRunning()) {
            reconnectBase(UiText.get(R.string.ui_set_3857fe, reason))
        } else if (modeOn && masqueSession) {
            runCatching { MasqueNativeEngine.nativeNotifyNetworkChanged(underlyingGen) }
            runCatching { MasqueNativeEngine.nativeRequestRecovery() }
        } else if (modeOn && WarpEngine.isRunning()) {
            WarpEngine.stop()
            scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
        } else if (activeMode(s) == BaseModeCatalog.AETHER && (hevOn || aetherLaunch?.process?.isAlive == true)) {
            scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
        } else if (activeMode(s) == BaseModeCatalog.MOZILLA && (hevOn || modeOn)) {
            notifyMozillaNetwork(true)
        } else if (activeMode(s) == BaseModeCatalog.PSIPHON && (hevOn || modeOn)) {
            scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
        } else if (activeMode(s) == BaseModeCatalog.LANTERN && modeOn && !LanternEngine.isRunning) {
            scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
        }
        return
    }
    if (CoreController.isRunning() || CarrierManager.isRunning() || TotsRunner.isRunning() || hevOn || tun != null) {
        scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
    }
}
