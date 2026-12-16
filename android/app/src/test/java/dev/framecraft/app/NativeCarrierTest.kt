package dev.framecraft.app

import dev.framecraft.app.carrier.CarrierBridgeCredentials
import dev.framecraft.app.carrier.CarrierKind
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.carrier.SocksProbe
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.Server
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeCarrierTest {
    private val creds = CarrierBridgeCredentials("user", "pass")

    @Test
    fun registryMapsProtocols() {
        assertEquals(CarrierKind.OPENFLUX, NativeCarrierRegistry.kindFor("openflux"))
        assertEquals(CarrierKind.MRTT, NativeCarrierRegistry.kindFor("MRTT"))
        assertEquals(CarrierKind.CSQTT, NativeCarrierRegistry.kindFor("csqtt"))
        assertEquals(CarrierKind.OLCRTC, NativeCarrierRegistry.kindFor("olcrtc"))
        assertNotNull(NativeCarrierRegistry.kindFor("fctt", "socks"))
        assertNull(NativeCarrierRegistry.kindFor("unknown"))
        assertTrue(NativeCarrierRegistry.isNativeProtocol("openflux"))
        assertFalse(NativeCarrierRegistry.isNativeProtocol("fctt"))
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
        val res = runCatching {
            dev.framecraft.app.carrier.CarrierProcess.start(
                java.io.File("/nonexistent"),
                CarrierKind.OPENFLUX,
                "x".repeat(70_000),
                java.io.File("/tmp/framecraft-carrier-test"),
            )
        }
        assertTrue(res.isFailure)
    }

    @Test
    fun buildsOpenFluxConfig() {
        val cfg = JSONObject().put("secret", "0123456789abcdef").put("negotiate", true)
            .put("transports", org.json.JSONArray().put(JSONObject().put("type", "direct").put("dial", "1.2.3.4:56003")))
        val p = Profile(id = "p1", protocol = "openflux", carrierConfig = cfg.toString())
        val out = JSONObject(NativeCarrierRegistry.buildConfig(p, 1080, 1081, creds))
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
        val q = JSONObject(NativeCarrierRegistry.buildConfig(base, 1080, 1081, creds))
        assertEquals("qwdtt", q.getString("type"))
        assertEquals("srv.example:56003", q.getString("peer"))
        assertEquals(1, q.getJSONArray("hashes").length())

        val cs = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(protocol = "csqtt", vkAccessToken = "tok"), 1080, 1081, creds))
        assertEquals("csqtt", cs.getString("type"))
        assertEquals("auto_js", cs.getString("hash_source"))
        assertEquals("csqtt", cs.getString("backend"))

        val mr = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(protocol = "mrtt"), 1080, 1081, creds))
        assertEquals("mrtt", mr.getString("type"))
        assertEquals("srv.example:56000", mr.getString("peer"))
    }
}
