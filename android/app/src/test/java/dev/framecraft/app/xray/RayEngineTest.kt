package dev.framecraft.app.xray

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RayEngineTest {
    private fun singNode(config: String): XrayNode = XrayNode(
        source = "test",
        group = XrayCatalog.GROUP_CUSTOM,
        fingerprint = XrayCache.fingerprint(XrayCatalog.ENGINE_SINGBOX, config),
        protocol = "vless",
        engine = XrayCatalog.ENGINE_SINGBOX,
        configJson = config,
    )

    private val singCdnConfig = """{"type":"vless","server":"104.21.70.21","server_port":443,"uuid":"11111111-1111-1111-1111-111111111111","transport":{"type":"ws","path":"/ws","headers":{"Host":"cdn.example.com"}},"tls":{"enabled":true,"server_name":"cdn.example.com"}}"""

    private val xrayCdnConfig = """{"protocol":"vless","settings":{"vnext":[{"address":"104.21.70.21","port":443,"users":[{"id":"11111111-1111-1111-1111-111111111111","encryption":"none"}]}]},"streamSettings":{"network":"ws","security":"tls","wsSettings":{"path":"/ws","host":"cdn.example.com"},"tlsSettings":{"serverName":"cdn.example.com"}}}"""

    @Test
    fun cloudflareRangesDetectEdgeAddresses() {
        assertTrue(RayCdn.isCloudflareIpv4("104.21.70.21"))
        assertTrue(RayCdn.isCloudflareIpv4("188.114.97.6"))
        assertTrue(RayCdn.isCloudflareIpv4("172.67.1.1"))
        assertFalse(RayCdn.isCloudflareIpv4("8.8.8.8"))
        assertFalse(RayCdn.isCloudflareIpv4("not-an-ip"))
        assertNull(RayCdn.cidrToRange("104.21.0.0/33"))
        assertNotNull(RayCdn.cidrToRange("104.16.0.0/13"))
    }

    @Test
    fun expandClonesSingBoxNodesAcrossEdges() {
        val node = singNode(singCdnConfig)
        val expanded = RayCdn.expand(listOf(node), edges = listOf("104.21.70.21", "104.21.33.59", "8.8.8.8"))
        assertEquals(2, expanded.size)
        assertEquals("104.21.70.21", expanded[0].configJson.let { JSONObject(it).getString("server") })
        assertEquals("104.21.33.59", expanded[1].configJson.let { JSONObject(it).getString("server") })
        assertEquals("cdn.example.com", expanded[1].configJson.let { JSONObject(it).getJSONObject("transport").getJSONObject("headers").getString("Host") })
        assertEquals(node.fingerprint, expanded[1].originFingerprint)
    }

    @Test
    fun expandClonesXrayNodesAcrossEdges() {
        val config = xrayCdnConfig
        val node = XrayNode(
            source = "test",
            group = XrayCatalog.GROUP_CUSTOM,
            fingerprint = XrayCache.fingerprint(XrayCatalog.ENGINE_XRAY, config),
            protocol = "vless",
            engine = XrayCatalog.ENGINE_XRAY,
            configJson = config,
        )
        val expanded = RayCdn.expand(listOf(node), edges = listOf("104.21.33.59"))
        assertEquals(2, expanded.size)
        val clone = JSONObject(expanded[1].configJson)
        assertEquals("104.21.33.59", clone.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0).getString("address"))
        assertEquals("cdn.example.com", clone.getJSONObject("streamSettings").getJSONObject("wsSettings").getString("host"))
    }

    @Test
    fun engineConverterRoundTripsTrojanAndReality() {
        val sing = JSONObject("""{"type":"trojan","server":"tr.example.com","server_port":443,"password":"pw","transport":{"type":"ws","path":"/t","headers":{"Host":"cdn.example.com"}},"tls":{"enabled":true,"server_name":"tr.example.com"}}""")
        val xray = RayEngineConverter.toXray(sing)
        assertNotNull(xray)
        assertEquals("trojan", xray!!.getString("protocol"))
        assertEquals("ws", xray.getJSONObject("streamSettings").getString("network"))
        assertEquals("tr.example.com", xray.getJSONObject("streamSettings").getJSONObject("tlsSettings").getString("serverName"))
        val back = RayEngineConverter.toSingBox(xray)
        assertNotNull(back)
        assertEquals("trojan", back!!.getString("type"))
        assertEquals("cdn.example.com", back.getJSONObject("transport").getJSONObject("headers").getString("Host"))

        val snake = XrayNode(
            source = "t",
            group = XrayCatalog.GROUP_CUSTOM,
            fingerprint = "fp",
            protocol = "trojan",
            engine = XrayCatalog.ENGINE_SINGBOX,
            configJson = sing.toString(),
        )
        val converted = RayEngineConverter.convert(snake, XrayCatalog.ENGINE_XRAY)
        assertNotNull(converted)
        assertEquals(XrayCatalog.ENGINE_XRAY, converted!!.engine)
        assertTrue(converted.fingerprint != snake.fingerprint)
        assertEquals(snake, RayEngineConverter.convert(snake, RayConfig.ENGINE_AUTO))
    }

    @Test
    fun engineConverterRejectsUnsupportedTransports() {
        val xhttp = JSONObject(xrayCdnConfig).put("streamSettings", JSONObject(xrayCdnConfig).getJSONObject("streamSettings").put("network", "xhttp"))
        assertNull(RayEngineConverter.toSingBox(xhttp))
        val quic = JSONObject("""{"type":"vless","server":"a.example.com","server_port":443,"uuid":"11111111-1111-1111-1111-111111111111","transport":{"type":"quic"}}""")
        assertNull(RayEngineConverter.toXray(quic))
    }

    @Test
    fun pingUsesInjectedConnectorAndReportsFailures() {
        val good = singNode(singCdnConfig)
        val bad = singNode("""{"type":"trojan","server":"down.example.com","server_port":443,"password":"pw"}""")
        val single = RayPing.ping(good) { host, port, _ -> if (host == "104.21.70.21" && port == 443) 42 else null }
        assertEquals(42, single.latencyMs)
        assertEquals("", single.error)
        val failed = RayPing.ping(bad) { _, _, _ -> null }
        assertNull(failed.latencyMs)
        assertTrue(failed.error.isNotBlank())
        val results = RayPing.pingAll(listOf(good, bad), timeoutMs = 500) { host, _, _ -> if (host.startsWith("104.")) 17 else null }
        assertEquals(listOf(17, null), results.map { it.latencyMs })
        assertEquals("104.21.70.21:443", RayPing.nodeName(good))
        assertEquals("down.example.com" to 443, RayPing.endpoint(bad))
    }
}
