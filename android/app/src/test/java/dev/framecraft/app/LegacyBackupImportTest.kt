package dev.framecraft.app

import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.LegacyBackupImport
import dev.framecraft.app.data.SettingsBackup
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyBackupImportTest {
    private fun velaBackup(): String = JSONObject()
        .put("app", "velamirel")
        .put("schemaVersion", 2)
        .put("settings", JSONObject()
            .put("lanProxyEnabled", true)
            .put("tgHttp80Enabled", false)
            .put("tgCfEnabled", false)
            .put("tgCfDomain", "edge.example.dev")
            .put("tgPoolSize", 9)
            .put("tgBufferKb", 512)
            .put("tgTlsSplit", true)
            .put("tgVerbose", true)
            .put("tgAutostart", true)
            .put("tgAutostop", true)
            .put("tgSyncWithVpn", true)
            .put("dohEnabled", true)
            .put("dnsProvider", "adguard")
            .put("warpEndpointPreset", "anycast-2")
            .put("warpAwgJunkPreset", "strong")
            .put("warpAwgI1Preset", "compact")
            .put("warpDnsPreset", "quad9")
            .put("masqueTransport", "http2")
            .put("excludedPackages", JSONArray().put("com.example.bank").put("bad"))
            .put("customBypassDomains", JSONArray().put("*.Example.COM")),
        ).toString()

    @Test
    fun detectsAndMapsVelaBackup() {
        val root = JSONObject(velaBackup())
        assertEquals("velamirel", LegacyBackupImport.detect(root))
        val result = LegacyBackupImport.apply(AppSettings(), root)
        val s = result.settings
        assertTrue(s.tgProxyLan)
        assertEquals(false, s.tgProxyHttp80)
        assertEquals(false, s.tgProxyCf)
        assertEquals("edge.example.dev", s.tgProxyCfDomain)
        assertEquals(9, s.tgProxyPoolSize)
        assertEquals(512, s.tgProxyBufferKb)
        assertTrue(s.tgProxySplit)
        assertTrue(s.tgProxyVerbose)
        assertTrue(s.tgProxyAutoStart)
        assertTrue(s.tgProxyAutoStop)
        assertTrue(s.tgProxySyncVpn)
        assertEquals("adguard", s.tgProxyDohMode)
        assertEquals("anycast-2", s.warpEndpointPreset)
        assertEquals("strong", s.awgJunkPreset)
        assertEquals("compact", s.awgI1Preset)
        assertEquals("quad9", s.warpDnsPreset)
        assertEquals("http2", s.masqueTransport)
        assertEquals("exclude", s.routing.mode)
        assertEquals(listOf("com.example.bank"), s.routing.packages)
        assertEquals(listOf("example.com"), s.routing.domains)
        assertTrue(result.imported > 0)
    }

    @Test
    fun settingsBackupImportsLegacyWithoutTouchingProfiles() {
        val current = AppConfig(settings = AppSettings(theme = "dark"))
        val (merged, summary) = SettingsBackup.import(current, velaBackup()).getOrThrow()
        assertEquals("velamirel", summary.source)
        assertEquals("dark", merged.settings.theme)
        assertEquals(9, merged.settings.tgProxyPoolSize)
        assertEquals(current.profiles.size, merged.profiles.size)
    }

    @Test
    fun detectsLegacyByeByeDpiStyleKeys() {
        val root = JSONObject().put("settings", JSONObject()
            .put("byedpi_cmd_args", "-d 1")
            .put("tg_ws_disable_secure", true)
            .put("tg_ws_pool_size", 6)
            .put("warp_manual_endpoint", "engage.cloudflareclient.com:2408"))
        assertEquals("velamirel_legacy", LegacyBackupImport.detect(root))
        val s = LegacyBackupImport.apply(AppSettings(), root).settings
        assertEquals(true, s.tgProxyHttp80)
        assertEquals(6, s.tgProxyPoolSize)
        assertEquals("custom", s.warpEndpointPreset)
        assertEquals("engage.cloudflareclient.com:2408", s.customWarpEndpoint)
        assertNull(LegacyBackupImport.detect(JSONObject().put("format", "framecraft_backup")))
    }
}
