package dev.framecraft.app.base

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import java.net.Inet4Address
import java.net.Inet6Address
import java.util.concurrent.atomic.AtomicLong

data class PhysicalNetworkSnapshot(
    val network: Network? = null,
    val generation: Long = 1L,
    val isMobile: Boolean = false,
    val ipv6Only: Boolean = false,
    val familyMask: Int = 1,
    val networkKey: String = "default",
)

class PhysicalNetworkTracker(
    context: Context,
    private val onHandover: (PhysicalNetworkSnapshot) -> Unit,
    private val onOffline: () -> Unit,
) {
    private val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val lock = Any()

    @Volatile private var lastHandle: Long = -1L
    @Volatile private var wasOffline = false
    @Volatile private var registered = false

    @Volatile
    var currentSnapshot: PhysicalNetworkSnapshot = query(bump = false)
        private set

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refresh(null)
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refresh(null)
        override fun onLinkPropertiesChanged(network: Network, props: LinkProperties) = refresh(null)
        override fun onLost(network: Network) = refresh(network)
    }

    fun start() {
        synchronized(lock) {
            if (registered) return
            val manager = cm ?: return
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            runCatching {
                manager.registerNetworkCallback(request, callback)
                registered = true
            }
            val initial = query(bump = false)
            currentSnapshot = initial
            wasOffline = initial.network == null
        }
    }

    fun stop() {
        synchronized(lock) {
            if (!registered) return
            runCatching { cm?.unregisterNetworkCallback(callback) }
            registered = false
        }
    }

    private fun refresh(lost: Network?) {
        var handover: PhysicalNetworkSnapshot? = null
        var offline = false
        synchronized(lock) {
            val previous = lastHandle
            val next = query(bump = false, excluded = lost)
            val handle = next.network?.networkHandle ?: -1L
            if (next.network == null) {
                lastHandle = -1L
                currentSnapshot = next
                if (!wasOffline) {
                    wasOffline = true
                    offline = true
                }
            } else if (handle != previous) {
                wasOffline = false
                lastHandle = handle
                val bumped = next.copy(generation = generationCounter.incrementAndGet())
                currentSnapshot = bumped
                handover = bumped
            } else {
                wasOffline = false
                currentSnapshot = next.copy(generation = currentSnapshot.generation)
            }
        }
        if (offline) onOffline() else handover?.let(onHandover)
    }

    private fun query(bump: Boolean, excluded: Network? = null): PhysicalNetworkSnapshot {
        val manager = cm
        val chosen = findBestPhysicalNetwork(manager, excluded)
        val caps = chosen?.let { manager?.getNetworkCapabilities(it) }
        val lp = chosen?.let { manager?.getLinkProperties(it) }
        val isMobile = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        var hasV4 = false
        var hasV6 = false
        lp?.linkAddresses?.forEach { link ->
            val addr = link.address
            if (addr is Inet4Address && !addr.isLoopbackAddress) hasV4 = true
            if (addr is Inet6Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) hasV6 = true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && lp?.nat64Prefix != null) hasV4 = true
        val mask = when {
            hasV4 && hasV6 -> 7
            hasV6 -> 6
            hasV4 -> 5
            else -> 1
        }
        lastHandle = chosen?.networkHandle ?: -1L
        val generation = if (bump) generationCounter.incrementAndGet() else generationCounter.get()
        val key = "${if (isMobile) "cell" else "wifi"}_${chosen?.networkHandle ?: 0L}"
        return PhysicalNetworkSnapshot(chosen, generation, isMobile, hasV6 && !hasV4, mask, key)
    }

    companion object {
        private val generationCounter = AtomicLong(1L)

        fun nextGeneration(): Long = generationCounter.incrementAndGet()
        fun currentGeneration(): Long = generationCounter.get()

        fun findBestPhysicalNetwork(
            cm: ConnectivityManager?,
            excluded: Network? = null,
        ): Network? {
            if (cm == null) return null
            var validWifi: Network? = null
            var validCell: Network? = null
            var fallback: Network? = null
            @Suppress("DEPRECATION")
            for (net in cm.allNetworks) {
                if (excluded != null && net == excluded) continue
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
                val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                when {
                    validated && wifi -> if (validWifi == null) validWifi = net
                    validated && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                        if (validCell == null) validCell = net
                    }
                    fallback == null -> fallback = net
                }
            }
            return validWifi ?: validCell ?: fallback
        }

        fun detectActiveLink(context: Context): Pair<Boolean, Boolean> {
            val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
            val net = findBestPhysicalNetwork(cm) ?: return false to false
            val caps = cm?.getNetworkCapabilities(net)
            val lp = cm?.getLinkProperties(net)
            val isMobile = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
            var hasV4 = false
            var hasV6 = false
            lp?.linkAddresses?.forEach { link ->
                val addr = link.address
                if (addr is Inet4Address && !addr.isLoopbackAddress) hasV4 = true
                if (addr is Inet6Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) hasV6 = true
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && lp?.nat64Prefix != null) hasV4 = true
            return isMobile to (hasV6 && !hasV4)
        }

        fun hasPhysicalLink(context: Context): Boolean {
            val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
            return findBestPhysicalNetwork(cm) != null
        }
    }
}
