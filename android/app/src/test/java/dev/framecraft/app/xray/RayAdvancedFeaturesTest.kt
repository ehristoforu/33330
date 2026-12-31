package dev.framecraft.app.xray

import dev.framecraft.app.data.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RayAdvancedFeaturesTest {
    private fun node(
        name: String,
        host: String,
        protocol: String = "vless",
        config: String = """{"type":"$protocol","server":"$host","server_port":443}""",
        source: String = "s",
    ) = XrayNode(
        source = source,
        group = XrayCatalog.GROUP_CUSTOM,
        fingerprint = XrayCache.fingerprint(XrayCatalog.ENGINE_SINGBOX, config),
        protocol = protocol,
        engine = XrayCatalog.ENGINE_SINGBOX,
        configJson = config,
        name = name,
    )

    @Test
    fun nodeFilterAppliesIncludeExcludeProtocolsAndInsecure() {
        val insecure = """{"type":"trojan","server":"insecure.example.com","server_port":443,"password":"pw","tls":{"enabled":true,"insecure":true}}"""
        val nodes = listOf(
            node("Germany DE", "de.example.com", protocol = "vless"),
            node("Test Node", "test.example.com", protocol = "trojan"),
            node("US", "us.example.com", protocol = "shadowsocks"),
            node("Insecure", "insecure.example.com", protocol = "trojan", config = insecure),
        )
        val settings = AppSettings(
            rayFilterInclude = "de, us, insecure",
            rayFilterExclude = "test",
            rayFilterProtocols = "vless, trojan",
            rayDropInsecure = true,
        )
        val filtered = RayNodeFilter.apply(nodes, settings)
        assertEquals(listOf("de.example.com"), filtered.map { JSONObject(it.configJson).getString("server") })
        val withoutInsecureFilter = RayNodeFilter.apply(nodes, settings.copy(rayDropInsecure = false))
        assertEquals(
            setOf("de.example.com", "insecure.example.com"),
            withoutInsecureFilter.map { JSONObject(it.configJson).getString("server") }.toSet(),
        )
        assertEquals(nodes, RayNodeFilter.apply(nodes, AppSettings()))
    }

    @Test
    fun routeRulesParseDirectBlockAndCidrs() {
        val parsed = RayRouteRules.parse(
            "domain:Example.com\nip:10.0.0.0/8\nkeyword:track\nblock:ads.test\n!bad.org\nblock:keyword:spy\nbad cidr\n",
        )
        assertEquals(listOf("example.com"), parsed.directSuffixes)
        assertEquals(listOf("track"), parsed.directKeywords)
        assertEquals(listOf("10.0.0.0/8"), parsed.directCidrs)
        assertEquals(listOf("ads.test", "bad.org"), parsed.blockSuffixes)
        assertEquals(listOf("spy"), parsed.blockKeywords)
        val rules = RayRouteRules.ruleObjects("domain:example.org\nblock:ads.example")
        assertEquals(2, rules.size)
        assertEquals("reject", rules[0].getString("action"))
        assertEquals("ads.example", rules[0].getJSONArray("domain_suffix").getString(0))
        assertEquals("direct", rules[1].getString("outbound"))
        assertEquals("example.org", rules[1].getJSONArray("domain_suffix").getString(0))
    }

    @Test
    fun dnsParserSupportsSchemes() {
        val https = RayRouteRules.parseDns("https://1.1.1.1/dns-query", "remote", "proxy")!!
        assertEquals("https", https.getString("type"))
        assertEquals("1.1.1.1", https.getString("server"))
        assertEquals("proxy", https.getString("detour"))
        assertFalse(https.has("server_port"))
        val tls = RayRouteRules.parseDns("tls://dns.example.com:8853", "remote", "proxy")!!
        assertEquals("tls", tls.getString("type"))
        assertEquals("dns.example.com", tls.getString("server"))
        assertEquals(8853, tls.getInt("server_port"))
        val defaultTls = RayRouteRules.parseDns("tls://dns.example.com", "remote", "proxy")!!
        assertFalse(defaultTls.has("server_port"))
        val udp = RayRouteRules.parseDns("udp://8.8.8.8:5353", "remote", null)!!
        assertEquals("udp", udp.getString("type"))
        assertEquals(5353, udp.getInt("server_port"))
        assertFalse(udp.has("detour"))
        val local = RayRouteRules.parseDns("local", "direct", null)!!
        assertEquals("local", local.getString("type"))
        assertNull(RayRouteRules.parseDns("ftp://1.2.3.4", "x", null))
    }

    @Test
    fun builderAppliesRemoteDnsAndRouteRules() {
        val payload = """{"type":"trojan","server":"t.example.com","server_port":443,"password":"pw"}"""
        val result = XrayConfigBuilder.build(
            listOf(node("T", "t.example.com", protocol = "trojan", config = payload)),
            "https://probe",
            1080,
            "u",
            "p",
            options = RayBuildOptions(
                remoteDns = "tls://dns.example.com:8853",
                routeRules = "domain:example.org\nblock:ads.example",
            ),
        ).getOrThrow()
        val sing = JSONObject(result.singBoxJson)
        val servers = sing.getJSONObject("dns").getJSONArray("servers")
        assertEquals("dns-proxy", servers.getJSONObject(1).getString("tag"))
        assertEquals("tls", servers.getJSONObject(1).getString("type"))
        assertEquals("dns.example.com", servers.getJSONObject(1).getString("server"))
        assertEquals(8853, servers.getJSONObject(1).getInt("server_port"))
        assertEquals("proxy", servers.getJSONObject(1).getString("detour"))
        val rules = sing.getJSONObject("route").getJSONArray("rules")
        val reject = (0 until rules.length()).map { rules.getJSONObject(it) }.first { it.optString("action") == "reject" }
        assertEquals("ads.example", reject.getJSONArray("domain_suffix").getString(0))
        val direct = (0 until rules.length()).map { rules.getJSONObject(it) }.first { it.optString("outbound") == "direct" && it.has("domain_suffix") }
        assertEquals("example.org", direct.getJSONArray("domain_suffix").getString(0))
    }

    @Test
    fun cdnExpandsDomainFrontedNodes() {
        val config = """{"type":"vless","server":"edge.example.com","server_port":443,"uuid":"11111111-1111-1111-1111-111111111111","transport":{"type":"ws","path":"/ws","headers":{"Host":"cdn.example.com"}},"tls":{"enabled":true,"server_name":"cdn.example.com"}}"""
        val origin = node("n", "edge.example.com", config = config)
        val expanded = RayCdn.expand(listOf(origin), edges = listOf("104.21.33.59"))
        assertEquals(2, expanded.size)
        assertEquals("104.21.33.59", JSONObject(expanded[1].configJson).getString("server"))
        assertEquals("cdn.example.com", JSONObject(expanded[1].configJson).getJSONObject("transport").getJSONObject("headers").getString("Host"))
        assertEquals(origin.fingerprint, expanded[1].originFingerprint)
    }

    @Test
    fun batchMemberParsingAndMapping() {
        val member = RayBatchTest.parseMemberLine("XRAY_MEMBER|tag=node-0|state=active|avg=55|min=40|max=70|samples=3|sel=1|error=")!!
        assertEquals("node-0", member.tag)
        assertEquals(55, member.averageMs)
        assertEquals(3, member.samples)
        assertNull(RayBatchTest.parseMemberLine("XRAY_MEMBER|tag=proxy|state=active|avg=10|samples=1|error="))
        val nodes = listOf(node("A", "a.example.com"), node("B", "b.example.com"))
        val results = RayBatchTest.toResults(
            nodes,
            mapOf(
                "node-0" to member,
                "node-1" to RayBatchMember(tag = "node-1", samples = 1, state = "dead", error = "timeout"),
            ),
        )
        assertEquals(55, results[0].latencyMs)
        assertEquals("timeout", results[1].error)
        assertEquals("нет данных", RayBatchTest.toResults(nodes, emptyMap())[0].error)
    }

    @Test
    fun warpAutoTransportNormalizes() {
        assertEquals(RayConfig.WARP_AUTO, RayConfig.normalizeWarpTransport("auto"))
        assertEquals("Авто", RayConfig.warpTransportLabel("auto"))
        assertEquals(RayConfig.WARP_AWG, RayConfig.normalizeWarpTransport("amneziawg"))
        assertEquals("MASQUE", RayConfig.warpTransportLabel("unknown"))
        assertNotNull(RayConfig.normalizeFullUrl("https://example.com/sub"))
    }
}
