package dev.framecraft.app

import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.LanternCatalog
import dev.framecraft.app.connect.LanternSnapshot
import dev.framecraft.app.connect.LanternTunRequest
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanternTest {
    @Test
    fun catalogNormalizesPoolDnsAndLocale() {
        assertEquals(BaseModeCatalog.LANTERN, BaseModeCatalog.normalize("radiance"))
        assertEquals("Lantern", BaseModeCatalog.label("lantern_vpn"))
        assertEquals(LanternCatalog.POOL_GLOBAL, LanternCatalog.normalizePool(" IR "))
        assertEquals(LanternCatalog.POOL_GLOBAL, LanternCatalog.normalizePool("other"))
        assertEquals(LanternCatalog.DNS_RUSSIA, LanternCatalog.normalizeDnsRegion("unknown"))
        assertEquals(LanternCatalog.DNS_RUSSIA, LanternCatalog.normalizeDnsRegion("iran"))
        assertEquals("global", LanternCatalog.normalizePoolTag("iran"))
        assertEquals("global", LanternCatalog.normalizePoolTag("global"))
        assertEquals("ru-RU", LanternCatalog.localeFor("russia", "", "en-US", "US", "UTC"))
        assertEquals("en-US", LanternCatalog.localeFor("international", "", "ru-RU", "RU", "Europe/Moscow"))
        assertEquals("ru-RU", LanternCatalog.localeFor("iran", "", "en-US", "US", "UTC"))
        assertEquals("de-DE", LanternCatalog.localeFor("custom", "de-DE", "en-US", "US", "UTC"))
        assertEquals("ru-RU", LanternCatalog.localeFor("custom", "bad value", "en-US", "US", "UTC"))
        assertEquals("fa-IR", LanternCatalog.localeFor("auto", "", "en-US", "IR", "UTC"))
        assertEquals("fa-IR", LanternCatalog.localeFor("auto", "", "en-US", "US", "Asia/Tehran"))
        assertEquals("ru-RU", LanternCatalog.localeFor("auto", "", "en-US", "RU", "UTC"))
        assertEquals("en-US", LanternCatalog.localeFor("auto", "", "en-US", "US", "UTC"))
    }

    @Test
    fun snapshotParsesServersAndSortsByPing() {
        val json = JSONObject(
            """
            {
              "status": "connected",
              "auto": false,
              "selected": "s-c",
              "current": "s-a",
              "servers": [
                {"tag": "s-b", "type": "lantern", "city": "Paris", "country": "France", "country_code": "fr", "ping_ms": 80, "probed": true},
                {"tag": "s-a", "type": "lantern", "city": "Berlin", "country": "Germany", "country_code": "DE", "ping_ms": 30, "probed": true},
                {"tag": "s-c", "type": "lantern", "city": "Warsaw", "country": "Poland", "country_code": "PL"},
                {"tag": "", "type": "lantern"}
              ]
            }
            """.trimIndent(),
        )
        val snapshot = LanternSnapshot.fromJson(json)
        assertEquals("connected", snapshot.status)
        assertFalse(snapshot.auto)
        assertEquals("s-c", snapshot.selected)
        assertEquals("s-a", snapshot.current)
        assertEquals(listOf("DE", "FR", "PL"), snapshot.countries())
        assertEquals(listOf("s-a", "s-b", "s-c"), snapshot.serversFor("").map { it.tag })
        assertEquals(listOf("s-a"), snapshot.serversFor("de").map { it.tag })
        val first = snapshot.serversFor("").first()
        assertEquals(30L, first.pingMs)
        assertTrue(first.probed)
        val label = LanternCatalog.serverLabel(snapshot.serversFor("FR").single())
        assertTrue(label.contains("80 мс"))
    }

    @Test
    fun snapshotHandlesEmptyAndBrokenPayload() {
        val empty = LanternSnapshot.fromJson(JSONObject().put("servers", "bad"))
        assertTrue(empty.servers.isEmpty())
        assertTrue(empty.auto)
        assertTrue(empty.countries().isEmpty())
    }

    @Test
    fun tunRequestParsesEngineOptions() {
        val request = LanternTunRequest.parse(
            """{"mtu":1400,"auto_route":true,"inet4_address":["172.19.0.1/30"],"inet6_address":["fdfe:dcba:9876::1/126"],"dns_servers":["172.19.0.2"],"routes4":["0.0.0.0/0"],"routes6":["::/0"],"excludes4":["10.0.0.0/8","bad"],"excludes6":[],"route_ranges4":[".*"],"route_ranges6":[]}""",
        )
        assertEquals(1400, request.mtu)
        assertTrue(request.autoRoute)
        assertEquals(listOf("172.19.0.1" to 30), request.inet4)
        assertEquals(listOf("fdfe:dcba:9876::1" to 126), request.inet6)
        assertEquals(listOf("172.19.0.2"), request.dnsServers)
        assertEquals(listOf("0.0.0.0" to 0), request.routes4)
        assertEquals(listOf("::" to 0), request.routes6)
        assertEquals(listOf("10.0.0.0" to 8), request.excludes4)
        assertTrue(request.routeRanges4.isEmpty())
        val defaults = LanternTunRequest.parse("{}")
        assertEquals(1500, defaults.mtu.coerceAtMost(9000))
        assertTrue(defaults.autoRoute)
        assertEquals(576, LanternTunRequest.parse("""{"mtu":10}""").mtu)
    }

    @Test
    fun configRoundTripsLanternSettings() {
        val cfg = AppConfig(
            settings = AppSettings(
                baseMode = "lantern",
                lanternPool = "iran",
                lanternDnsRegion = "custom",
                lanternLocale = "fa-IR",
                lanternServerTag = "tag-1",
                lanternViaWarp = true,
            ),
        )
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString())).settings
        assertEquals("lantern", back.baseMode)
        assertEquals(LanternCatalog.POOL_GLOBAL, back.lanternPool)
        assertEquals("custom", back.lanternDnsRegion)
        assertEquals("fa-IR", back.lanternLocale)
        assertEquals("tag-1", back.lanternServerTag)
        assertTrue(back.lanternViaWarp)
        val cleaned = AppConfig.fromJson(
            JSONObject().put(
                "settings",
                JSONObject().put("baseMode", "lantern-vpn").put("lanternPool", "IR").put("lanternDnsRegion", "bad")
                    .put("lanternLocale", "!!!"),
            ),
        ).settings
        assertEquals("lantern", cleaned.baseMode)
        assertEquals(LanternCatalog.POOL_GLOBAL, cleaned.lanternPool)
        assertEquals("russia", cleaned.lanternDnsRegion)
        assertFalse(cleaned.lanternViaWarp)
        assertEquals("", cleaned.lanternLocale)
    }
}
