package dev.framecraft.app.xray
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
    private const val CHAIN_TAG = "ray-chain"
    private const val WARP_TAG = "ray-warp"
    private const val HTTP_CLIENT_TAG = "ray-http"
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
        options: RayBuildOptions = RayBuildOptions(),
    ): Result<XrayGeneratedConfig> = runCatching {
        require(nodes.isNotEmpty()) { UiText.get(R.string.ui_net_podhodyaschih_klyuchey) }
        require(socksPort in 1..65535) { UiText.get(R.string.ui_nekorrektnyy_port) }
        val preferred = RayConfig.normalizeEngine(options.engine)
        val converted = nodes.mapNotNull { node ->
            if (preferred == RayConfig.ENGINE_AUTO) node else RayEngineConverter.convert(node, preferred)
        }
        require(converted.isNotEmpty()) { UiText.get(R.string.ui_net_klyuchey_dlya_vybrannogo_dvizhka) }
        val usedPorts = HashSet<Int>()
        val allocator = allocatePort ?: ::allocateBridgePort
        val singOutbounds = JSONArray()
        val memberTags = JSONArray()
        val memberNames = ArrayList<String>()
        val memberMeta = ArrayList<Triple<String, String, String>>()
        val xrayInbounds = JSONArray()
        val xrayOutbounds = JSONArray()
        val xrayRules = JSONArray()
        var xrayMembers = 0
        var xrayChained = false
        selectNodes(converted).forEachIndexed { index, node ->
            val config = runCatching { JSONObject(node.configJson) }.getOrNull() ?: return@forEachIndexed
            val tag = "node-$index"
            if (node.engine == XrayCatalog.ENGINE_XRAY) {
                val bridgePort = allocator(usedPorts, socksPort)
                val inboundTag = "xray-in-$index"
                val outboundTag = "xray-out-$index"
                if (options.tlsFragment) RayConfigParts.applyXrayFragment(config)
                if (options.chainPort > 0) {
                    RayConfigParts.applyXrayChain(config)
                    xrayChained = true
                }
                RayConfigParts.applyXrayMux(config, options)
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
                if (options.tlsFragment) RayConfigParts.applySingFragment(config)
                RayConfigParts.applySingMux(config, options)
                if (options.chainPort > 0) config.put("detour", CHAIN_TAG)
                config.put("tag", tag)
                singOutbounds.put(config)
            }
            memberTags.put(tag)
            memberNames += node.name
            memberMeta += Triple(node.fingerprint, node.originFingerprint, tag)
        }
        require(memberTags.length() > 0) { UiText.get(R.string.ui_net_korrektnyh_klyuchey) }
        val selectedTag = when (RayConfig.normalizeBalancer(options.balancer)) {
            RayConfig.BALANCER_MANUAL -> {
                val wanted = options.selectedFingerprint.trim()
                memberMeta.firstOrNull { wanted.isNotEmpty() && it.first == wanted }?.third
                    ?: memberMeta.firstOrNull { wanted.isNotEmpty() && it.second == wanted }?.third
                    ?: memberTags.optString(0)
            }
            else -> memberTags.optString(0)
        }
        val selector = RayConfigParts.buildSelector(
            memberTags,
            memberNames,
            memberMeta.map { it.first },
            memberMeta.map { it.second },
            probeUrl,
            options,
            selectedTag,
        )
        val outbounds = JSONArray()
            .put(selector)
            .put(JSONObject().put("type", "direct").put("tag", "direct"))
        for (i in 0 until singOutbounds.length()) outbounds.put(singOutbounds.get(i))
        if (options.chainPort > 0) {
            outbounds.put(
                JSONObject()
                    .put("type", "socks")
                    .put("tag", CHAIN_TAG)
                    .put("server", "127.0.0.1")
                    .put("server_port", options.chainPort)
                    .put("version", "5"),
            )
        }
        val inbound = JSONObject()
            .put("type", "socks")
            .put("tag", "proxy-in")
            .put("listen", "127.0.0.1")
            .put("listen_port", socksPort)
            .put(
                "users",
                JSONArray().put(JSONObject().put("username", username).put("password", password)),
            )
        val remoteDns = RayRouteRules.parseDns(options.remoteDns, "dns-proxy", PROXY_TAG)
            ?: JSONObject()
                .put("type", "https")
                .put("tag", "dns-proxy")
                .put("server", "1.1.1.1")
                .put("detour", PROXY_TAG)
        val dns = RayConfigParts.buildDns(remoteDns, options.fakeDns)
        val rules = JSONArray()
        if (options.sniff) rules.put(JSONObject().put("action", "sniff"))
        rules.put(JSONObject().put("port", 53).put("action", "hijack-dns"))
        rules.put(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
        rules.put(JSONObject().put("ip_is_private", true).put("outbound", "direct"))
        RayRouteRules.ruleObjects(options.routeRules).forEach { rules.put(it) }
        if (options.blockQuic) {
            rules.put(JSONObject().put("port", 443).put("network", "udp").put("action", "reject"))
        }
        val route = JSONObject()
            .put("rules", rules)
            .put("final", PROXY_TAG)
            .put("auto_detect_interface", false)
            .put("default_domain_resolver", "dns-direct")
        val ruleSets = RayRouteRules.ruleSets(options.routeRules)
        if (ruleSets.isNotEmpty()) {
            val array = JSONArray()
            ruleSets.forEach { array.put(RayRuleSets.toJson(it)) }
            route.put("rule_set", array)
            route.put("default_http_client", HTTP_CLIENT_TAG)
        }
        val singBox = JSONObject()
            .put("log", JSONObject().put("level", "warn").put("timestamp", false))
            .put("inbounds", JSONArray().put(inbound))
            .put("outbounds", outbounds)
            .put("dns", dns)
            .put("route", route)
        if (options.fakeDns) {
            singBox.put(
                "experimental",
                JSONObject().put("cache_file", JSONObject().put("enabled", true).put("store_fakeip", true)),
            )
        }
        if (ruleSets.isNotEmpty()) {
            singBox.put(
                "http_clients",
                JSONArray().put(JSONObject().put("tag", HTTP_CLIENT_TAG).put("detour", PROXY_TAG)),
            )
        }
        if (xrayChained) {
            xrayOutbounds.put(
                JSONObject()
                    .put("tag", WARP_TAG)
                    .put("protocol", "socks")
                    .put(
                        "settings",
                        JSONObject().put(
                            "servers",
                            JSONArray().put(
                                JSONObject()
                                    .put("address", "127.0.0.1")
                                    .put("port", options.chainPort)
                                    .put("users", JSONArray().put(JSONObject().put("user", "").put("pass", ""))),
                            ),
                        ),
                    ),
            )
        }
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
