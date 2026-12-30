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

class ModelTest {
    @Test
    fun profileRoundTripKeepsAuthMode() {
        val p = Profile(
            id = "p1",
            name = "Test",
            server = Server("1.2.3.4", 56000, 56001, "secret"),
            provider = "vk",
            authMode = "hashes",
            invite = "abc",
        )
        val back = Profile.fromJson(JSONObject(p.toJson().toString()))
        assertEquals("p1", back.id)
        assertEquals("hashes", back.authMode)
        assertEquals("abc", back.invite)
        assertEquals("1.2.3.4", back.server.host)
    }

    @Test
    fun legacyProviderDefaultsToHashes() {
        val o = JSONObject()
            .put("provider", "vk-anon")
            .put("server", JSONObject().put("host", "h").put("port", 56000))
        val p = Profile.fromJson(o)
        assertEquals("hashes", p.authMode)
    }

    @Test
    fun migrationMovesProfileBridgesToSet() {
        val o = JSONObject()
            .put("version", 2)
            .put("profiles", org.json.JSONArray().put(
                JSONObject()
                    .put("id", "p1")
                    .put("name", "Bridge profile")
                    .put("torBridges", "webtunnel [2001:db8::1]:443 ABC url=https://x.example/")
                    .put("server", JSONObject().put("host", "h")),
            ))
        val cfg = AppConfig.fromJson(o)
        assertEquals(1, cfg.bridgeSets.size)
        val set = cfg.bridgeSets[0]
        assertEquals("profile", set.source)
        assertEquals(1, set.bridges.size)
        assertEquals(set.id, cfg.profiles[0].torBridgeSetId)
    }

    @Test
    fun migrationMovesLegacyBridgesToCustomSet() {
        val o = JSONObject()
            .put("version", 2)
            .put("settings", JSONObject()
                .put("torBridges", "snowflake 192.0.2.4:80 ice=stun:x:3478")
                .put("torTransport", "custom"))
        val cfg = AppConfig.fromJson(o)
        assertEquals(1, cfg.bridgeSets.size)
        val set = cfg.bridgeSets[0]
        assertEquals("legacy", set.source)
        assertEquals(set.id, cfg.settings.torCustomBridgeSetId)
        assertEquals("snowflake 192.0.2.4:80 ice=stun:x:3478", set.bridges[0])
    }

    @Test
    fun autoCacheRoundTrip() {
        val cfg = AppConfig(
            autoBridges = dev.framecraft.app.data.AutoBridgeCache(
                bridges = listOf("webtunnel [2001:db8::1]:443 ABC url=https://x/"),
                fetchedAtMs = 123L,
                source = "moat",
                lastAliveCount = 1,
            ),
        )
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        assertEquals(1, back.autoBridges.bridges.size)
        assertEquals("moat", back.autoBridges.source)
        assertEquals(123L, back.autoBridges.fetchedAtMs)
    }

    @Test
    fun v4SplitsOwnBridgeSetsIntoGroupedProfiles() {
        val o = JSONObject()
            .put("version", 3)
            .put("bridgeSets", org.json.JSONArray()
                .put(JSONObject()
                    .put("id", "s1")
                    .put("name", "Мои мосты")
                    .put("source", "manual")
                    .put("bridges", org.json.JSONArray()
                        .put("obfs4 1.2.3.4:443 FP cert=abc")
                        .put("snowflake 5.6.7.8:80 ice=stun:x:3478")))
                .put(JSONObject()
                    .put("id", "s2")
                    .put("name", "Из профиля")
                    .put("source", "profile")
                    .put("profileId", "p1")
                    .put("bridges", org.json.JSONArray().put("meek 1.1.1.1:443 url=https://x"))))
        val cfg = AppConfig.fromJson(o)
        assertEquals(10, cfg.version)
        val bridges = cfg.profiles.filter { it.carrier == "tor" }
        assertEquals(2, bridges.size)
        assertTrue(bridges.all { it.torBridgeGroup == "Мои мосты" })
        assertEquals("obfs4 1.2.3.4:443 FP cert=abc", bridges[0].torBridges)
        assertEquals("custom", bridges[0].torTransport)
        assertTrue(bridges[0].name.contains("obfs4"))
        assertTrue(bridges[0].name.contains("1.2.3.4:443"))
    }

    @Test
    fun v4MigrationIsIdempotentAndSkipsProfileSets() {
        val sets = org.json.JSONArray().put(
            JSONObject()
                .put("id", "s1")
                .put("name", "Мои мосты")
                .put("source", "imported")
                .put("bridges", org.json.JSONArray().put("obfs4 1.2.3.4:443 cert=x")),
        )
        val first = AppConfig.fromJson(JSONObject().put("version", 3).put("bridgeSets", sets))
        assertEquals(1, first.profiles.size)
        val second = AppConfig.fromJson(JSONObject(first.toJson().toString()))
        assertEquals(1, second.profiles.size)
        assertEquals("Мои мосты", second.profiles[0].torBridgeGroup)
    }

    @Test
    fun bridgeGroupRoundTrip() {
        val p = Profile(name = "g · obfs4 · 1.2.3.4:443", carrier = "tor", torBridges = "obfs4 1.2.3.4:443", torBridgeGroup = "g")
        val back = Profile.fromJson(JSONObject(p.toJson().toString()))
        assertEquals("g", back.torBridgeGroup)
        assertEquals("obfs4 1.2.3.4:443", back.torBridges)
    }

    @Test
    fun lifecycleSettingsDefaultOn() {
        val cfg = AppConfig.fromJson(JSONObject().put("version", 3))
        assertTrue(cfg.settings.keepConnected)
        assertTrue(cfg.settings.wakeLockEnabled)
        assertTrue(cfg.settings.autoProbeAfterConnect)
        assertEquals(60, cfg.settings.reconnectMaxBackoffSeconds)
    }

    @Test
    fun globalRoutingRoundTrip() {
        val routing = SplitTunnel(
            mode = "exclude",
            packages = listOf("ru.sberbankmobile"),
            cidrs = listOf("5.8.0.0/16"),
            domains = listOf(".ru"),
        )
        val cfg = AppConfig(settings = dev.framecraft.app.data.AppSettings(routing = routing))
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        assertEquals(routing, back.settings.routing)
    }

    @Test
    fun legacyProfileSplitMigratesToGlobalRouting() {
        val profile = Profile(id = "p1", name = "P")
        val cfg = AppConfig(
            activeId = "p1",
            profiles = listOf(profile.copy(split = SplitTunnel("exclude", listOf("a.b"), listOf("10.0.0.0/8"), emptyList()))),
        )
        val o = JSONObject(cfg.toJson().toString())
        o.getJSONObject("settings").remove("routing")
        val back = AppConfig.fromJson(o)
        assertEquals("exclude", back.settings.routing.mode)
        assertEquals(listOf("a.b"), back.settings.routing.packages)
        assertEquals(listOf("10.0.0.0/8"), back.settings.routing.cidrs)
    }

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
