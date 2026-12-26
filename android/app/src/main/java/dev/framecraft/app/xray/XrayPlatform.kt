package dev.framecraft.app.xray

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicBoolean

class XrayPlatformWatcher private constructor(
    private val cm: ConnectivityManager,
    private val file: File,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val lock = Any()
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refresh()
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refresh()
        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = refresh()
        override fun onUnavailable() = refresh()
    }

    init {
        refresh()
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm.registerNetworkCallback(request, callback) }
    }

    private fun refresh() {
        if (closed.get()) return
        synchronized(lock) {
            if (closed.get()) return
            runCatching { XrayPlatformSnapshot.writeSnapshot(cm, file) }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    companion object {
        fun start(context: Context, file: File): XrayPlatformWatcher? {
            val cm = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull() ?: return null
            return runCatching { XrayPlatformWatcher(cm, file) }.getOrNull()
        }
    }
}

internal object XrayPlatformSnapshot {
    private data class Entry(
        val caps: NetworkCapabilities,
        val props: LinkProperties,
        val iface: NetworkInterface?,
    )

    fun write(context: Context, file: File): Boolean {
        val cm = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull() ?: return false
        return runCatching { XrayPlatformSnapshot.writeSnapshot(cm, file) }.isSuccess
    }

    fun writeSnapshot(cm: ConnectivityManager, file: File) {
        val entries = LinkedHashMap<String, Entry>()
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            val props = cm.getLinkProperties(network) ?: continue
            val name = props.interfaceName?.takeIf { it.isNotBlank() } ?: continue
            val iface = runCatching { NetworkInterface.getByName(name) }.getOrNull()
            val entry = Entry(caps, props, iface)
            val existing = entries[name]
            if (existing == null || score(entry) > score(existing)) entries[name] = entry
        }
        val active = runCatching { cm.activeNetwork }.getOrNull()
        val activeName = runCatching { active?.let { cm.getLinkProperties(it)?.interfaceName } }.getOrNull()
        val defaultEntry = activeName?.let { entries[it] } ?: entries.values.maxByOrNull { score(it) }
        val interfaces = JSONArray()
        entries.forEach { (name, entry) -> interfaces.put(interfaceJson(name, entry)) }
        val root = JSONObject().put("interfaces", interfaces)
        root.put("default", defaultEntry?.let { entry ->
            val name = entry.props.interfaceName.orEmpty()
            JSONObject()
                .put("name", name)
                .put("index", indexOf(name, entry.iface))
                .put("dns", dnsStrings(entry.props.dnsServers.mapNotNull { it.hostAddress }))
                .put("gateways", gateways(entry.props))
                .put("type", typeOf(entry.caps))
                .put("metered", metered(entry.caps))
        } ?: JSONObject.NULL)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(root.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(root.toString(), Charsets.UTF_8)
            runCatching { tmp.delete() }
        }
    }

    private fun interfaceJson(name: String, entry: Entry): JSONObject {
        val iface = entry.iface
        val addresses = JSONArray()
        runCatching {
            entry.props.linkAddresses.forEach { address ->
                val host = address.address.hostAddress?.substringBefore('%') ?: return@forEach
                addresses.put("$host/${address.prefixLength}")
            }
        }
        var flags = 0x41
        if (iface != null) {
            if (iface.isLoopback) flags = flags or 0x8
            if (iface.isPointToPoint) flags = flags or 0x10
            if (runCatching { iface.supportsMulticast() }.getOrDefault(false)) flags = flags or 0x1000
        }
        return JSONObject()
            .put("name", name)
            .put("index", indexOf(name, iface))
            .put("mtu", iface?.let { runCatching { it.mtu }.getOrNull() } ?: 1500)
            .put("addresses", addresses)
            .put("dns", dnsStrings(entry.props.dnsServers.mapNotNull { it.hostAddress }))
            .put("gateways", gateways(entry.props))
            .put("type", typeOf(entry.caps))
            .put("flags", flags)
            .put("metered", metered(entry.caps))
    }

    private fun indexOf(name: String, iface: NetworkInterface?): Int {
        iface?.let { runCatching { it.index }.getOrNull() }?.takeIf { it > 0 }?.let { return it }
        runCatching { File("/sys/class/net/$name/ifindex").readText().trim().toInt() }
            .getOrNull()?.takeIf { it > 0 }?.let { return it }
        return 1000 + (name.hashCode() and 0x7fff)
    }

    private fun dnsStrings(values: List<String>): JSONArray =
        strings(values.map { it.substringBefore('%') }.filterNot { it.startsWith("fe80:", ignoreCase = true) })

    private fun strings(values: List<String>): JSONArray {
        val out = JSONArray()
        values.map { it.substringBefore('%').trim() }.filter { it.isNotBlank() }.distinct().forEach { out.put(it) }
        return out
    }

    private fun gateways(props: LinkProperties): JSONArray =
        strings(props.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress })

    private fun typeOf(caps: NetworkCapabilities): Int = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 0
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 1
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 2
        else -> 3
    }

    private fun metered(caps: NetworkCapabilities): Boolean =
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)

    private fun score(entry: Entry): Int {
        var score = 0
        when (typeOf(entry.caps)) {
            0 -> score += 30
            2 -> score += 25
            1 -> score += 10
        }
        if (entry.caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) score += 20
        if (!metered(entry.caps)) score += 5
        if (entry.iface != null) score += 5
        return score
    }
}
