package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class XrayNode(
    val source: String,
    val group: String,
    val fingerprint: String,
    val protocol: String,
    val engine: String,
    val configJson: String,
    val name: String = "",
    val originFingerprint: String = "",
)

data class XraySourceState(
    val url: String,
    val group: String,
    val lastAttemptMs: Long = 0L,
    val lastOkMs: Long = 0L,
    val intervalHours: Int = 6,
    val nodeCount: Int = 0,
)

data class XrayCache(
    val version: Int = 1,
    val sources: List<XraySourceState> = emptyList(),
    val nodes: List<XrayNode> = emptyList(),
) {
    fun nodesFor(group: String): List<XrayNode> = nodes.filter { it.group == group }

    fun empty(): Boolean = nodes.isEmpty()

    fun lastSuccessMs(group: String): Long =
        sources.filter { it.group == group }.maxOfOrNull { it.lastOkMs } ?: 0L

    fun stale(group: String, nowMs: Long): Boolean {
        if (group == XrayCatalog.GROUP_CUSTOM) return nodesFor(group).isEmpty()
        val groupSources = sources.filter { it.group == group }
        val urls = XrayCatalog.urlsForGroup(group)
        if (nodesFor(group).isEmpty()) return true
        if (urls.any { url -> groupSources.none { it.url == url } }) return true
        return groupSources.any { source ->
            val interval = source.intervalHours.coerceAtLeast(6) * 3_600_000L
            val last = maxOf(source.lastOkMs, source.lastAttemptMs)
            last <= 0L || nowMs - last >= interval
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("sources", JSONArray().apply {
            sources.forEach { source ->
                put(JSONObject().apply {
                    put("url", source.url)
                    put("group", source.group)
                    put("lastAttemptMs", source.lastAttemptMs)
                    put("lastOkMs", source.lastOkMs)
                    put("intervalHours", source.intervalHours)
                    put("nodeCount", source.nodeCount)
                })
            }
        })
        put("nodes", JSONArray().apply {
            nodes.forEach { node ->
                put(JSONObject().apply {
                    put("source", node.source)
                    put("group", node.group)
                    put("fingerprint", node.fingerprint)
                    put("protocol", node.protocol)
                    put("engine", node.engine)
                    put("config", node.configJson)
                    put("name", node.name)
                    put("originFingerprint", node.originFingerprint)
                })
            }
        })
    }

    companion object {
        fun fromJson(obj: JSONObject?): XrayCache {
            if (obj == null) return XrayCache()
            val sources = ArrayList<XraySourceState>()
            val sourceArray = obj.optJSONArray("sources")
            if (sourceArray != null) {
                for (i in 0 until sourceArray.length()) {
                    val o = sourceArray.optJSONObject(i) ?: continue
                    val url = o.optString("url").trim()
                    val group = normalizeGroup(o.optString("group"))
                    if (url.isEmpty()) continue
                    sources += XraySourceState(
                        url = url,
                        group = group,
                        lastAttemptMs = o.optLong("lastAttemptMs", 0L).coerceAtLeast(0L),
                        lastOkMs = o.optLong("lastOkMs", 0L).coerceAtLeast(0L),
                        intervalHours = o.optInt("intervalHours", 6).coerceIn(6, 168),
                        nodeCount = o.optInt("nodeCount", 0).coerceAtLeast(0),
                    )
                }
            }
            val nodes = ArrayList<XrayNode>()
            val nodeArray = obj.optJSONArray("nodes")
            if (nodeArray != null) {
                for (i in 0 until nodeArray.length()) {
                    val o = nodeArray.optJSONObject(i) ?: continue
                    val source = o.optString("source").trim()
                    val group = normalizeGroup(o.optString("group"))
                    val config = o.optString("config")
                    val engine = o.optString("engine")
                    val protocol = o.optString("protocol")
                    val fingerprint = o.optString("fingerprint")
                    if (source.isEmpty() || config.isEmpty() || protocol.isEmpty()) continue
                    if (engine != XrayCatalog.ENGINE_SINGBOX && engine != XrayCatalog.ENGINE_XRAY) continue
                    val name = o.optString("name").trim()
                    val origin = o.optString("originFingerprint").trim()
                    nodes += XrayNode(
                        source,
                        group,
                        fingerprint.ifEmpty { fingerprint(engine, config) },
                        protocol,
                        engine,
                        config,
                        name,
                        origin,
                    )
                }
            }
            return XrayCache(1, sources, nodes)
        }

        private fun normalizeGroup(group: String): String = when (group) {
            XrayCatalog.GROUP_WIFI -> XrayCatalog.GROUP_WIFI
            XrayCatalog.GROUP_CUSTOM -> XrayCatalog.GROUP_CUSTOM
            else -> XrayCatalog.GROUP_LTE
        }

        fun fingerprint(engine: String, configJson: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$engine|$configJson".toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

data class XrayParsedNode(
    val protocol: String,
    val engine: String,
    val configJson: String,
    val name: String = "",
)

data class XrayFetchResult(
    val body: String,
    val intervalHours: Int = 6,
    val title: String = "",
    val supportUrl: String = "",
    val webPageUrl: String = "",
    val uploadBytes: Long = 0L,
    val downloadBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val expireAtMs: Long = 0L,
    val etag: String = "",
    val lastModified: String = "",
    val notModified: Boolean = false,
    val fragment: String = "",
    val intervalExplicit: Boolean = false,
)

data class XrayRefreshResult(
    val cache: XrayCache,
    val updatedSources: Int,
    val failedSources: Int,
    val parsedNodes: Int,
    val changed: Boolean,
)
