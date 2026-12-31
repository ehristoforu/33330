package dev.framecraft.app.xray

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

    fun refreshSubscriptions(
        cache: XrayCache,
        library: RayLibrary,
        fetcher: XrayFetcher,
        nowMs: Long = System.currentTimeMillis(),
        onlyIds: Set<String>? = null,
    ): Pair<XrayCache, RayLibrary> {
        val nodes = cache.nodes.toMutableList()
        val nextSubs = library.subscriptions.map { sub ->
            if (!sub.enabled || (onlyIds != null && sub.id !in onlyIds)) return@map sub
            val fetched = runCatching { fetcher.fetch(sub.url) }.getOrNull()
            val parsed = fetched?.let { XrayLinks.parseSubscription(it.body) }.orEmpty()
            if (fetched != null && parsed.isNotEmpty()) {
                nodes.removeAll { it.group == CUSTOM && it.source == sub.url }
                parsed.forEach { node ->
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
                sub.copy(
                    lastAttemptMs = nowMs,
                    lastOkMs = nowMs,
                    nodeCount = parsed.size,
                    error = "",
                    intervalHours = fetched.intervalHours.coerceIn(1, 168),
                )
            } else {
                sub.copy(
                    lastAttemptMs = nowMs,
                    nodeCount = nodes.count { it.group == CUSTOM && it.source == sub.url },
                    error = "Источник не отвечает",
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
