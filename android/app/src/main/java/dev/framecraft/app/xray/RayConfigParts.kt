package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject

internal object RayConfigParts {
    const val PROXY_TAG = "proxy"
    const val WARP_TAG = "ray-warp"
    private const val SELECTOR_INTERVAL_SEC = 60
    private const val ACTIVE_MARGIN = 5

    fun applySingFragment(config: JSONObject) {
        val tls = config.optJSONObject("tls") ?: return
        if (!tls.optBoolean("enabled", true) || tls.optString("fragment").isNotBlank()) return
        tls.put("fragment", "record")
    }

    fun applyXrayChain(config: JSONObject) {
        val stream = config.optJSONObject("streamSettings") ?: JSONObject().also { config.put("streamSettings", it) }
        val sockopt = stream.optJSONObject("sockopt") ?: JSONObject().also { stream.put("sockopt", it) }
        sockopt.put("dialerProxy", WARP_TAG)
    }

    fun buildSelector(
        memberTags: JSONArray,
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
                val interval = RayConfig.normalizeAutoInterval(options.autoIntervalSec)
                val expected = minOf(RayConfig.normalizeAutoExpected(options.autoExpected), memberTags.length())
                JSONObject()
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
                    .put("strategy", "latency")
                    .put("passive", JSONObject().put("enabled", true).put("site_memory", "60m"))
            }
        }
    }
}
