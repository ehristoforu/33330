package dev.framecraft.app.tunnel

import android.content.Context
import dev.framecraft.app.data.RoutingPresets
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.IDN
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object DomainRouteResolver {
    private const val FILE = "domain_routes.json"
    private const val TTL_MS = 6 * 60 * 60 * 1000L
    private const val MAX_HOSTS = 512
    private const val MAX_ADDRESSES_PER_HOST = 8

    private data class Cached(val hosts: List<String>, val atMs: Long)

    @Volatile private var memory: Map<String, Cached>? = null

    fun resolve(context: Context, domains: List<String>, timeoutMs: Long = 4500L): List<String> {
        val expanded = expandRules(domains).take(MAX_HOSTS)
        if (expanded.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val cached = load(context)
        val out = ArrayList<String>()
        val missing = ArrayList<String>()
        expanded.forEach { host ->
            val hit = cached[host]
            if (hit != null && now - hit.atMs <= TTL_MS) {
                out += hit.hosts
            } else {
                missing += host
            }
        }
        if (missing.isNotEmpty()) {
            val resolved = resolveHosts(missing, timeoutMs)
            val merged = cached.toMutableMap()
            missing.forEach { host ->
                val ips = resolved[host].orEmpty()
                if (ips.isNotEmpty()) {
                    merged[host] = Cached(ips, now)
                    out += ips
                }
            }
            if (resolved.isNotEmpty()) save(context, merged)
        }
        return out.distinct()
    }

    fun expandRules(domains: List<String>): List<String> {
        val hosts = LinkedHashSet<String>()
        val ruTlds = setOf(".ru", ".рф", ".su", ".xn--p1ai")
        domains.forEach { raw ->
            val rule = RoutingPresets.asciiDomain(raw) ?: return@forEach
            if (rule.startsWith(".")) {
                if (rule in ruTlds) {
                    RoutingPresets.ruDomains.filterNot { it.startsWith(".") }.forEach { item ->
                        asciiHost(item)?.let { hosts += it }
                    }
                } else {
                    asciiHost(rule)?.let { hosts += it }
                }
            } else {
                asciiHost(rule)?.let { hosts += it }
            }
        }
        return hosts.filter { it.isNotBlank() && it != "рф" && it != "xn--p1ai" }.toList()
    }

    private fun asciiHost(raw: String): String? {
        val clean = raw.trim().lowercase().removePrefix("*.").trimEnd('.').removePrefix(".")
        if (clean.isEmpty() || clean.contains(' ') || clean.contains('/') || clean.contains(':')) return null
        return runCatching { IDN.toASCII(clean, IDN.ALLOW_UNASSIGNED).lowercase() }.getOrElse { clean }
    }

    private fun resolveHosts(hosts: List<String>, timeoutMs: Long): Map<String, List<String>> {
        val pool = Executors.newFixedThreadPool(minOf(16, hosts.size))
        return try {
            val tasks = hosts.map { host ->
                Callable {
                    host to runCatching {
                        InetAddress.getAllByName(host).mapNotNull { addr ->
                            val ip = addr.hostAddress?.substringBefore('%') ?: return@mapNotNull null
                            when (addr) {
                                is Inet6Address -> "$ip/128"
                                is Inet4Address -> "$ip/32"
                                else -> null
                            }
                        }.distinct().take(MAX_ADDRESSES_PER_HOST)
                    }.getOrDefault(emptyList())
                }
            }
            val futures = pool.invokeAll(tasks, timeoutMs, TimeUnit.MILLISECONDS)
            buildMap {
                futures.forEachIndexed { i, f ->
                    val pair = runCatching { if (f.isCancelled) null else f.get(50, TimeUnit.MILLISECONDS) }.getOrNull()
                    if (pair != null && pair.second.isNotEmpty()) put(pair.first, pair.second)
                    else if (pair == null) runCatching { futures[i].cancel(true) }
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun load(context: Context): Map<String, Cached> {
        memory?.let { return it }
        val file = File(context.filesDir, FILE)
        val loaded = runCatching {
            if (!file.isFile) return@runCatching emptyMap()
            val root = JSONObject(file.readText())
            val out = HashMap<String, Cached>()
            root.keys().forEach { host ->
                val o = root.optJSONObject(host) ?: return@forEach
                val arr = o.optJSONArray("ips") ?: JSONArray()
                val ips = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { v -> v.isNotBlank() } }
                out[host] = Cached(ips, o.optLong("atMs"))
            }
            out
        }.getOrDefault(emptyMap())
        memory = loaded
        return loaded
    }

    private fun save(context: Context, map: Map<String, Cached>) {
        memory = map
        runCatching {
            val root = JSONObject()
            map.forEach { (host, cached) ->
                root.put(host, JSONObject().put("ips", JSONArray(cached.hosts)).put("atMs", cached.atMs))
            }
            File(context.filesDir, FILE).writeText(root.toString())
        }
    }

    fun clearMemory() {
        memory = null
    }
}
