package dev.framecraft.app.xray

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XrayCacheTest {
    private fun node(group: String, host: String) = XrayNode(
        source = XrayCatalog.urlsForGroup(group).first(),
        group = group,
        fingerprint = XrayCache.fingerprint(XrayCatalog.ENGINE_SINGBOX, """{"server":"$host"}"""),
        protocol = "trojan",
        engine = XrayCatalog.ENGINE_SINGBOX,
        configJson = """{"type":"trojan","server":"$host","server_port":443,"password":"pw"}""",
    )

    @Test
    fun roundTripsJsonAndFiltersByGroup() {
        val now = 1_000_000L
        val cache = XrayCache(
            sources = XrayCatalog.urlsForGroup(XrayCatalog.GROUP_WIFI).map {
                XraySourceState(url = it, group = XrayCatalog.GROUP_WIFI, lastAttemptMs = now, lastOkMs = now, nodeCount = 1)
            },
            nodes = listOf(node(XrayCatalog.GROUP_WIFI, "w.example.com"), node(XrayCatalog.GROUP_LTE, "l.example.com")),
        )
        val restored = XrayCache.fromJson(JSONObject(cache.toJson().toString()))
        assertEquals(1, restored.nodesFor(XrayCatalog.GROUP_WIFI).size)
        assertEquals(1, restored.nodesFor(XrayCatalog.GROUP_LTE).size)
        assertEquals(now, restored.lastSuccessMs(XrayCatalog.GROUP_WIFI))
        assertEquals("w.example.com", JSONObject(restored.nodesFor(XrayCatalog.GROUP_WIFI).first().configJson).getString("server"))
        assertEquals(cache.nodes.first().fingerprint, restored.nodes.first().fingerprint)
        assertTrue(XrayCache().empty())
    }

    @Test
    fun staleDetectsMissingNodesMissingSourcesAndExpiry() {
        val now = 10_000_000_000L
        assertTrue(XrayCache().stale(XrayCatalog.GROUP_WIFI, now))
        val urls = XrayCatalog.urlsForGroup(XrayCatalog.GROUP_WIFI)
        val full = XrayCache(
            sources = urls.map { XraySourceState(url = it, group = XrayCatalog.GROUP_WIFI, lastAttemptMs = now, lastOkMs = now) },
            nodes = listOf(node(XrayCatalog.GROUP_WIFI, "w.example.com")),
        )
        assertFalse(full.stale(XrayCatalog.GROUP_WIFI, now + 3_600_000L))
        assertTrue(full.stale(XrayCatalog.GROUP_WIFI, now + 7 * 3_600_000L))

        val partial = full.copy(sources = full.sources.drop(1))
        assertTrue(partial.stale(XrayCatalog.GROUP_WIFI, now))

        val failed = full.copy(
            sources = full.sources.map { it.copy(lastAttemptMs = now, lastOkMs = 0L) },
        )
        assertTrue(failed.stale(XrayCatalog.GROUP_WIFI, now + 7 * 3_600_000L))
    }

    @Test
    fun fromJsonDropsInvalidEntries() {
        val raw = JSONObject(
            """{"sources":[{"url":"https://a","group":"weird"}],"nodes":[{"source":"s","group":"wifi","protocol":"vless","engine":"bad","config":"{}"},{"source":"s","group":"wifi","protocol":"vless","engine":"xray","config":"{}"}]}""",
        )
        val cache = XrayCache.fromJson(raw)
        assertEquals(1, cache.sources.size)
        assertEquals(XrayCatalog.GROUP_LTE, cache.sources.first().group)
        assertEquals(1, cache.nodes.size)
        assertEquals(XrayCatalog.ENGINE_XRAY, cache.nodes.first().engine)
        assertEquals(XrayCache.fingerprint("xray", "{}"), cache.nodes.first().fingerprint)
    }
}
