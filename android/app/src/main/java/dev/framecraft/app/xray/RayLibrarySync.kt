package dev.framecraft.app.xray
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import org.json.JSONObject

object RayLibrarySync {
    private const val CUSTOM = XrayCatalog.GROUP_CUSTOM

    fun syncLibrary(cache: XrayCache, library: RayLibrary): XrayCache {
        val allowedSubs = library.subscriptions.filter { it.enabled }.map { it.url }.toSet()
        val kept = cache.nodes.filter { node ->
            if (node.group != CUSTOM) return@filter true
            if (node.source.startsWith("key:")) return@filter false
            node.source in allowedSubs
        }
        return rebuildKeys(cache.copy(nodes = kept), library)
    }

    fun rebuildKeys(cache: XrayCache, library: RayLibrary): XrayCache {
        val withoutKeys = cache.nodes.filterNot { it.group == CUSTOM && it.source.startsWith("key:") }
        val added = ArrayList<XrayNode>()
        library.keys.filter { it.enabled }.forEach { key ->
            XrayLinks.parseSubscription(key.raw).forEach { parsed ->
                val fp = XrayCache.fingerprint(parsed.engine, parsed.configJson)
                added += XrayNode(
                    source = RayNodePool.keySource(key.id),
                    group = CUSTOM,
                    fingerprint = fp,
                    protocol = parsed.protocol,
                    engine = parsed.engine,
                    configJson = parsed.configJson,
                    name = parsed.name.ifBlank { key.name },
                )
            }
        }
        val merged = (withoutKeys + added).distinctBy { "${it.group}|${it.fingerprint}" }
        return cache.copy(nodes = merged)
    }

    private val fragmentMethods = setOf("segment", "disorder", "record")

    internal fun normalizeFragment(raw: String): String? {
        val value = raw.trim().lowercase()
        if (value.isEmpty()) return null
        if (value == "true" || value == "1" || value == "on") return "record"
        val token = value.split(',', ' ', ';').firstOrNull { it.isNotEmpty() }.orEmpty()
        return token.takeIf { it in fragmentMethods }
    }

    private fun applyFragment(node: XrayParsedNode, method: String): XrayParsedNode {
        if (node.engine != XrayCatalog.ENGINE_SINGBOX) return node
        val obj = runCatching { JSONObject(node.configJson) }.getOrNull() ?: return node
        val tls = obj.optJSONObject("tls") ?: return node
        if (!tls.optBoolean("enabled", true)) return node
        if (tls.optString("fragment").isNotBlank()) return node
        tls.put("fragment", method)
        return node.copy(configJson = obj.toString())
    }

    fun refreshSubscriptions(
        cache: XrayCache,
        library: RayLibrary,
        fetcher: XrayFetcher,
        nowMs: Long = System.currentTimeMillis(),
        onlyIds: Set<String>? = null,
        requestFor: (RaySubscription) -> XrayFetchRequest = { XrayFetchRequest(it.url) },
    ): Pair<XrayCache, RayLibrary> {
        val nodes = cache.nodes.toMutableList()
        val nextSubs = library.subscriptions.map { sub ->
            if (!sub.enabled || (onlyIds != null && sub.id !in onlyIds)) return@map sub
            val request = requestFor(sub)
            val fetched = runCatching { fetcher.fetch(request) }.getOrNull()
            if (fetched?.notModified == true) {
                return@map sub.copy(
                    lastAttemptMs = nowMs,
                    lastOkMs = nowMs,
                    error = "",
                    etag = fetched.etag.ifBlank { sub.etag },
                    lastModified = fetched.lastModified.ifBlank { sub.lastModified },
                    nodeCount = nodes.count { it.group == CUSTOM && it.source == sub.url },
                )
            }
            var parsed = fetched?.let { XrayLinks.parseSubscription(it.body) }.orEmpty()
            if (fetched != null && parsed.isEmpty()) {
                val providers = RayClashYaml.providerUrls(fetched.body)
                if (providers.isNotEmpty()) {
                    val collected = ArrayList<XrayParsedNode>()
                    for (provider in providers) {
                        val providerRequest = request.copy(url = provider, etag = "", lastModified = "")
                        val providerBody = runCatching { fetcher.fetch(providerRequest) }.getOrNull()?.body.orEmpty()
                        if (providerBody.isNotEmpty()) collected += XrayLinks.parseSubscription(providerBody)
                    }
                    parsed = collected
                }
            }
            if (fetched != null && parsed.isNotEmpty()) {
                nodes.removeAll { it.group == CUSTOM && it.source == sub.url }
                val fragment = normalizeFragment(fetched.fragment)
                parsed.forEach { raw ->
                    val node = if (fragment != null) applyFragment(raw, fragment) else raw
                    val fp = XrayCache.fingerprint(node.engine, node.configJson)
                    nodes += XrayNode(
                        source = sub.url,
                        group = CUSTOM,
                        fingerprint = fp,
                        protocol = node.protocol,
                        engine = node.engine,
                        configJson = node.configJson,
                        name = node.name.ifBlank { sub.name },
                    )
                }
                val nextName = if (sub.autoName && fetched.title.isNotBlank()) fetched.title else sub.name
                sub.copy(
                    name = nextName,
                    lastAttemptMs = nowMs,
                    lastOkMs = nowMs,
                    nodeCount = parsed.size,
                    error = "",
                    intervalHours = if (sub.customInterval) sub.intervalHours else fetched.intervalHours.coerceIn(1, 168),
                    etag = fetched.etag,
                    lastModified = fetched.lastModified,
                    uploadBytes = fetched.uploadBytes,
                    downloadBytes = fetched.downloadBytes,
                    totalBytes = fetched.totalBytes,
                    expireAtMs = fetched.expireAtMs,
                    supportUrl = fetched.supportUrl,
                    webPageUrl = fetched.webPageUrl,
                    serverFragment = fetched.fragment,
                )
            } else {
                sub.copy(
                    lastAttemptMs = nowMs,
                    nodeCount = nodes.count { it.group == CUSTOM && it.source == sub.url },
                    error = UiText.get(R.string.ui_istochnik_ne_otvechaet),
                )
            }
        }
        val updatedLib = library.copy(subscriptions = nextSubs)
        val synced = syncLibrary(cache.copy(nodes = nodes), updatedLib)
        val keyCounts = synced.nodes.filter { it.group == CUSTOM && it.source.startsWith("key:") }
            .groupingBy { it.source }.eachCount()
        val finalLib = updatedLib.copy(
            keys = updatedLib.keys.map { it.copy(nodeCount = keyCounts[RayNodePool.keySource(it.id)] ?: 0) },
        )
        return synced to finalLib
    }
}
