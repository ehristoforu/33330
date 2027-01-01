package dev.framecraft.app

import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.SplitTunnel
import dev.framecraft.app.data.Server
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelConfigTest {
    @Test
    fun tgProxyAdvancedSettingsRoundTrip() {
        val cfg = AppConfig(
            settings = dev.framecraft.app.data.AppSettings(
                tgProxyTls = false,
                tgProxyPadding = false,
                tgProxyFingerprint = "firefox",
                tgProxyMediaGateway = 2,
                tgProxyBufferKb = 512,
                tgProxyPowerSave = false,
            ),
        )
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        val s = back.settings
        assertEquals(false, s.tgProxyTls)
        assertEquals(false, s.tgProxyPadding)
        assertEquals("firefox", s.tgProxyFingerprint)
        assertEquals(2, s.tgProxyMediaGateway)
        assertEquals(512, s.tgProxyBufferKb)
        assertEquals(false, s.tgProxyPowerSave)
    }

    @Test
    fun appConfigRoundTrip() {
        val cfg = AppConfig(profiles = listOf(Profile(id = "a", name = "A", authMode = "account")))
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        assertEquals(1, back.profiles.size)
        assertEquals("account", back.profiles[0].authMode)
        assertTrue(back.profiles[0].dns.isNotEmpty())
    }

    @Test
    fun profileProtocolMethodRoundTrip() {
        val p = Profile(
            id = "p1",
            name = "Universal",
            server = Server("srv.example", 56000, 56003, "pw"),
            protocol = "olcrtc",
            method = "turn",
        )
        val restored = Profile.fromJson(p.toJson())
        assertEquals("olcrtc", restored.protocol)
        assertEquals("turn", restored.method)
        val legacy = Profile.fromJson(JSONObject().put("name", "old"))
        assertEquals("turn", legacy.protocol)
        assertEquals("raw", legacy.method)
    }

    @Test
    fun preferTeamsRoundTripAndDefault() {
        val p = Profile(id = "p1", name = "Teams", protocol = "qwdtt", preferTeams = true)
        val back = Profile.fromJson(JSONObject(p.toJson().toString()))
        assertTrue(back.preferTeams)
        val legacy = Profile.fromJson(JSONObject().put("id", "p2").put("protocol", "qwdtt"))
        assertTrue(!legacy.preferTeams)
    }

    @Test
    fun dnsAutoCacheAndSettingRoundTrip() {
        val cfg = AppConfig(
            settings = dev.framecraft.app.data.AppSettings(dnsAuto = false),
            autoDns = dev.framecraft.app.data.DnsAutoCache(
                keys = listOf("cottendns://abc", "slipnet://def"),
                fetchedAtMs = 456L,
                source = "CottenDNS+SlipNet",
                lastTestedAtMs = 789L,
                lastAliveCount = 2,
                skippedLocked = 3,
            ),
        )
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        assertEquals(false, back.settings.dnsAuto)
        assertEquals(2, back.autoDns.keys.size)
        assertEquals(456L, back.autoDns.fetchedAtMs)
        assertEquals("CottenDNS+SlipNet", back.autoDns.source)
        assertEquals(3, back.autoDns.skippedLocked)
        assertFalse(AppConfig.fromJson(JSONObject().put("version", 3)).settings.dnsAuto)
    }

    @Test
    fun legacyAutoModesMigrateToManual() {
        val old = JSONObject()
            .put("version", 7)
            .put("settings", JSONObject().put("dnsAuto", true).put("tgRemoteAutoRefresh", true))
        val cfg = AppConfig.fromJson(old)
        assertFalse(cfg.settings.dnsAuto)
        assertFalse(cfg.settings.tgRemoteAutoRefresh)
        val fresh = AppConfig.fromJson(JSONObject().put("version", 8).put("settings", JSONObject().put("dnsAuto", true)))
        assertTrue(fresh.settings.dnsAuto)
    }

    @Test
    fun freshConfigUsesManualDnsAndNoTgAutoRefresh() {
        val cfg = AppConfig.fromJson(JSONObject())
        assertFalse(cfg.settings.dnsAuto)
        assertEquals("balanced", cfg.settings.dnsSpeedMode)
        assertFalse(cfg.settings.tgRemoteAutoRefresh)
        assertEquals("", cfg.settings.tgRemoteExtraSources)
        assertEquals(10, cfg.version)
    }

    @Test
    fun newDnsSpeedAndTgSourcesRoundTrip() {
        val cfg = AppConfig(
            settings = dev.framecraft.app.data.AppSettings(
                dnsSpeedMode = "turbo",
                tgRemoteExtraSources = "https://raw.example/a.txt\nhttps://raw.example/b.txt",
            ),
        )
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        assertEquals("turbo", back.settings.dnsSpeedMode)
        assertEquals(cfg.settings.tgRemoteExtraSources, back.settings.tgRemoteExtraSources)
        val unknown = JSONObject(cfg.toJson().toString())
        unknown.getJSONObject("settings").put("dnsSpeedMode", "warp")
        assertEquals("balanced", AppConfig.fromJson(unknown).settings.dnsSpeedMode)
    }

    @Test
    fun v5ConfigEnablesTgRemoteHideDeadByDefault() {
        val old = JSONObject()
            .put("version", 5)
            .put("settings", JSONObject().put("tgRemoteHideDead", false))
        val migrated = AppConfig.fromJson(old)
        assertEquals(10, migrated.version)
        assertTrue(migrated.settings.tgRemoteHideDead)

        val fresh = AppConfig.fromJson(JSONObject().put("version", 6).put("settings", JSONObject().put("tgRemoteHideDead", false)))
        assertEquals(false, fresh.settings.tgRemoteHideDead)
    }

    @Test
    fun subscriptionsAndHttpProxyRoundTrip() {
        val cfg = AppConfig(
            settings = dev.framecraft.app.data.AppSettings(dnsHttpProxyEnabled = true, dnsHttpProxyPort = 9999),
            subscriptions = listOf(
                dev.framecraft.app.data.DnsSubscription(
                    id = "sub-abc",
                    url = "https://example.com/sub.txt",
                    name = "Моя подписка",
                    allowHttp = false,
                    autoUpdate = true,
                    intervalHours = 24,
                    updatedAtMs = 111L,
                    uploadBytes = 10L,
                    downloadBytes = 20L,
                    totalBytes = 100L,
                    expiresAtMs = 222L,
                    profileIds = listOf("subdns-1", "subdns-2"),
                ),
            ),
        )
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        assertEquals(10, back.version)
        assertTrue(back.settings.dnsHttpProxyEnabled)
        assertEquals(9999, back.settings.dnsHttpProxyPort)
        assertEquals(1, back.subscriptions.size)
        val sub = back.subscriptions[0]
        assertEquals("sub-abc", sub.id)
        assertEquals("https://example.com/sub.txt", sub.url)
        assertEquals("Моя подписка", sub.name)
        assertEquals(24, sub.intervalHours)
        assertEquals(30L, sub.usedBytes)
        assertEquals(100L, sub.totalBytes)
        assertEquals(222L, sub.expiresAtMs)
        assertEquals(listOf("subdns-1", "subdns-2"), sub.profileIds)
    }
}
