package dev.framecraft.app.base

import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

object BaseDnsCache {
    private const val TTL_MS = 60_000L

    private data class Entry(val addresses: List<InetAddress>, val atMs: Long)

    private val cache = ConcurrentHashMap<String, Entry>()

    fun resolve(host: String, nowMs: Long = System.currentTimeMillis()): List<InetAddress> {
        val key = host.trim().lowercase().removeSuffix(".")
        if (key.isEmpty()) return emptyList()
        val cached = cache[key]
        if (cached != null && nowMs - cached.atMs <= TTL_MS) return cached.addresses
        val resolved = runCatching { InetAddress.getAllByName(key).toList() }.getOrDefault(emptyList())
        if (resolved.isNotEmpty()) cache[key] = Entry(resolved, nowMs)
        return resolved
    }

    fun clear() {
        cache.clear()
    }

    fun size(): Int = cache.size
}
