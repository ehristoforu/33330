package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject

internal object RayConfigParts {
    private val singMuxable = setOf("vless", "vmess", "trojan", "shadowsocks")
    private val xrayMuxable = setOf("vless", "vmess")
    const val PROXY_TAG = "proxy"
    const val WARP_TAG = "ray-warp"
    private const val SELECTOR_INTERVAL_SEC = 60
    private const val ACTIVE_MARGIN = 5

    fun applySingFragment(config: JSONObject) {
        val tls = config.optJSONObject("tls") ?: return
        if (!tls.optBoolean("enabled", true) || tls.optString("fragment").isNotBlank()) return
        tls.put("fragment", "record")
    }

    fun applyXrayFragment(config: JSONObject) {
        val stream = config.optJSONObject("streamSettings") ?: return
        val security = stream.optString("security").lowercase()
        if (security != "tls" && security != "reality") return
        val finalmask = stream.optJSONObject("finalmask") ?: JSONObject()
        val tcp = finalmask.optJSONArray("tcp") ?: JSONArray()
        for (i in 0 until tcp.length()) {
            if (tcp.optJSONObject(i)?.optString("type") == "fragment") return
        }
        tcp.put(
            JSONObject()
                .put("type", "fragment")
                .put(
                    "settings",
                    JSONObject()
                        .put("packets", "tlshello")
                        .put("length", "10-20")
                        .put("delay", "10-20")
                        .put("maxSplit", "1-2"),
                ),
        )
        finalmask.put("tcp", tcp)
        stream.put("finalmask", finalmask)
    }

    fun applyXrayChain(config: JSONObject) {
        val stream = config.optJSONObject("streamSettings") ?: JSONObject().also { config.put("streamSettings", it) }
        val sockopt = stream.optJSONObject("sockopt") ?: JSONObject().also { stream.put("sockopt", it) }
        sockopt.put("dialerProxy", WARP_TAG)
    }

    private fun buildTiers(memberTags: JSONArray, memberNames: List<String>, raw: String): JSONArray {
        val tiers = JSONArray()
        val patterns = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (pattern in patterns) {
            val regex = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
            val tags = JSONArray()
            for (i in 0 until memberTags.length()) {
                val name = memberNames.getOrElse(i) { "" }
                val hit = if (regex != null) regex.containsMatchIn(name) else name.contains(pattern, ignoreCase = true)
                if (hit) tags.put(memberTags.optString(i))
            }
            tiers.put(tags)
        }
        return tiers
    }

    private fun pinnedTag(
        memberTags: JSONArray,
        memberFingerprints: List<String>,
        memberOrigins: List<String>,
        wanted: String,
    ): String {
        val value = wanted.trim()
        if (value.isEmpty()) return ""
        for (i in 0 until memberTags.length()) {
            val fp = memberFingerprints.getOrElse(i) { "" }
            val origin = memberOrigins.getOrElse(i) { "" }
            if (value == fp || (origin.isNotEmpty() && value == origin)) return memberTags.optString(i)
        }
        return ""
    }

    private fun baseAutoSelector(
        memberTags: JSONArray,
        probeUrl: String,
        options: RayBuildOptions,
    ): JSONObject {
        val interval = RayConfig.normalizeAutoInterval(options.autoIntervalSec)
        val expected = minOf(RayConfig.normalizeAutoExpected(options.autoExpected), memberTags.length())
        return JSONObject()
            .put("type", "auto-selector")
            .put("tag", PROXY_TAG)
            .put("outbounds", memberTags)
            .put("url", probeUrl)
            .put("interval", "${interval}s")
            .put("bench_interval", "${maxOf(interval, (2 * memberTags.length()).coerceIn(600, 1800))}s")
            .put("watch_interval", "${minOf(15, interval)}s")
            .put("active_size", expected + ACTIVE_MARGIN)
            .put("sampling", 10)
            .put("tolerance", RayConfig.normalizeAutoTolerance(options.autoToleranceMs))
            .put("expected", expected)
            .put("dial_retries", 2)
            .put("interrupt_exist_connections", true)
            .put("strategy", RayTuning.normalizeAutoStrategy(options.autoStrategy))
            .put("passive", JSONObject().put("enabled", true).put("site_memory", "60m"))
    }

    fun buildSelector(
        memberTags: JSONArray,
        memberNames: List<String>,
        memberFingerprints: List<String>,
        memberOrigins: List<String>,
        probeUrl: String,
        options: RayBuildOptions,
        chosenTag: String,
    ): JSONObject {
        return when (RayConfig.normalizeBalancer(options.balancer)) {
            RayConfig.BALANCER_URLTEST -> JSONObject()
                .put("type", "urltest")
                .put("tag", PROXY_TAG)
                .put("outbounds", memberTags)
                .put("url", probeUrl)
                .put("interval", "${SELECTOR_INTERVAL_SEC}s")
                .put("tolerance", 50)
            RayConfig.BALANCER_MANUAL -> {
                val ordered = JSONArray()
                ordered.put(chosenTag)
                for (i in 0 until memberTags.length()) {
                    val tag = memberTags.optString(i)
                    if (tag.isNotEmpty() && tag != chosenTag) ordered.put(tag)
                }
                JSONObject()
                    .put("type", "selector")
                    .put("tag", PROXY_TAG)
                    .put("outbounds", ordered)
                    .put("default", chosenTag)
            }
            else -> {
                val selector = baseAutoSelector(memberTags, probeUrl, options)
                if (RayTuning.normalizeAutoStrategy(options.autoStrategy) == RayTuning.STRATEGY_PRIORITY) {
                    selector.put("tiers", buildTiers(memberTags, memberNames, options.autoTiers))
                    selector.put("failback_checks", 3)
                    selector.put("failback_delay", "60s")
                }
                if (options.autoBalance) {
                    selector.put("balance", true)
                    selector.put("balance_mode", RayTuning.normalizeAutoBalanceMode(options.autoBalanceMode))
                    selector.put("balance_interval", "30s")
                }
                val maxRtt = RayTuning.normalizeAutoMaxRtt(options.autoMaxRttMs)
                if (maxRtt > 0) selector.put("max_rtt", "${maxRtt}ms")
                val pinned = pinnedTag(memberTags, memberFingerprints, memberOrigins, options.autoPinnedFingerprint)
                if (pinned.isNotEmpty()) selector.put("pinned", pinned)
                val connectivity = RayTuning.normalizeConnectivityUrl(options.autoConnectivityUrl)
                if (connectivity.isNotEmpty()) selector.put("connectivity_url", connectivity)
                if (options.autoStallCheck) selector.put("stall_check", true)
                selector
            }
        }
    }
    fun applySingMux(config: JSONObject, options: RayBuildOptions) {
        val mode = RayTuning.normalizeMux(options.mux)
        if (mode == RayTuning.MUX_OFF) return
        if (config.optString("type").lowercase() !in singMuxable) return
        val protocol = when (mode) {
            RayTuning.MUX_YAMUX -> "yamux"
            RayTuning.MUX_H2MUX -> "h2mux"
            else -> "smux"
        }
        config.put(
            "mux",
            JSONObject()
                .put("enabled", true)
                .put("protocol", protocol)
                .put("max_connections", RayTuning.normalizeMuxCount(options.muxCount)),
        )
    }

    fun applyXrayMux(config: JSONObject, options: RayBuildOptions) {
        if (RayTuning.normalizeMux(options.mux) == RayTuning.MUX_OFF) return
        if (config.optString("protocol").lowercase() !in xrayMuxable) return
        val settings = config.optJSONObject("settings") ?: JSONObject().also { config.put("settings", it) }
        settings.put(
            "multiplex",
            JSONObject()
                .put("maxInnerConns", RayTuning.normalizeMuxCount(options.muxCount))
                .put("xudpMaxInnerConns", 16)
                .put("xudpProxyUDP443", "reject"),
        )
    }

    fun buildDns(remoteDns: JSONObject, fakeDns: Boolean): JSONObject {
        val servers = JSONArray()
            .put(JSONObject().put("type", "local").put("tag", "dns-direct"))
            .put(remoteDns)
        val rules = JSONArray()
        if (fakeDns) {
            servers.put(
                JSONObject()
                    .put("type", "fakeip")
                    .put("tag", "dns-fake")
                    .put("inet4_range", "198.18.0.0/15")
                    .put("inet6_range", "2001:db8::/32"),
            )
            rules.put(JSONObject().put("query_type", JSONArray(listOf("A", "AAAA"))).put("server", "dns-fake"))
        }
        val dns = JSONObject()
            .put("servers", servers)
            .put("final", "dns-proxy")
            .put("independent_cache", true)
        if (rules.length() > 0) dns.put("rules", rules)
        return dns
    }


}
