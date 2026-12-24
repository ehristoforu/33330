package dev.framecraft.app.tunnel

import org.json.JSONObject

data class BaseGroupStat(
    val id: Int,
    val calls: Long,
    val fails: Long,
    val pri: Int,
    val comment: String,
)

data class BaseFlow(
    val host: String = "",
    val ip: String = "",
    val port: Int = 0,
    val transport: String = "",
    val action: String = "",
    val groupId: Int = -1,
    val timeMs: Long = 0L,
)

data class BaseEngineStats(
    val version: String = "",
    val totalTcp: Long = 0L,
    val activeTcp: Long = 0L,
    val totalUdp: Long = 0L,
    val txBytes: Long = 0L,
    val rxBytes: Long = 0L,
    val hostCacheCount: Long = 0L,
    val hostCacheHits: Long = 0L,
    val autoTtlHits: Long = 0L,
    val dohQueries: Long = 0L,
    val dohFails: Long = 0L,
    val dnsFallback: Long = 0L,
    val dnsFails: Long = 0L,
    val dnsSuppressed: Long = 0L,
    val dnsFiltered: Long = 0L,
    val youtubeDns: Long = 0L,
    val smartSynths: Long = 0L,
    val aiProxyDead: Long = 0L,
    val diverseDns: Long = 0L,
    val fullTunnelDnsCache: Long = 0L,
    val observedGgc: Long = 0L,
    val quicDropped: Long = 0L,
    val cascadeFails: Long = 0L,
    val throttled16Kb: Long = 0L,
    val zeroEof: Long = 0L,
    val groups: List<BaseGroupStat> = emptyList(),
    val flows: List<BaseFlow> = emptyList(),
) {
    val totalGroupCalls: Long get() = groups.sumOf { it.calls }
    val totalGroupFails: Long get() = groups.sumOf { it.fails }
    val bestGroup: BaseGroupStat? get() = groups.filter { it.calls > 0 }.maxByOrNull { it.calls }
}

data class BaseSample(
    val atMs: Long,
    val activeTcp: Int,
    val dnsDoh: Long,
    val dnsFallback: Long,
    val cascadeFails: Long,
    val quicDropped: Long,
)

fun parseBaseStats(json: String): BaseEngineStats? {
    if (json.isBlank()) return null
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val groupsArray = root.optJSONArray("groups")
    val groups = ArrayList<BaseGroupStat>()
    if (groupsArray != null) {
        for (i in 0 until groupsArray.length()) {
            val o = groupsArray.optJSONObject(i) ?: continue
            groups += BaseGroupStat(
                id = o.optInt("id"),
                calls = o.optLong("calls"),
                fails = o.optLong("fails"),
                pri = o.optInt("pri"),
                comment = o.optString("comment"),
            )
        }
    }
    val flowsArray = root.optJSONArray("flows")
    val flows = ArrayList<BaseFlow>()
    if (flowsArray != null) {
        for (i in 0 until flowsArray.length()) {
            val o = flowsArray.optJSONObject(i) ?: continue
            flows += BaseFlow(
                host = o.optString("host"),
                ip = o.optString("ip"),
                port = o.optInt("port"),
                transport = o.optString("transport"),
                action = o.optString("action"),
                groupId = o.optInt("groupId", -1),
                timeMs = o.optLong("timeMs"),
            )
        }
    }
    return BaseEngineStats(
        version = root.optString("version"),
        totalTcp = root.optLong("totalTcp"),
        activeTcp = root.optLong("activeTcp"),
        totalUdp = root.optLong("totalUdp"),
        txBytes = root.optLong("txBytes"),
        rxBytes = root.optLong("rxBytes"),
        hostCacheCount = root.optLong("hostCacheCount"),
        hostCacheHits = root.optLong("hostCacheHits"),
        autoTtlHits = root.optLong("autoTtlHits"),
        dohQueries = root.optLong("dohQueries"),
        dohFails = root.optLong("dohFails"),
        dnsFallback = root.optLong("dnsFallback"),
        dnsFails = root.optLong("dnsFails"),
        dnsSuppressed = root.optLong("dnsSuppressed"),
        dnsFiltered = root.optLong("dnsFiltered"),
        youtubeDns = root.optLong("youtubeDns"),
        smartSynths = root.optLong("smartSynths"),
        aiProxyDead = root.optLong("aiProxyDead"),
        diverseDns = root.optLong("diverseDns"),
        fullTunnelDnsCache = root.optLong("fullTunnelDnsCache"),
        observedGgc = root.optLong("observedGgc"),
        quicDropped = root.optLong("quicDropped"),
        cascadeFails = root.optLong("cascadeFails"),
        throttled16Kb = root.optLong("throttled16Kb"),
        zeroEof = root.optLong("zeroEof"),
        groups = groups,
        flows = flows,
    )
}
