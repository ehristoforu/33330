package dev.framecraft.app.tunnel

import android.content.Context
import android.provider.Settings
import java.net.InetAddress
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

object SystemPrivateDns {
    private const val MODE_KEY = "private_dns_mode"
    private const val SPECIFIER_KEY = "private_dns_specifier"
    private const val RESOLVE_TIMEOUT_MS = 1500L

    fun hostname(context: Context): String? {
        val resolver = context.contentResolver
        val mode = runCatching { Settings.Global.getString(resolver, MODE_KEY) }.getOrNull()
        if (mode != "hostname") return null
        return runCatching { Settings.Global.getString(resolver, SPECIFIER_KEY) }.getOrNull()
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }
    }

    fun isActive(context: Context): Boolean = hostname(context) != null

    fun bypassCidrs(context: Context): List<String> {
        val host = hostname(context) ?: return emptyList()
        if (isIpLiteral(host)) return listOf(withPrefix(host))
        return resolve(host).mapNotNull { addr ->
            val raw = addr.address ?: return@mapNotNull null
            val ip = addr.hostAddress?.substringBefore('%') ?: return@mapNotNull null
            ip + if (raw.size == 16) "/128" else "/32"
        }.distinct()
    }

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

    private fun resolve(host: String): List<InetAddress> {
        val task = FutureTask(Callable { InetAddress.getAllByName(host).toList() })
        Thread(task, "framecraft-private-dns").apply {
            isDaemon = true
            start()
        }
        return runCatching { task.get(RESOLVE_TIMEOUT_MS, TimeUnit.MILLISECONDS) }.getOrNull().orEmpty()
    }
}
