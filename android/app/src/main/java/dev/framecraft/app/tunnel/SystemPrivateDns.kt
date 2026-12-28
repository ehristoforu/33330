package dev.framecraft.app.tunnel

import android.content.Context
import android.net.ConnectivityManager
import android.provider.Settings
import dev.framecraft.app.network.FrameCraftNetworkHelper
import java.net.InetAddress
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

object SystemPrivateDns {
    private const val MODE_KEY = "private_dns_mode"
    private const val SPECIFIER_KEY = "private_dns_specifier"
    private const val MODE_HOSTNAME = "hostname"
    private const val RESOLVE_TIMEOUT_MS = 1500L
    private const val CACHE_TTL_MS = 60_000L

    private data class CacheEntry(val host: String, val cidrs: List<String>, val atMs: Long)

    @Volatile private var cache: CacheEntry? = null

    fun hostname(context: Context): String? {
        val resolver = context.contentResolver
        val mode = runCatching { Settings.Global.getString(resolver, MODE_KEY) }.getOrNull()
        val specifier = runCatching { Settings.Global.getString(resolver, SPECIFIER_KEY) }.getOrNull()
        if (mode == MODE_HOSTNAME) {
            normalize(specifier)?.let { return it }
        } else if (mode != null) {
            return null
        }
        return linkHostname(context)
    }

    fun isActive(context: Context): Boolean = hostname(context) != null

    fun bypassCidrs(context: Context): List<String> {
        val host = hostname(context) ?: return emptyList()
        val now = System.currentTimeMillis()
        cache?.takeIf { it.host == host && now - it.atMs <= CACHE_TTL_MS }?.let { return it.cidrs }
        val cidrs = if (isIpLiteral(host)) {
            listOf(withPrefix(host))
        } else {
            resolve(context, host).mapNotNull { addr ->
                val raw = addr.address ?: return@mapNotNull null
                val ip = addr.hostAddress?.substringBefore('%') ?: return@mapNotNull null
                ip + if (raw.size == 16) "/128" else "/32"
            }.distinct()
        }
        if (cidrs.isNotEmpty()) cache = CacheEntry(host, cidrs, now)
        return cidrs
    }

    private fun linkHostname(context: Context): String? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val network = FrameCraftNetworkHelper.physicalNetwork(context) ?: return null
        val lp = runCatching { cm.getLinkProperties(network) }.getOrNull() ?: return null
        if (!lp.isPrivateDnsActive) return null
        return normalize(lp.privateDnsServerName)
    }

    private fun normalize(raw: String?): String? = raw
        ?.trim()
        ?.lowercase()
        ?.trimEnd('.')
        ?.takeIf { it.isNotEmpty() }

    private fun withPrefix(ip: String): String = ip + if (ip.contains(':')) "/128" else "/32"

    private fun isIpLiteral(value: String): Boolean {
        if (value.contains(':')) {
            return value.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' }
        }
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.all(Char::isDigit) && (part.toIntOrNull() ?: -1) in 0..255
        }
    }

    private fun resolve(context: Context, host: String): List<InetAddress> {
        val network = runCatching { FrameCraftNetworkHelper.physicalNetwork(context) }.getOrNull()
        if (network != null) {
            val bound = lookup { network.getAllByName(host).toList() }
            if (bound.isNotEmpty()) return bound
        }
        return lookup { InetAddress.getAllByName(host).toList() }
    }

    private fun lookup(block: () -> List<InetAddress>): List<InetAddress> {
        val task = FutureTask(Callable { block() })
        Thread(task, "framecraft-private-dns").apply {
            isDaemon = true
            start()
        }
        return runCatching { task.get(RESOLVE_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
            .getOrElse {
                task.cancel(true)
                emptyList()
            }
    }
}
