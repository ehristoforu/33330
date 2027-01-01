package dev.framecraft.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.provider.Settings
import java.net.InetAddress
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object SystemDnsPolicy {
    private const val PRIVATE_DNS_MODE = "private_dns_mode"
    private const val PRIVATE_DNS_SPECIFIER = "private_dns_specifier"
    private const val MODE_HOSTNAME = "hostname"

    fun strictPrivateDnsHostname(context: Context): String {
        val app = context.applicationContext ?: context
        val resolver = app.contentResolver
        val mode = runCatching { Settings.Global.getString(resolver, PRIVATE_DNS_MODE) }
            .getOrNull().orEmpty().trim()
        val specifier = runCatching { Settings.Global.getString(resolver, PRIVATE_DNS_SPECIFIER) }
            .getOrNull().orEmpty().trim()
        if (mode == MODE_HOSTNAME) return specifier.ifEmpty { linkPropertiesHostname(app) }
        if (mode.isNotEmpty()) return ""
        return linkPropertiesHostname(app)
    }

    fun isStrictPrivateDns(context: Context): Boolean = strictPrivateDnsHostname(context).isNotBlank()

    fun vpnDnsServers(context: Context, configured: List<String>): List<String> {
        if (!isStrictPrivateDns(context)) return configured
        val system = FrameCraftNetworkHelper.dnsServers(context)
        val hasV6 = configured.any { it.contains(':') }
        val filtered = if (hasV6 || configured.isEmpty()) system else system.filterNot { it.contains(':') }
        return filtered.ifEmpty { system }.distinct()
    }

    fun bypassAddresses(context: Context): List<String> {
        val host = strictPrivateDnsHostname(context)
        if (host.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        FrameCraftNetworkHelper.dnsServers(context).forEach { out += it }
        resolveHost(host).forEach { out += it }
        return out.filter { it.isNotBlank() }
    }

    private fun resolveHost(host: String): List<String> {
        val pool = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "framecraft-system-dns").apply { isDaemon = true }
        }
        return try {
            val task = pool.submit(
                Callable {
                    runCatching {
                        InetAddress.getAllByName(host).mapNotNull { it.hostAddress?.substringBefore('%') }
                    }.getOrDefault(emptyList())
                },
            )
            task.get(1500, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            emptyList()
        } finally {
            pool.shutdownNow()
        }
    }

    private fun linkPropertiesHostname(context: Context): String = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching ""
        val network = FrameCraftNetworkHelper.physicalNetwork(context) ?: return@runCatching ""
        val lp = cm.getLinkProperties(network) ?: return@runCatching ""
        if (lp.isPrivateDnsActive && !lp.privateDnsServerName.isNullOrBlank()) lp.privateDnsServerName.orEmpty() else ""
    }.getOrDefault("")
}
