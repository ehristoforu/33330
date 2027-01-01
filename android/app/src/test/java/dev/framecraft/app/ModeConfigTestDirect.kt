package dev.framecraft.app

import dev.framecraft.app.connect.AwgJunk
import dev.framecraft.app.connect.AwgParams
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.DirectModeConfigBuilder
import dev.framecraft.app.connect.DnsCatalog
import dev.framecraft.app.connect.MasqueSmartDns
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.connect.VpnConfigParser
import dev.framecraft.app.connect.WarpEndpoints
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.connect.WarpIdentity
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ModeDirectBuilderTest {
    @Test
    fun directBuilderCoversWarpAwgAndCustom() {
        val identity = WarpIdentity(
            privateKey = modeConfigTestKey,
            publicKey = modeConfigTestPeer,
            peerPublicKey = modeConfigTestPeer,
            reserved = listOf(1, 2, 3),
            addressV4 = "172.16.0.2",
            addressV6 = "2606:4700::2",
        )
        val warp = DirectModeConfigBuilder.build(identity, null, AppSettings(), BaseModeCatalog.AUTOWARP)
        assertTrue(BaseModeCatalog.verifiedEndpoints.contains(warp.getString("endpoint")))
        assertEquals(modeConfigTestKey, warp.getString("privateKey"))
        assertEquals("172.16.0.2", warp.getString("addressV4"))
        assertEquals("2606:4700::2", warp.getString("addressV6"))
        assertEquals(3, warp.getJSONArray("reserved").length())
        val warpAwg = warp.getJSONObject("awg")
        assertEquals(3, warpAwg.getInt("jc"))
        assertEquals(0, warpAwg.getInt("s1"))
        assertEquals("", warpAwg.getString("i1"))
        assertTrue(warp.getBoolean("awgStealth"))
        assertEquals("compact", warp.getString("i1Preset"))
        assertTrue(warp.getJSONArray("endpoints").length() > 1)

        val v4Only = DirectModeConfigBuilder.build(identity, null, AppSettings(warpIpv4Only = true), BaseModeCatalog.AUTOWARP)
        assertEquals("", v4Only.getString("addressV6"))

        val awgSettings = AppSettings(awgJunkPreset = "aggressive", awgI1Preset = "compact")
        val awg = DirectModeConfigBuilder.build(identity, null, awgSettings, BaseModeCatalog.AUTOWARP)
        val awgJson = awg.getJSONObject("awg")
        assertEquals(8, awgJson.getInt("jc"))
        assertEquals(24, awgJson.getInt("jmin"))
        assertEquals(88, awgJson.getInt("jmax"))
        assertEquals(0, awgJson.getInt("s1"))
        assertEquals(0, awgJson.getInt("s2"))
        assertEquals("", awgJson.getString("i1"))
        assertEquals("", awgJson.getString("i2"))
        assertTrue(awg.getBoolean("awgStealth"))
        assertEquals("compact", awg.getString("i1Preset"))

        val offCfg = DirectModeConfigBuilder.build(identity, null, AppSettings(awgI1Preset = "off", awgJunkPreset = "off"), BaseModeCatalog.AUTOWARP)
        val off = offCfg.getJSONObject("awg")
        assertEquals(0, off.getInt("jc"))
        assertEquals("", off.getString("i1"))
        assertEquals("off", offCfg.getString("i1Preset"))

        val dualCfg = DirectModeConfigBuilder.build(identity, null, AppSettings(awgI1Preset = "dual-dns"), BaseModeCatalog.AUTOWARP)
        assertEquals("dual-dns", dualCfg.getString("i1Preset"))
        val dualQuicCfg = DirectModeConfigBuilder.build(identity, null, AppSettings(awgI1Preset = "dual-quic"), BaseModeCatalog.AUTOWARP)
        assertEquals("dual-quic", dualQuicCfg.getString("i1Preset"))

        val custom = ParsedVpnConfig(
            label = "custom",
            privateKey = modeConfigTestKey,
            peerPublicKey = modeConfigTestPeer,
            endpoint = "198.51.100.10:51820",
            addressV4 = "10.0.0.2",
            addressV6 = "fd00::2",
            mtu = 1380,
            reserved = listOf(4, 5, 6),
            awg = AwgParams(jc = 3, jmin = 10, jmax = 20, s1 = 1, s2 = 2, s3 = 3, s4 = 4, h1 = 5, h2 = 6, h3 = 7, h4 = 8, i1 = "<r 4>"),
        )
        val customJson = DirectModeConfigBuilder.build(identity, custom, AppSettings(), BaseModeCatalog.AUTOWARP)
        assertEquals("198.51.100.10:51820", customJson.getString("endpoint"))
        assertEquals("10.0.0.2", customJson.getString("addressV4"))
        assertEquals("fd00::2", customJson.getString("addressV6"))
        assertEquals(1380, customJson.getInt("mtu"))
        assertEquals(6, customJson.getJSONArray("reserved").getInt(2))
        val customAwg = customJson.getJSONObject("awg")
        assertFalse(customJson.optBoolean("awgStealth", false))
        assertEquals(3, customAwg.getInt("s3"))
        assertEquals(4, customAwg.getInt("s4"))
        assertEquals("<r 4>", customAwg.getString("i1"))
        assertEquals(8, customAwg.getInt("h4"))
        val warpCustom = custom.copy(isWarp = true, peerPublicKey = VpnConfigParser.CLOUDFLARE_WARP_PUBKEY, endpoint = "162.159.192.1:2408")
        val warpCustomJson = DirectModeConfigBuilder.build(identity, warpCustom, AppSettings(), BaseModeCatalog.AUTOWARP)
        assertEquals("162.159.192.1:2408", warpCustomJson.getString("endpoint"))
        assertTrue(warpCustomJson.getJSONArray("endpoints").length() > 1)
    }

    @Test
    fun directBuilderPrefersScannedWarpEndpoints() {
        val identity = WarpIdentity(
            privateKey = modeConfigTestKey,
            publicKey = modeConfigTestPeer,
            peerPublicKey = modeConfigTestPeer,
            reserved = listOf(1, 2, 3),
            addressV4 = "172.16.0.2",
        )
        val scanned = listOf("188.114.96.10:2408", "162.159.192.10:500")
        val cfg = DirectModeConfigBuilder.build(identity, null, AppSettings(), BaseModeCatalog.AUTOWARP, scanned)
        assertEquals(scanned.first(), cfg.getString("endpoint"))
        val endpoints = cfg.getJSONArray("endpoints")
        val values = (0 until endpoints.length()).map { endpoints.getString(it) }
        assertTrue(values.containsAll(scanned))
        assertTrue(values.contains(BaseModeCatalog.verifiedEndpoints.first()))
        val fixed = DirectModeConfigBuilder.build(
            identity,
            null,
            AppSettings(warpEndpointPreset = "engage"),
            BaseModeCatalog.AUTOWARP,
            scanned,
        )
        assertEquals("162.159.192.1:500", fixed.getString("endpoint"))
        assertTrue(WarpEndpoints.valid("188.114.96.10:2408"))
        assertTrue(WarpEndpoints.valid("[2606:4700::1]:2408"))
        assertFalse(WarpEndpoints.valid("188.114.96.10"))
        assertFalse(WarpEndpoints.valid(":2408"))
        assertFalse(WarpEndpoints.valid("188.114.96.10:70000"))
    }

    @Test
    fun directBuilderAppliesScanProfile() {
        val identity = WarpIdentity(
            privateKey = modeConfigTestKey,
            publicKey = modeConfigTestPeer,
            peerPublicKey = modeConfigTestPeer,
            reserved = listOf(1, 2, 3),
            addressV4 = "172.16.0.2",
        )
        val profile = ModeSecrets.WarpScanProfile(
            profile = "quic",
            i1 = "<b 0x16030100ff>",
            jc = 5,
            jmin = 30,
            jmax = 90,
        )
        val cfg = DirectModeConfigBuilder.build(
            identity,
            null,
            AppSettings(awgJunkPreset = "off", awgI1Preset = "compact"),
            BaseModeCatalog.AUTOWARP,
            emptyList(),
            profile,
        )
        assertFalse(cfg.getBoolean("awgStealth"))
        assertEquals("off", cfg.getString("i1Preset"))
        val awg = cfg.getJSONObject("awg")
        assertEquals(5, awg.getInt("jc"))
        assertEquals(30, awg.getInt("jmin"))
        assertEquals(90, awg.getInt("jmax"))
        assertEquals("<b 0x16030100ff>", awg.getString("i1"))
        val invalid = profile.copy(i1 = "plain", jc = 200)
        assertFalse(invalid.isValid())
        val fallback = DirectModeConfigBuilder.build(
            identity,
            null,
            AppSettings(),
            BaseModeCatalog.AUTOWARP,
            emptyList(),
            invalid,
        )
        assertTrue(fallback.getBoolean("awgStealth"))
        assertEquals("compact", fallback.getString("i1Preset"))
        assertEquals("", fallback.getJSONObject("awg").getString("i1"))
        val custom = ParsedVpnConfig(
            label = "custom",
            privateKey = modeConfigTestKey,
            peerPublicKey = modeConfigTestPeer,
            endpoint = "198.51.100.10:51820",
            addressV4 = "10.0.0.2",
            awg = AwgParams(jc = 3, jmin = 10, jmax = 20, i1 = "<r 4>"),
        )
        val customCfg = DirectModeConfigBuilder.build(identity, custom, AppSettings(), BaseModeCatalog.AUTOWARP, emptyList(), profile)
        assertEquals("<r 4>", customCfg.getJSONObject("awg").getString("i1"))
    }
}
