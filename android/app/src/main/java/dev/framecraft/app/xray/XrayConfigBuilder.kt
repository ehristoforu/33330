package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject
import java.net.ServerSocket

data class XrayGeneratedConfig(
    val singBoxJson: String,
    val xrayJson: String?,
    val socksPort: Int,
    val username: String,
    val password: String,
    val memberCount: Int,
    val xrayMemberCount: Int,
)

object XrayConfigBuilder {
    private const val PROXY_TAG = "proxy"
    private const val SELECTOR_INTERVAL_SEC = 60
    private const val EXPECTED = 3
    private const val ACTIVE_MARGIN = 5
    const val MAX_MEMBERS = 300

    internal fun selectNodes(nodes: List<XrayNode>, limit: Int = MAX_MEMBERS): List<XrayNode> {
        if (nodes.size <= limit) return nodes
        val buckets = LinkedHashMap<String, MutableList<XrayNode>>()
        nodes.forEach { node ->
            buckets.getOrPut("${node.group}|${node.source}") { ArrayList() }.add(node)
        }
        val lists = buckets.values.toList()
        val offsets = IntArray(lists.size)
        val selected = ArrayList<XrayNode>(limit)
        var progressed = true
        while (selected.size < limit && progressed) {
            progressed = false
            for (index in lists.indices) {
                if (selected.size >= limit) break
                val list = lists[index]
                val offset = offsets[index]
                if (offset >= list.size) continue
                selected += list[offset]
                offsets[index] = offset + 1
                progressed = true
            }
        }
        return selected
    }

    private fun sanitizeSingBoxOutbound(config: JSONObject) {
        val tls = config.optJSONObject("tls") ?: return
        val utls = tls.optJSONObject("utls") ?: return
        val fp = XrayLinkValidation.singBoxFingerprint(utls.optString("fingerprint"))
        if (fp.isEmpty()) {
            tls.remove("utls")
        } else if (fp != utls.optString("fingerprint")) {
            utls.put("fingerprint", fp)
        }
    }

    private fun allocateBridgePort(used: MutableSet<Int>, socksPort: Int): Int {
        repeat(64) {
            val port = ServerSocket(0).use { it.localPort }
            if (port != socksPort && used.add(port)) return port
        }
        return ServerSocket(0).use { it.localPort }
    }

    fun build(
        nodes: List<XrayNode>,
        probeUrl: String,
        socksPort: Int,
        username: String,
        password: String,
        allocatePort: ((MutableSet<Int>, Int) -> Int)? = null,
    ): Result<XrayGeneratedConfig> = runCatching {
        require(nodes.isNotEmpty()) { "нет подходящих ключей" }
        require(socksPort in 1..65535) { "некорректный порт" }
        val usedPorts = HashSet<Int>()
        val allocator = allocatePort ?: ::allocateBridgePort
        val singOutbounds = JSONArray()
        val memberTags = JSONArray()
        val xrayInbounds = JSONArray()
        val xrayOutbounds = JSONArray()
        val xrayRules = JSONArray()
        var xrayMembers = 0
        selectNodes(nodes).forEachIndexed { index, node ->
            val config = runCatching { JSONObject(node.configJson) }.getOrNull() ?: return@forEachIndexed
            val tag = "node-$index"
            if (node.engine == XrayCatalog.ENGINE_XRAY) {
                val bridgePort = allocator(usedPorts, socksPort)
                val inboundTag = "xray-in-$index"
                val outboundTag = "xray-out-$index"
                config.put("tag", outboundTag)
                xrayOutbounds.put(config)
                xrayInbounds.put(
                    JSONObject()
                        .put("tag", inboundTag)
                        .put("listen", "127.0.0.1")
                        .put("port", bridgePort)
                        .put("protocol", "socks")
                        .put("settings", JSONObject().put("auth", "noauth").put("udp", true)),
                )
                xrayRules.put(
                    JSONObject()
                        .put("type", "field")
                        .put("inboundTag", JSONArray(listOf(inboundTag)))
                        .put("outboundTag", outboundTag),
                )
                singOutbounds.put(
                    JSONObject()
                        .put("type", "socks")
                        .put("tag", tag)
                        .put("server", "127.0.0.1")
                        .put("server_port", bridgePort)
                        .put("version", "5"),
                )
                xrayMembers++
            } else {
                sanitizeSingBoxOutbound(config)
                config.put("tag", tag)
                singOutbounds.put(config)
            }
            memberTags.put(tag)
        }
        require(memberTags.length() > 0) { "нет корректных ключей" }
        val expected = minOf(EXPECTED, memberTags.length())
        val selector = JSONObject()
            .put("type", "auto-selector")
            .put("tag", PROXY_TAG)
            .put("outbounds", memberTags)
            .put("url", probeUrl)
            .put("interval", "${SELECTOR_INTERVAL_SEC}s")
            .put("bench_interval", "${maxOf(SELECTOR_INTERVAL_SEC, (2 * memberTags.length()).coerceIn(600, 1800))}s")
            .put("watch_interval", "${minOf(15, SELECTOR_INTERVAL_SEC)}s")
            .put("active_size", expected + ACTIVE_MARGIN)
            .put("sampling", 10)
            .put("tolerance", 300)
            .put("expected", expected)
            .put("dial_retries", 2)
            .put("interrupt_exist_connections", true)
            .put("strategy", "latency")
            .put("passive", JSONObject().put("enabled", true).put("site_memory", "60m"))
        val outbounds = JSONArray()
            .put(selector)
            .put(JSONObject().put("type", "direct").put("tag", "direct"))
        for (i in 0 until singOutbounds.length()) outbounds.put(singOutbounds.get(i))
        val inbound = JSONObject()
            .put("type", "socks")
            .put("tag", "proxy-in")
            .put("listen", "127.0.0.1")
            .put("listen_port", socksPort)
            .put(
                "users",
                JSONArray().put(JSONObject().put("username", username).put("password", password)),
            )
        val dns = JSONObject()
            .put("servers", JSONArray()
                .put(JSONObject().put("type", "local").put("tag", "dns-direct"))
                .put(
                    JSONObject()
                        .put("type", "https")
                        .put("tag", "dns-proxy")
                        .put("server", "1.1.1.1")
                        .put("detour", PROXY_TAG),
                ),
            )
            .put("final", "dns-proxy")
            .put("independent_cache", true)
        val rules = JSONArray()
            .put(JSONObject().put("port", 53).put("action", "hijack-dns"))
            .put(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
            .put(JSONObject().put("ip_is_private", true).put("outbound", "direct"))
        val route = JSONObject()
            .put("rules", rules)
            .put("final", PROXY_TAG)
            .put("auto_detect_interface", false)
            .put("default_domain_resolver", "dns-direct")
        val singBox = JSONObject()
            .put("log", JSONObject().put("level", "warn").put("timestamp", false))
            .put("inbounds", JSONArray().put(inbound))
            .put("outbounds", outbounds)
            .put("dns", dns)
            .put("route", route)
        val xrayJson = if (xrayOutbounds.length() > 0) {
            JSONObject()
                .put("log", JSONObject().put("loglevel", "warning").put("access", "none"))
                .put("inbounds", xrayInbounds)
                .put("outbounds", xrayOutbounds)
                .put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", xrayRules))
                .toString()
        } else {
            null
        }
        XrayGeneratedConfig(
            singBoxJson = singBox.toString(),
            xrayJson = xrayJson,
            socksPort = socksPort,
            username = username,
            password = password,
            memberCount = memberTags.length(),
            xrayMemberCount = xrayMembers,
        )
    }
}
