package dev.framecraft.app

import dev.framecraft.app.carrier.NativeSchema
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.Server
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSchemaTest {
    @Test
    fun qwdttWorkersFollowTeamsAndTokenLimits() {
        val profile = Profile(
            id = "p1",
            protocol = "qwdtt",
            server = Server("srv.example", 56000, 56003, "pw"),
            workers = 27,
        )
        val teams = JSONObject().put("prefer_teams", true)
        assertEquals(listOf(9, 18, 27), NativeSchema.workerValues(profile, teams))

        val hashes = JSONObject().put("hashes", JSONArray().put("abcdefghijklmnop"))
        assertEquals((9..162 step 9).toList(), NativeSchema.workerValues(profile, hashes))

        val account = JSONObject().put("vk_access_token", "tok")
        val accountValues = NativeSchema.workerValues(profile, account)
        assertEquals(162, accountValues.last())
        assertEquals(18, accountValues.size)
    }

    @Test
    fun csqttAndWdttPlusWorkerLists() {
        val csqtt = Profile(id = "p2", protocol = "csqtt", server = Server("srv.example", 46000, 56003, "pw"))
        val csValues = NativeSchema.workerValues(csqtt, JSONObject())
        assertEquals(5, csValues.first())
        assertEquals(100, csValues.last())
        assertEquals(listOf(5, 10, 20, 30, 40), csValues.take(5))
        assertEquals(6, NativeSchema.workerIndex(csValues, 60))

        val wdtt = Profile(id = "p3", protocol = "wdttplus", server = Server("srv.example", 56000, 56003, "pw"))
        val wdValues = NativeSchema.workerValues(wdtt, JSONObject().put("max_workers", 54))
        assertEquals(listOf(9, 18, 27, 36, 45, 54), wdValues)
    }

    @Test
    fun syncProfilePersistsAuthAndConfig() {
        val base = Profile(
            id = "p4",
            protocol = "qwdtt",
            server = Server("srv.example", 56000, 56003, "pw"),
            invite = "https://vk.com/call/join/abcdefghijklmnop",
            workers = 9,
        )
        val cfg = NativeSchema.initialConfig(base)
        cfg.put("prefer_teams", true)
        cfg.put("workers", 27)
        val updated = NativeSchema.syncProfile(base, cfg, "New name", 1340)
        assertEquals("New name", updated.name)
        assertEquals(1340, updated.mtu)
        assertTrue(updated.preferTeams)
        assertEquals("vk-teams", updated.provider)
        assertEquals("guest", updated.authMode)
        assertEquals(27, updated.workers)
        val saved = JSONObject(updated.carrierConfig)
        assertEquals("qwdtt", saved.getString("type"))
        assertTrue(saved.getBoolean("prefer_teams"))
        assertEquals(27, saved.getInt("workers"))
    }

    @Test
    fun openFluxEditRebuildsTransportsAndKeepsUnknownFields() {
        val oldCfg = JSONObject()
            .put("type", "openflux")
            .put("negotiate", true)
            .put("secret", "0123456789abcdef")
            .put("transports", JSONArray().put(JSONObject().put("type", "yandex").put("url", "https://docs.example/a").put("cookie", "keep")))
        val base = Profile(
            id = "p5",
            protocol = "openflux",
            carrierConfig = oldCfg.toString(),
        )
        val cfg = NativeSchema.initialConfig(base)
        assertEquals("https://docs.example/a", cfg.optString("transport_yandex"))
        cfg.put("transport_yandex", "https://docs.example/b")
        cfg.put("transport_boards", "https://boards.example/c")
        val updated = NativeSchema.syncProfile(base, cfg, base.name, base.mtu)
        val saved = JSONObject(updated.carrierConfig)
        val transports = saved.getJSONArray("transports")
        assertEquals(2, transports.length())
        assertEquals("https://docs.example/b", transports.getJSONObject(0).getString("url"))
        assertEquals("keep", transports.getJSONObject(0).getString("cookie"))
        assertEquals("boards", transports.getJSONObject(1).getString("type"))
        assertFalse(saved.has("transport_yandex"))
        assertEquals("docs.example", updated.server.host)
    }

    @Test
    fun soarInitialConfigNormalizesSettings() {
        val raw = JSONObject()
            .put("type", "soar")
            .put("domain", "Example.COM.")
            .put("pubkey", "QsB72C+faZ+ZgmZjW3diryI2aMQ3LBgMRt6DJGmXxLQ=")
            .put("resolvers", JSONArray().put("8.8.8.8"))
            .put("soar", JSONObject().put("transport", "bad").put("dialTimeoutSeconds", 500).put("maxQName", 10))
        val profile = Profile(id = "s1", protocol = "soar", carrierConfig = raw.toString())
        val cfg = NativeSchema.initialConfig(profile)
        assertEquals("example.com", cfg.getString("domain"))
        val soar = cfg.getJSONObject("soar")
        assertEquals("auto", soar.getString("transport"))
        assertEquals(120, soar.getInt("dialTimeoutSeconds"))
        assertEquals(101, soar.getInt("maxQName"))
        assertEquals(101, soar.getInt("safeQName"))
        assertEquals("IR", soar.getString("country"))
        assertTrue(soar.getBoolean("discovery"))
        assertEquals(128, soar.getInt("maxStreams"))
    }

}
