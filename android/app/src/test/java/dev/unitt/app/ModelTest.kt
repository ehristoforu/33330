package dev.unitt.app

import dev.unitt.app.data.AppConfig
import dev.unitt.app.data.Profile
import dev.unitt.app.data.Server
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
            autoBridges = dev.unitt.app.data.AutoBridgeCache(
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
    fun appConfigRoundTrip() {
        val cfg = AppConfig(profiles = listOf(Profile(id = "a", name = "A", authMode = "account")))
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        assertEquals(1, back.profiles.size)
        assertEquals("account", back.profiles[0].authMode)
        assertTrue(back.profiles[0].dns.isNotEmpty())
    }
}
