package dev.framecraft.app.xray

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RayConfigOptionsTest {
    private fun node(config: String, engine: String = XrayCatalog.ENGINE_SINGBOX, fp: String = "") = XrayNode(
        source = "s",
        group = XrayCatalog.GROUP_CUSTOM,
        fingerprint = fp.ifBlank { XrayCache.fingerprint(engine, config) },
        protocol = "trojan",
        engine = engine,
        configJson = config,
        name = "Node",
    )

    private val singA = """{"type":"trojan","server":"a.example.com","server_port":443,"password":"pw"}"""
    private val singB = """{"type":"trojan","server":"b.example.com","server_port":443,"password":"pw"}"""

    @Test
    fun manualBalancerPutsSelectedNodeFirstAsDefault() {
        val a = node(singA, fp = "fa")
        val b = node(singB, fp = "fb")
        val result = XrayConfigBuilder.build(
            listOf(a, b),
            "https://probe",
            1080,
            "u",
            "p",
            options = RayBuildOptions(balancer = RayConfig.BALANCER_MANUAL, selectedFingerprint = "fb"),
        ).getOrThrow()
        val selector = JSONObject(result.singBoxJson).getJSONArray("outbounds").getJSONObject(0)
        assertEquals("selector", selector.getString("type"))
        assertEquals("node-1", selector.getString("default"))
        assertEquals("node-1", selector.getJSONArray("outbounds").getString(0))
        assertEquals("node-0", selector.getJSONArray("outbounds").getString(1))
    }

    @Test
    fun urltestBalancerBuildsUrltestGroup() {
        val result = XrayConfigBuilder.build(
            listOf(node(singA)),
            "https://probe",
            1080,
            "u",
            "p",
            options = RayBuildOptions(balancer = RayConfig.BALANCER_URLTEST),
        ).getOrThrow()
        val selector = JSONObject(result.singBoxJson).getJSONArray("outbounds").getJSONObject(0)
        assertEquals("urltest", selector.getString("type"))
        assertEquals("https://probe", selector.getString("url"))
        assertEquals(50, selector.getInt("tolerance"))
    }

    @Test
    fun chainPortAppliesDetourAndDialerProxy() {
        val xrayConfig = """{"protocol":"trojan","settings":{"servers":[{"address":"x.example.com","port":443,"password":"pw"}]},"streamSettings":{"network":"tcp","security":"tls","tlsSettings":{"serverName":"x.example.com"}}}"""
        val result = XrayConfigBuilder.build(
            listOf(node(singA), node(xrayConfig, XrayCatalog.ENGINE_XRAY)),
            "https://probe",
            1080,
            "u",
            "p",
            allocatePort = { used, _ -> 19000 + used.size },
            options = RayBuildOptions(chainPort = 20999),
        ).getOrThrow()
        val outbounds = JSONObject(result.singBoxJson).getJSONArray("outbounds")
        val singMember = outbounds.getJSONObject(2)
        assertEquals("node-0", singMember.getString("tag"))
        assertEquals("ray-chain", singMember.getString("detour"))
        val chain = outbounds.getJSONObject(outbounds.length() - 1)
        assertEquals("ray-chain", chain.getString("tag"))
        assertEquals(20999, chain.getInt("server_port"))
        val xray = JSONObject(result.xrayJson!!)
        val xrayOutbounds = xray.getJSONArray("outbounds")
        assertEquals(2, xrayOutbounds.length())
        val member = xrayOutbounds.getJSONObject(0)
        assertEquals("ray-warp", member.getJSONObject("streamSettings").getJSONObject("sockopt").getString("dialerProxy"))
        assertEquals("socks", xrayOutbounds.getJSONObject(1).getString("protocol"))
    }

    @Test
    fun enginePreferenceConvertsSingBoxNodesToXray() {
        val result = XrayConfigBuilder.build(
            listOf(node(singA)),
            "https://probe",
            1080,
            "u",
            "p",
            allocatePort = { _, _ -> 19001 },
            options = RayBuildOptions(engine = XrayCatalog.ENGINE_XRAY),
        ).getOrThrow()
        assertEquals(1, result.xrayMemberCount)
        assertNotNull(result.xrayJson)
        val xrayOutbound = JSONObject(result.xrayJson!!).getJSONArray("outbounds").getJSONObject(0)
        assertEquals("trojan", xrayOutbound.getString("protocol"))
        assertEquals("xray-out-0", xrayOutbound.getString("tag"))
        val sing = JSONObject(result.singBoxJson)
        assertNull(sing.getJSONArray("outbounds").getJSONObject(2).optJSONObject("password"))
    }

    @Test
    fun enginePreferenceFailsWhenNothingConvertible() {
        val hysteria = """{"type":"hysteria2","server":"h.example.com","server_port":443,"password":"pw"}"""
        val result = XrayConfigBuilder.build(
            listOf(node(hysteria)),
            "https://probe",
            1080,
            "u",
            "p",
            options = RayBuildOptions(engine = XrayCatalog.ENGINE_XRAY),
        )
        assertTrue(result.isFailure)
    }

    @Test
    fun blockQuicAndTlsFragmentOptions() {
        val tlsNode = """{"type":"trojan","server":"a.example.com","server_port":443,"password":"pw","tls":{"enabled":true,"server_name":"a.example.com"}}"""
        val result = XrayConfigBuilder.build(
            listOf(node(tlsNode)),
            "https://probe",
            1080,
            "u",
            "p",
            options = RayBuildOptions(tlsFragment = true, blockQuic = true),
        ).getOrThrow()
        val sing = JSONObject(result.singBoxJson)
        val member = sing.getJSONArray("outbounds").getJSONObject(2)
        assertEquals("record", member.getJSONObject("tls").getString("fragment"))
        val rules = sing.getJSONObject("route").getJSONArray("rules")
        val last = rules.getJSONObject(rules.length() - 1)
        assertEquals("reject", last.getString("action"))
        assertEquals(443, last.getInt("port"))
        assertEquals("udp", last.getString("network"))
    }

    @Test
    fun autoSelectorUsesConfiguredParameters() {
        val nodes = listOf(node(singA), node(singB), node(singA.replace("a.example", "c.example")))
        val result = XrayConfigBuilder.build(
            nodes,
            "https://probe",
            1080,
            "u",
            "p",
            options = RayBuildOptions(
                balancer = RayConfig.BALANCER_AUTO,
                autoExpected = 2,
                autoToleranceMs = 700,
                autoIntervalSec = 120,
            ),
        ).getOrThrow()
        val selector = JSONObject(result.singBoxJson).getJSONArray("outbounds").getJSONObject(0)
        assertEquals("auto-selector", selector.getString("type"))
        assertEquals(2, selector.getInt("expected"))
        assertEquals(700, selector.getInt("tolerance"))
        assertEquals("120s", selector.getString("interval"))
        assertEquals("15s", selector.getString("watch_interval"))
    }

    @Test
    fun defaultsKeepBlockQuicOffAndOldSelectorValues() {
        val result = XrayConfigBuilder.build(listOf(node(singA)), "https://probe", 1080, "u", "p").getOrThrow()
        val sing = JSONObject(result.singBoxJson)
        val rules = sing.getJSONObject("route").getJSONArray("rules")
        assertEquals(4, rules.length())
        assertEquals("sniff", rules.getJSONObject(0).getString("action"))
        val selector = sing.getJSONArray("outbounds").getJSONObject(0)
        assertEquals(3, selector.getInt("expected"))
        assertEquals(300, selector.getInt("tolerance"))
        assertEquals("60s", selector.getString("interval"))
    }
}
