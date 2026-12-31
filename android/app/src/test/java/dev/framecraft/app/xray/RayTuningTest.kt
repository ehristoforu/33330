package dev.framecraft.app.xray

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class RayTuningTest {
    private fun node(
        name: String,
        config: String,
        engine: String = XrayCatalog.ENGINE_SINGBOX,
        fp: String = "",
    ) = XrayNode(
        source = "s",
        group = XrayCatalog.GROUP_CUSTOM,
        fingerprint = fp.ifBlank { XrayCache.fingerprint(engine, config) },
        protocol = runCatching { JSONObject(config).optString("type").ifBlank { JSONObject(config).optString("protocol") } }.getOrDefault("vless"),
        engine = engine,
        configJson = config,
        name = name,
    )

    private val trojan = """{"type":"trojan","server":"a.example.com","server_port":443,"password":"pw","tls":{"enabled":true,"server_name":"a.example.com"}}"""
    private val trojanB = """{"type":"trojan","server":"b.example.com","server_port":443,"password":"pw"}"""
    private val vless = """{"type":"vless","server":"v.example.com","server_port":443,"uuid":"11111111-1111-1111-1111-111111111111"}"""

    @Test
    fun muxAppliedToSingBoxAndXrayOutbounds() {
        val sing = XrayConfigBuilder.build(
            listOf(node("A", trojan)),
            "https://probe",
            1080,
            "u",
            "p",
            options = RayBuildOptions(mux = RayTuning.MUX_YAMUX, muxCount = 16),
        ).getOrThrow()
        val singOut = JSONObject(sing.singBoxJson).getJSONArray("outbounds").getJSONObject(2).getJSONObject("mux")
        assertTrue(singOut.getBoolean("enabled"))
        assertEquals("yamux", singOut.getString("protocol"))
        assertEquals(16, singOut.getInt("max_connections"))

        val xray = XrayConfigBuilder.build(
            listOf(node("V", vless)),
            "https://probe",
            1080,
            "u",
            "p",
            allocatePort = { _, _ -> 19010 },
            options = RayBuildOptions(engine = XrayCatalog.ENGINE_XRAY, mux = RayTuning.MUX_SMUX, muxCount = 32),
        ).getOrThrow()
        val outbound = JSONObject(xray.xrayJson!!).getJSONArray("outbounds").getJSONObject(0)
        val multiplex = outbound.getJSONObject("settings").getJSONObject("multiplex")
        assertEquals(32, multiplex.getInt("maxInnerConns"))
        assertEquals(16, multiplex.getInt("xudpMaxInnerConns"))
        assertEquals("reject", multiplex.getString("xudpProxyUDP443"))
    }

    @Test
    fun xrayTlsFragmentUsesFinalmask() {
        val xrayConfig = """{"protocol":"trojan","settings":{"servers":[{"address":"x.example.com","port":443,"password":"pw"}]},"streamSettings":{"network":"tcp","security":"tls","tlsSettings":{"serverName":"x.example.com"}}}"""
        val built = XrayConfigBuilder.build(
            listOf(node("X", xrayConfig, engine = XrayCatalog.ENGINE_XRAY)),
            "https://probe",
            1080,
            "u",
            "p",
            allocatePort = { _, _ -> 19011 },
            options = RayBuildOptions(tlsFragment = true),
        ).getOrThrow()
        val stream = JSONObject(built.xrayJson!!).getJSONArray("outbounds").getJSONObject(0).getJSONObject("streamSettings")
        val mask = stream.getJSONObject("finalmask").getJSONArray("tcp").getJSONObject(0)
        assertEquals("fragment", mask.getString("type"))
        assertEquals("tlshello", mask.getJSONObject("settings").getString("packets"))
        assertEquals("10-20", mask.getJSONObject("settings").getString("length"))
    }

    @Test
    fun fakeDnsAddsServerRuleAndCache() {
        val built = XrayConfigBuilder.build(
            listOf(node("A", trojan)),
            "https://probe",
            1080,
            "u",
            "p",
            options = RayBuildOptions(fakeDns = true, sniff = false),
        ).getOrThrow()
        val sing = JSONObject(built.singBoxJson)
        val servers = sing.getJSONObject("dns").getJSONArray("servers")
        assertEquals(3, servers.length())
        assertEquals("fakeip", servers.getJSONObject(2).getString("type"))
        assertEquals("dns-fake", servers.getJSONObject(2).getString("tag"))
        val dnsRule = sing.getJSONObject("dns").getJSONArray("rules").getJSONObject(0)
        assertEquals("dns-fake", dnsRule.getString("server"))
        val cache = sing.getJSONObject("experimental").getJSONObject("cache_file")
        assertTrue(cache.getBoolean("store_fakeip"))
        val rules = sing.getJSONObject("route").getJSONArray("rules")
        assertEquals(3, rules.length())
    }

    @Test
    fun geoAndUrlRuleSetsAreEmitted() {
        val raw = listOf(
            "geosite:category-ads-all",
            "block:geoip:cn",
            "ruleset:https://example.com/rules/a.srs",
            "ruleset:https://example.com/rules/b.json?v=1",
        ).joinToString("\n")
        val built = XrayConfigBuilder.build(
            listOf(node("A", trojan)),
            "https://probe",
            1080,
            "u",
            "p",
            options = RayBuildOptions(routeRules = raw, sniff = false),
        ).getOrThrow()
        val sing = JSONObject(built.singBoxJson)
        val route = sing.getJSONObject("route")
        val sets = route.getJSONArray("rule_set")
        assertEquals(4, sets.length())
        val tags = (0 until sets.length()).map { sets.getJSONObject(it).getString("tag") }.toSet()
        assertTrue("geosite-category-ads-all" in tags)
        assertTrue("geoip-cn" in tags)
        val jsonSet = (0 until sets.length()).map { sets.getJSONObject(it) }.first { it.getString("url").contains("b.json") }
        assertEquals("source", jsonSet.getString("format"))
        assertEquals("ray-http", route.getString("default_http_client"))
        val client = sing.getJSONArray("http_clients").getJSONObject(0)
        assertEquals("proxy", client.getString("detour"))
        val rules = route.getJSONArray("rules")
        val reject = (0 until rules.length()).map { rules.getJSONObject(it) }.first { it.optString("action") == "reject" }
        assertEquals("geoip-cn", reject.getJSONArray("rule_set").getString(0))
        val direct = (0 until rules.length()).map { rules.getJSONObject(it) }.first { it.optString("outbound") == "direct" && it.has("rule_set") }
        assertEquals("geosite-category-ads-all", direct.getJSONArray("rule_set").getString(0))
    }

    @Test
    fun priorityTiersAndAutoOptionsBuildSelector() {
        val nodes = listOf(
            node("DE One", trojan, fp = "fa"),
            node("NL Two", trojanB, fp = "fb"),
            node("DE Two", """{"type":"trojan","server":"c.example.com","server_port":443,"password":"pw"}""", fp = "fc"),
        )
        val built = XrayConfigBuilder.build(
            nodes,
            "https://probe",
            1080,
            "u",
            "p",
            options = RayBuildOptions(
                balancer = RayConfig.BALANCER_AUTO,
                autoStrategy = RayTuning.STRATEGY_PRIORITY,
                autoTiers = "DE\nNL\nNone",
                autoBalance = true,
                autoBalanceMode = RayTuning.BALANCE_CONNECTION,
                autoMaxRttMs = 600,
                autoPinnedFingerprint = "fb",
                autoConnectivityUrl = "http://cp.cloudflare.com/generate_204",
                autoStallCheck = true,
            ),
        ).getOrThrow()
        val selector = JSONObject(built.singBoxJson).getJSONArray("outbounds").getJSONObject(0)
        assertEquals("priority", selector.getString("strategy"))
        val tiers = selector.getJSONArray("tiers")
        assertEquals(3, tiers.length())
        assertEquals(2, tiers.getJSONArray(0).length())
        assertEquals(1, tiers.getJSONArray(1).length())
        assertEquals(0, tiers.getJSONArray(2).length())
        assertEquals(3, selector.getInt("failback_checks"))
        assertEquals("60s", selector.getString("failback_delay"))
        assertTrue(selector.getBoolean("balance"))
        assertEquals("connection", selector.getString("balance_mode"))
        assertEquals("30s", selector.getString("balance_interval"))
        assertEquals("600ms", selector.getString("max_rtt"))
        assertEquals("node-1", selector.getString("pinned"))
        assertEquals("http://cp.cloudflare.com/generate_204", selector.getString("connectivity_url"))
        assertTrue(selector.getBoolean("stall_check"))
    }

    @Test
    fun echRoundTripsBetweenEnginesAndLinks() {
        val configB64 = Base64.getUrlEncoder().withoutPadding().encodeToString("ech-test-value".toByteArray())
        val sing = """{"type":"vless","server":"e.example.com","server_port":443,"uuid":"11111111-1111-1111-1111-111111111111","tls":{"enabled":true,"server_name":"e.example.com","ech":{"enabled":true,"config":"$configB64"}}}"""
        val xray = RayEngineConverter.convert(node("E", sing), XrayCatalog.ENGINE_XRAY)!!
        val xrayObj = JSONObject(xray.configJson)
        val tls = xrayObj.getJSONObject("streamSettings").getJSONObject("tlsSettings")
        assertEquals(configB64, tls.getString("echConfigList"))
        val back = RayEngineConverter.convert(xray, XrayCatalog.ENGINE_SINGBOX)!!
        val ech = JSONObject(back.configJson).getJSONObject("tls").getJSONObject("ech")
        assertTrue(ech.getBoolean("enabled"))
        assertEquals(configB64, ech.getString("config"))
        val link = "vless://11111111-1111-1111-1111-111111111111@e.example.com:443?security=tls&sni=e.example.com&ech=$configB64#E"
        val parsed = XrayVlessParser.parse(link)!!
        val parsedTls = JSONObject(parsed.configJson).getJSONObject("streamSettings").getJSONObject("tlsSettings")
        assertEquals(configB64, parsedTls.getString("echConfigList"))
    }

    @Test
    fun shareLinksCoverProtocols() {
        val vlessNode = node(
            "Vless WS",
            """{"type":"vless","server":"v.example.com","server_port":443,"uuid":"11111111-1111-1111-1111-111111111111","flow":"xtls-rprx-vision","tls":{"enabled":true,"server_name":"cdn.example.com","utls":{"enabled":true,"fingerprint":"chrome"}},"transport":{"type":"ws","path":"/ws","headers":{"Host":"cdn.example.com"}}}""",
        )
        val vlessLink = RayShareLink.link(vlessNode)!!
        assertTrue(vlessLink.startsWith("vless://11111111-1111-1111-1111-111111111111@v.example.com:443?"))
        assertTrue(vlessLink.contains("security=tls"))
        assertTrue(vlessLink.contains("sni=cdn.example.com"))
        assertTrue(vlessLink.contains("path=%2Fws"))
        assertTrue(vlessLink.contains("host=cdn.example.com"))
        assertTrue(vlessLink.contains("fp=chrome"))
        assertTrue(vlessLink.contains("#Vless%20WS"))

        val ssNode = node("SS", """{"type":"shadowsocks","server":"s.example.com","server_port":8388,"method":"aes-256-gcm","password":"secret"}""")
        assertTrue(RayShareLink.link(ssNode)!!.startsWith("ss://"))
        val hyNode = node("HY", """{"type":"hysteria2","server":"h.example.com","server_port":443,"password":"pw","tls":{"enabled":true,"server_name":"h.example.com"}}""")
        assertTrue(RayShareLink.link(hyNode)!!.startsWith("hysteria2://"))
        val xrayNode = node("X", """{"protocol":"trojan","settings":{"address":"x.example.com","port":443,"password":"pw"},"streamSettings":{"network":"tcp","security":"tls","tlsSettings":{"serverName":"x.example.com"}}}""", XrayCatalog.ENGINE_XRAY)
        val xrayLink = RayShareLink.link(xrayNode)!!
        assertTrue(xrayLink.startsWith("trojan://pw@x.example.com:443?"))
        assertNotNull(RayShareLink.link(vlessNode))
    }
}
