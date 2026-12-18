package dev.framecraft.app

import dev.framecraft.app.carrier.CarrierBridgeCredentials
import dev.framecraft.app.carrier.CarrierKind
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.carrier.TotsRunner
import dev.framecraft.app.data.LinkParser
import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TotsJoreyTest {
    private fun totsConfig(): JSONObject = JSONObject()
        .put("version", 1)
        .put("peer", "203.0.113.2")
        .put("webrtc_port", 7800)
        .put("turn_port", 7801)
        .put("password", "test-password")
        .put("device_id", "00000000-0000-0000-0000-000000000001")
        .put("provider", "vk")
        .put("provider_data", JSONObject().put("vk", JSONObject().put("vk_call_links", JSONArray().put("abc"))))
        .put("mtu", 1200)

    private fun joreyConfig(): JSONObject = JSONObject()
        .put("version", 1)
        .put("wss", "203.0.113.5:4141")
        .put("https", "203.0.113.5:4142")
        .put("tlsName", "localhost")
        .put("seed", "luna")
        .put("caPem", "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----")
        .put("psk", "0".repeat(64))

    @Test
    fun totsConfigBuildsLaunch() {
        val wrapper = JSONObject()
            .put("type", "tots")
            .put("config", totsConfig())
            .put("workers", 4)
            .put("relay_only", true)
        val profile = Profile(
            id = "tots1",
            protocol = "tots",
            carrierConfig = wrapper.toString(),
            workers = 4,
            mtu = 1200,
        )
        val launch = TotsRunner.launchConfig(profile, File("/tmp/framecraft-tots-test"))
        assertTrue(launch.link.startsWith("tots://"))
        assertEquals(1200, launch.mtu)
        assertTrue(launch.virtualIp.matches(Regex("10\\.77\\.[0-9]{1,3}\\.[0-9]{1,3}")))
        val nIndex = launch.args.indexOf("--n")
        assertEquals("4", launch.args[nIndex + 1])
        assertTrue(launch.args.contains("--relay-only"))
        val decoded = JSONObject(String(
            java.util.Base64.getUrlDecoder().decode(launch.link.removePrefix("tots://")),
            Charsets.UTF_8,
        ))
        assertEquals("vk", decoded.getString("provider"))
        assertEquals(7800, decoded.getInt("webrtc_port"))
    }

    @Test
    fun joreyConfigBuildsLinkAndPorts() {
        val wrapper = JSONObject().put("type", "jorey").put("config", joreyConfig())
        val profile = Profile(id = "jorey1", protocol = "jorey", carrierConfig = wrapper.toString())
        assertEquals(CarrierKind.JOREY, NativeCarrierRegistry.kindForProfile(profile))
        val out = JSONObject(NativeCarrierRegistry.buildConfig(
            profile, 1080, 1081, CarrierBridgeCredentials("", ""),
        ))
        assertEquals("jorey", out.getString("type"))
        assertEquals(1080, out.getInt("socks_port"))
        assertEquals(1081, out.getInt("udp_port"))
        val link = out.getString("link")
        assertTrue(link.startsWith("jorey://"))
        val decoded = JSONObject(String(
            java.util.Base64.getUrlDecoder().decode(link.removePrefix("jorey://")),
            Charsets.UTF_8,
        ))
        assertEquals("203.0.113.5:4141", decoded.getString("wss"))
        assertEquals("luna", decoded.getString("seed"))
    }

    @Test
    fun linkParserImportsTotsAndJorey() {
        val totsLink = "tots://" + java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(totsConfig().toString().toByteArray(Charsets.UTF_8))
        val tots = LinkParser.parse(totsLink)
        assertEquals("tots", tots.protocol)
        assertEquals("203.0.113.2", tots.server.host)
        assertEquals(1, JSONObject(tots.carrierConfig).getJSONObject("config").getJSONObject("provider_data").length())

        val joreyLink = "jorey://" + java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(joreyConfig().toString().toByteArray(Charsets.UTF_8))
        val jorey = LinkParser.parse(joreyLink)
        assertEquals("jorey", jorey.protocol)
        assertEquals("203.0.113.5", jorey.server.host)
        assertFalse(jorey.carrierConfig.isBlank())
    }

    @Test
    fun schemaSyncsTotsAndJoreyFields() {
        val wrapper = JSONObject().put("type", "tots").put("config", totsConfig()).put("workers", 1)
        val profile = Profile(id = "tots2", protocol = "tots", carrierConfig = wrapper.toString(), workers = 1)
        val cfg = dev.framecraft.app.carrier.NativeSchema.initialConfig(profile)
        cfg.put("workers", 12)
        cfg.getJSONObject("config").put("provider", "jazz")
        cfg.getJSONObject("config").getJSONObject("provider_data").put("jazz", JSONObject().put("join_link", "https://example.invalid/call"))
        val updated = dev.framecraft.app.carrier.NativeSchema.syncProfile(profile, cfg, "ToTS test", 1300)
        assertEquals(12, updated.workers)
        assertEquals("jazz", updated.provider)
        val saved = JSONObject(updated.carrierConfig).getJSONObject("config")
        assertEquals(1300, saved.getInt("mtu"))
        assertEquals("jazz", saved.getString("provider"))

        val joreyWrapper = JSONObject().put("type", "jorey").put("config", joreyConfig())
        val joreyProfile = Profile(id = "jorey2", protocol = "jorey", carrierConfig = joreyWrapper.toString())
        val jcfg = dev.framecraft.app.carrier.NativeSchema.initialConfig(joreyProfile)
        jcfg.getJSONObject("config").put("seed", "other")
        val jupdated = dev.framecraft.app.carrier.NativeSchema.syncProfile(joreyProfile, jcfg, "Jorey test", joreyProfile.mtu)
        assertEquals("other", JSONObject(jupdated.carrierConfig).getJSONObject("config").getString("seed"))
        assertEquals("203.0.113.5", jupdated.server.host)
    }
}
