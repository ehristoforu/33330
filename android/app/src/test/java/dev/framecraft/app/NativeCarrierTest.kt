package dev.framecraft.app

import dev.framecraft.app.carrier.CarrierBridgeCredentials
import dev.framecraft.app.carrier.CarrierKind
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.carrier.SocksProbe
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.Server
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeCarrierTest {
    @Test
    fun registryMapsProtocols() {
        assertEquals(CarrierKind.OPENFLUX, NativeCarrierRegistry.kindFor("openflux"))
        assertEquals(CarrierKind.MRTT, NativeCarrierRegistry.kindFor("MRTT"))
        assertEquals(CarrierKind.CSQTT, NativeCarrierRegistry.kindFor("csqtt"))
        assertEquals(CarrierKind.OLCRTC, NativeCarrierRegistry.kindFor("olcrtc"))
        assertNotNull(NativeCarrierRegistry.kindFor("qwdtt", "raw"))
        assertNull(NativeCarrierRegistry.kindFor("unknown"))
        assertTrue(NativeCarrierRegistry.isNativeProtocol("openflux"))
        assertFalse(NativeCarrierRegistry.isNativeProtocol("turn"))
        assertEquals(CarrierKind.DNSTT, NativeCarrierRegistry.kindFor("dnstt"))
        assertEquals(CarrierKind.STORMNDS, NativeCarrierRegistry.kindFor("stormdns"))
        assertEquals(CarrierKind.COTTENDNS, NativeCarrierRegistry.kindFor("cottendns"))
        assertEquals(CarrierKind.MASTERDNS, NativeCarrierRegistry.kindFor("masterdns"))
        assertEquals(CarrierKind.SOAR, NativeCarrierRegistry.kindFor("soar"))
        assertEquals(CarrierKind.AIVPN, NativeCarrierRegistry.kindFor("aivpn"))
        assertEquals(CarrierKind.SSTP, NativeCarrierRegistry.kindFor("sstp"))
    }

    @Test
    fun redactsSecrets() {
        val out = NativeCarrierRegistry.redact("GET ?access_token=abc123&password=secret Bearer xyz.123")
        assertFalse(out.contains("abc123"))
        assertFalse(out.contains("secret"))
        assertFalse(out.contains("xyz.123"))
    }

    @Test
    fun probeFailsWhenProcessDead() {
        assertFalse(SocksProbe.waitReady(1, "u", "p", 500) { false })
    }

    @Test
    fun processConfigSizeLimit() {
        val res = dev.framecraft.app.carrier.CarrierProcess.start(
            java.io.File("/nonexistent"),
            CarrierKind.OPENFLUX,
            "x".repeat(70_000),
            java.io.File("/tmp/framecraft-carrier-test"),
        )
        assertTrue(res.isFailure)
    }

    @Test
    fun buildsOpenFluxConfig() {
        val cfg = JSONObject().put("secret", "0123456789abcdef").put("negotiate", true)
            .put("transports", org.json.JSONArray().put(JSONObject().put("type", "direct").put("dial", "1.2.3.4:56003")))
        val p = Profile(id = "p1", protocol = "openflux", carrierConfig = cfg.toString())
        val out = JSONObject(NativeCarrierRegistry.buildConfig(p, 1080, 1081, nativeCarrierTestCreds))
        assertEquals("127.0.0.1:1080", out.getString("socks"))
        assertEquals("user", out.getString("socks_user"))
        assertFalse(out.has("type"))
    }

    @Test
    fun buildsQwdttAndCsqttAndMrtt() {
        val base = Profile(
            id = "dev1",
            protocol = "qwdtt",
            server = Server("srv.example", 56000, 56003, "pw"),
            invite = "https://vk.com/call/join/abcdefghijklmnop",
            workers = 9,
        )
        val q = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(vkAccessToken = "tok-account"), 1080, 1081, nativeCarrierTestCreds))
        assertEquals("qwdtt", q.getString("type"))
        assertEquals("wg", q.getString("mode"))
        assertEquals("srv.example:56000", q.getString("peer"))
        assertEquals(0, q.getJSONArray("hashes").length())
        assertEquals("manual", q.getString("hash_source"))
        assertEquals("tok-account", q.getJSONObject("turn_account").getString("token"))
        assertFalse(q.has("vk_auth"))

        val cs = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(protocol = "csqtt", vkAccessToken = "tok"), 1080, 1081, nativeCarrierTestCreds))
        assertEquals("csqtt", cs.getString("type"))
        assertEquals("auto_js", cs.getString("hash_source"))
        assertEquals("csqtt", cs.getString("backend"))

        val mr = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(protocol = "mrtt"), 1080, 1081, nativeCarrierTestCreds))
        assertEquals("mrtt", mr.getString("type"))
        assertEquals("srv.example:56000", mr.getString("peer"))
    }

    @Test
    fun qwdttDefaultModeIsWgAndNoiseFiltered() {
        val base = Profile(
            id = "dev-wg",
            protocol = "qwdtt",
            server = Server("srv.example", 56000, 56003, "pw"),
            invite = "https://vk.com/call/join/abcdefghijklmnop",
            vkAccessToken = "tok-wg",
        )
        val wg = JSONObject(NativeCarrierRegistry.buildConfig(base, 1080, 1081, nativeCarrierTestCreds))
        assertEquals("wg", wg.getString("mode"))
        assertEquals("srv.example:56000", wg.getString("peer"))
        assertTrue(NativeCarrierRegistry.isNoisyLog("[DEBUG] worker tick"))
        assertTrue(NativeCarrierRegistry.isNoisyLog("[RAW-DIAG] stats"))
        assertTrue(NativeCarrierRegistry.isNoisyLog("[ДЕБАГ] ping"))
        assertFalse(NativeCarrierRegistry.isNoisyLog("ERROR: connection failed"))
        assertFalse(NativeCarrierRegistry.isNoisyLog("Воркер #3: Сервер не отвечает 15 с"))
    }

    @Test
    fun buildsDnsAndSstpConfigs() {
        val cfg = JSONObject().put("type", "dnstt").put("domain", "t.example.com")
            .put("pubkey", "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
            .put("backend", JSONObject().put("type", "socks"))
        val dns = Profile(id = "d1", protocol = "dnstt", carrierConfig = cfg.toString(), dns = listOf("77.88.8.8", "1.1.1.1"))
        val out = JSONObject(NativeCarrierRegistry.buildConfig(dns, 1080, 1081, nativeCarrierTestCreds))
        assertEquals("dnstt", out.getString("type"))
        assertEquals("127.0.0.1:1080", out.getString("socks"))
        assertEquals(4, out.getJSONArray("system_resolvers").length())
        assertEquals("txt", out.getString("record_type"))
        assertEquals(2, out.getInt("clientid_size"))

        val sstpCfg = JSONObject().put("type", "sstp").put("server", "vpn.example.com")
            .put("server_port", 443).put("username", "u").put("password", "p")
        val sstp = Profile(id = "s1", protocol = "sstp", carrierConfig = sstpCfg.toString())
        val sout = JSONObject(NativeCarrierRegistry.buildConfig(sstp, 1080, 1081, nativeCarrierTestCreds))
        assertEquals("sstp", sout.getString("type"))
        assertEquals("vpn.example.com", sout.getString("server"))
        assertEquals("u", sout.getString("username"))
    }
}
