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
    fun appConfigRoundTrip() {
        val cfg = AppConfig(profiles = listOf(Profile(id = "a", name = "A", authMode = "account")))
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        assertEquals(1, back.profiles.size)
        assertEquals("account", back.profiles[0].authMode)
        assertTrue(back.profiles[0].dns.isNotEmpty())
    }
}
