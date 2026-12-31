package dev.framecraft.app.xray

import dev.framecraft.app.data.AppSettings

object RayNodePool {
    fun keySource(id: String): String = "key:$id"

    fun activeBuiltinGroup(settings: AppSettings, wifiNetwork: Boolean): String =
        XrayCatalog.groupForMode(settings.xrayMode, wifiNetwork)

    fun builtinGroups(settings: AppSettings, wifiNetwork: Boolean): Set<String> {
        if (XrayCatalog.normalizeMode(settings.xrayMode) != XrayCatalog.MODE_AUTO) {
            return setOf(activeBuiltinGroup(settings, wifiNetwork))
        }
        return setOf(XrayCatalog.GROUP_WIFI, XrayCatalog.GROUP_LTE)
    }

    fun customAllowedSources(library: RayLibrary, includeKeys: Boolean, activeGroup: String): Set<String> {
        val out = LinkedHashSet<String>()
        val groups = if (activeGroup == XrayCatalog.GROUP_CUSTOM) {
            setOf(RayConfig.GROUP_AUTO, RayConfig.GROUP_WIFI, RayConfig.GROUP_LTE)
        } else {
            val net = if (activeGroup == XrayCatalog.GROUP_WIFI) RayConfig.GROUP_WIFI else RayConfig.GROUP_LTE
            setOf(RayConfig.GROUP_AUTO, net)
        }
        library.subscriptions.filter { it.enabled && it.group in groups }.forEach { out += it.url }
        if (includeKeys) library.keys.filter { it.enabled }.forEach { out += keySource(it.id) }
        return out
    }

    fun available(cache: XrayCache, library: RayLibrary, settings: AppSettings, wifiNetwork: Boolean): List<XrayNode> {
        val manual = RayConfig.normalizeUserMode(settings.rayUserMode) == RayConfig.USER_MANUAL
        if (manual) {
            val allowed = customAllowedSources(library, includeKeys = true, activeGroup = XrayCatalog.GROUP_CUSTOM)
            val manualNodes = cache.nodesFor(XrayCatalog.GROUP_CUSTOM).filter { it.source in allowed }.distinctBy { it.fingerprint }
            return RayNodeFilter.apply(manualNodes, settings)
        }
        val builtin = cache.nodesFor(activeBuiltinGroup(settings, wifiNetwork))
        val allowed = customAllowedSources(library, includeKeys = false, activeGroup = activeBuiltinGroup(settings, wifiNetwork))
        val custom = cache.nodesFor(XrayCatalog.GROUP_CUSTOM).filter { it.source in allowed }
        return RayNodeFilter.apply((builtin + custom).distinctBy { it.fingerprint }, settings)
    }

    fun userNodes(cache: XrayCache, library: RayLibrary, settings: AppSettings): List<XrayNode> {
        val subSources = library.subscriptions.filter { it.enabled }.map { it.url }.toSet()
        val keySources = library.keys.filter { it.enabled }.map { keySource(it.id) }.toSet()
        val nodes = cache.nodes.filter { node ->
            node.group == XrayCatalog.GROUP_CUSTOM && (node.source in subSources || node.source in keySources)
        }.distinctBy { it.fingerprint }
        return RayNodeFilter.apply(nodes, settings)
    }

    fun dueSubscriptionIds(library: RayLibrary, nowMs: Long): Set<String> =
        library.subscriptions.filter { it.enabled && isDue(it, nowMs) }.map { it.id }.toSet()

    fun isDue(sub: RaySubscription, nowMs: Long): Boolean {
        if (!sub.enabled) return false
        if (sub.lastAttemptMs <= 0L) return true
        val interval = sub.intervalHours.coerceIn(1, 168) * 3_600_000L
        return nowMs - sub.lastAttemptMs >= interval
    }

    fun needsRefresh(
        cache: XrayCache,
        library: RayLibrary,
        settings: AppSettings,
        wifiNetwork: Boolean,
        nowMs: Long,
    ): Boolean {
        val manual = RayConfig.normalizeUserMode(settings.rayUserMode) == RayConfig.USER_MANUAL
        if (!manual) {
            val group = activeBuiltinGroup(settings, wifiNetwork)
            if (cache.nodesFor(group).isEmpty() || cache.stale(group, nowMs)) return true
        }
        val customSources = cache.nodesFor(XrayCatalog.GROUP_CUSTOM).map { it.source }.toSet()
        library.subscriptions.filter { it.enabled }.any { sub ->
            if (manual || sub.group == RayConfig.GROUP_AUTO ||
                sub.group == (if (activeBuiltinGroup(settings, wifiNetwork) == XrayCatalog.GROUP_WIFI) RayConfig.GROUP_WIFI else RayConfig.GROUP_LTE)
            ) {
                sub.url !in customSources || isDue(sub, nowMs)
            } else {
                false
            }
        }.let { if (it) return true }
        return false
    }
}
