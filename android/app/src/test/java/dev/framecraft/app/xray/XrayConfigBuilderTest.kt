package dev.framecraft.app.xray

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XrayConfigBuilderTest {
    private val singNode = XrayParsedNode(
        protocol = "trojan",
        engine = XrayCatalog.ENGINE_SINGBOX,
        configJson = """{"type":"trojan","server":"t.example.com","server_port":443,"password":"pw"}""",
    )
    private val xrayNode = XrayVlessParser.parse(
        "vless://9e3b70c9-7966-56dc-bbd7-4533732668ca@185.147.26.219:8443?security=reality&sni=sso.illusion-id.ru&pbk=L44ElLSfe-KeR0VgNkBIscg3PpU4a3RMWDyrufazv3M&sid=b10536b04c51294d&type=xhttp&path=%2F&mode=auto&fp=android#node",
    )!!

    private fun node(p: XrayParsedNode, i: Int) = XrayNode(
        source = "s",
        group = XrayCatalog.GROUP_LTE,
        fingerprint = XrayCache.fingerprint(p.engine, p.configJson),
        protocol = p.protocol,
        engine = p.engine,
        configJson = p.configJson,
    )

    @Test
    fun buildsBalancerWithDnsAndRoutes() {
        val result = XrayConfigBuilder.build(
            nodes = listOf(node(singNode, 0), node(xrayNode, 1)),
            probeUrl = XrayProbeSelector.urls.first(),
            socksPort = 1080,
            username = "u",
            password = "p",
            allocatePort = { used, _ -> 19000 + used.size },
        ).getOrThrow()
        assertEquals(2, result.memberCount)
        assertEquals(1, result.xrayMemberCount)
        val sing = JSONObject(result.singBoxJson)
        val outbounds = sing.getJSONArray("outbounds")
        val selector = outbounds.getJSONObject(0)
        assertEquals("auto-selector", selector.getString("type"))
        assertEquals("proxy", selector.getString("tag"))
        assertEquals(2, selector.getJSONArray("outbounds").length())
        assertEquals("http://captive.apple.com/hotspot-detect.html", selector.getString("url"))
        assertEquals("60s", selector.getString("interval"))
        assertEquals(10, selector.getInt("sampling"))
        assertEquals(300, selector.getInt("tolerance"))
        assertEquals(2, selector.getInt("expected"))
        assertEquals(2, selector.getInt("dial_retries"))
        assertTrue(selector.getBoolean("interrupt_exist_connections"))
        assertEquals("latency", selector.getString("strategy"))
        assertFalse(selector.has("stall_check"))
        assertTrue(selector.getJSONObject("passive").getBoolean("enabled"))
        assertEquals("direct", outbounds.getJSONObject(1).getString("tag"))
        val bridge = outbounds.getJSONObject(3)
        assertEquals("socks", bridge.getString("type"))
        assertEquals(19000, bridge.getInt("server_port"))
        val inbound = sing.getJSONArray("inbounds").getJSONObject(0)
        assertEquals("127.0.0.1", inbound.getString("listen"))
        assertEquals(1080, inbound.getInt("listen_port"))
        val user = inbound.getJSONArray("users").getJSONObject(0)
        assertEquals("u", user.getString("username"))
        assertEquals("p", user.getString("password"))
        val dns = sing.getJSONObject("dns")
        assertEquals("dns-proxy", dns.getString("final"))
        val dnsServers = dns.getJSONArray("servers")
        assertEquals("local", dnsServers.getJSONObject(0).getString("type"))
        assertEquals("dns-direct", dnsServers.getJSONObject(0).getString("tag"))
        assertEquals("1.1.1.1", dnsServers.getJSONObject(1).getString("server"))
        assertEquals("proxy", dnsServers.getJSONObject(1).getString("detour"))
        val route = sing.getJSONObject("route")
        assertEquals("proxy", route.getString("final"))
        assertEquals("dns-direct", route.getString("default_domain_resolver"))
        val rules = route.getJSONArray("rules")
        assertEquals("sniff", rules.getJSONObject(0).getString("action"))
        assertEquals("hijack-dns", rules.getJSONObject(1).getString("action"))
        assertEquals(53, rules.getJSONObject(1).getInt("port"))
        assertEquals("hijack-dns", rules.getJSONObject(2).getString("action"))
        assertEquals("direct", rules.getJSONObject(3).getString("outbound"))
        assertTrue(rules.getJSONObject(3).getBoolean("ip_is_private"))

        assertNotNull(result.xrayJson)
        val xray = JSONObject(result.xrayJson!!)
        val inbounds = xray.getJSONArray("inbounds")
        assertEquals(1, inbounds.length())
        assertEquals(19000, inbounds.getJSONObject(0).getInt("port"))
        assertEquals("noauth", inbounds.getJSONObject(0).getJSONObject("settings").getString("auth"))
        val xrayOutbounds = xray.getJSONArray("outbounds")
        assertEquals(1, xrayOutbounds.length())
        assertEquals("xray-out-1", xrayOutbounds.getJSONObject(0).getString("tag"))
        val xrayRules = xray.getJSONObject("routing").getJSONArray("rules")
        assertEquals("xray-in-1", xrayRules.getJSONObject(0).getJSONArray("inboundTag").getString(0))
        assertEquals("xray-out-1", xrayRules.getJSONObject(0).getString("outboundTag"))
    }

    @Test
    fun singBoxOnlyHasNoXrayConfig() {
        val result = XrayConfigBuilder.build(
            listOf(node(singNode, 0)),
            XrayProbeSelector.urls.first(),
            1080,
            "u",
            "p",
        ).getOrThrow()
        assertEquals(null, result.xrayJson)
        assertEquals(0, result.xrayMemberCount)
        assertEquals(1, result.memberCount)
    }

    @Test
    fun rejectsEmptyAndInvalidNodes() {
        assertTrue(XrayConfigBuilder.build(emptyList(), "https://x", 1080, "u", "p").isFailure)
        val bad = XrayNode("s", "lte", "f", "vless", XrayCatalog.ENGINE_SINGBOX, "not-json")
        assertTrue(XrayConfigBuilder.build(listOf(bad), "https://x", 1080, "u", "p").isFailure)
        assertTrue(XrayConfigBuilder.build(listOf(node(singNode, 0)), "https://x", 0, "u", "p").isFailure)
        assertEquals(XrayProbeSelector.urls, XrayProbeSelector.urls.distinct())
        assertEquals("http://captive.apple.com/hotspot-detect.html", XrayProbeSelector.urlAt(0))
        assertEquals(0, XrayProbeSelector.nextIndex(XrayProbeSelector.urls.size - 1))
    }

    @Test
    fun sanitizesSingBoxUtlsFingerprintsInCachedNodes() {
        val unsafe = XrayNode(
            "s", XrayCatalog.GROUP_LTE, "f1", "trojan", XrayCatalog.ENGINE_SINGBOX,
            """{"type":"trojan","server":"a.example.com","server_port":443,"password":"pw","tls":{"enabled":true,"utls":{"enabled":true,"fingerprint":"unsafe"}}}""",
        )
        val legacy = XrayNode(
            "s", XrayCatalog.GROUP_LTE, "f2", "trojan", XrayCatalog.ENGINE_SINGBOX,
            """{"type":"trojan","server":"b.example.com","server_port":443,"password":"pw","tls":{"enabled":true,"utls":{"enabled":true,"fingerprint":"RandomizedNoALPN"}}}""",
        )
        val result = XrayConfigBuilder.build(listOf(unsafe, legacy), XrayProbeSelector.urls.first(), 1080, "u", "p").getOrThrow()
        val outbounds = JSONObject(result.singBoxJson).getJSONArray("outbounds")
        val firstTls = outbounds.getJSONObject(2).getJSONObject("tls")
        assertTrue(firstTls.getBoolean("enabled"))
        assertFalse(firstTls.has("utls"))
        val secondUtls = outbounds.getJSONObject(3).getJSONObject("tls").getJSONObject("utls")
        assertEquals("randomized", secondUtls.getString("fingerprint"))
    }

    @Test
    fun selectsMembersFairlyAcrossSourcesAndCapsCount() {
        val sourceA = (0 until 5).map { node(singNode, it).copy(source = "a", fingerprint = "a$it") }
        val sourceB = (0 until 3).map { node(singNode, it + 10).copy(source = "b", fingerprint = "b$it") }
        val selected = XrayConfigBuilder.selectNodes(sourceA + sourceB, limit = 4)
        assertEquals(listOf("a", "b", "a", "b"), selected.map { it.source })
        val many = (0 until 350).map { node(singNode, it).copy(source = "a", fingerprint = "f$it") }
        assertEquals(XrayConfigBuilder.MAX_MEMBERS, XrayConfigBuilder.selectNodes(many).size)
    }
}
