package dev.framecraft.app.xray

import dev.framecraft.app.data.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RayLibraryTest {
    private val trojan = "trojan://secret@n.example.com:443?sni=n.example.com#NodeOne"

    private fun node(source: String, host: String, group: String = XrayCatalog.GROUP_CUSTOM, name: String = "") = XrayNode(
        source = source,
        group = group,
        fingerprint = XrayCache.fingerprint(
            XrayCatalog.ENGINE_SINGBOX,
            """{"type":"trojan","server":"$host","server_port":443,"password":"pw"}""",
        ),
        protocol = "trojan",
        engine = XrayCatalog.ENGINE_SINGBOX,
        configJson = """{"type":"trojan","server":"$host","server_port":443,"password":"pw"}""",
        name = name,
    )

    @Test
    fun libraryJsonRoundTripDropsInvalidUrls() {
        val library = RayLibrary(
            subscriptions = listOf(
                RaySubscription("s1", "My sub", "https://example.com/sub", RayConfig.GROUP_WIFI, true, 12, 100L, 200L, 5, ""),
            ),
            keys = listOf(RayKey("k1", "Key", trojan, true, 1, 50L)),
        )
        val restored = RayLibrary.fromJson(JSONObject(library.toJson().toString()))
        assertEquals(library, restored)
        val bad = RayLibrary.fromJson(JSONObject("""{"subscriptions":[{"url":"ftp://x"},{"url":"not a url"}]}"""))
        assertTrue(bad.subscriptions.isEmpty())
    }

    @Test
    fun configNormalizersClampValues() {
        assertEquals(RayConfig.USER_MANUAL, RayConfig.normalizeUserMode(" Manual "))
        assertEquals(RayConfig.USER_AUTO, RayConfig.normalizeUserMode("x"))
        assertEquals(XrayCatalog.ENGINE_SINGBOX, RayConfig.normalizeEngine("sing-box"))
        assertEquals(XrayCatalog.ENGINE_XRAY, RayConfig.normalizeEngine("XRAY"))
        assertEquals(RayConfig.PROTECT_CDN, RayConfig.normalizeProtection("cloudflare"))
        assertEquals(RayConfig.WARP_AWG, RayConfig.normalizeWarpTransport("awg"))
        assertEquals(RayConfig.BALANCER_MANUAL, RayConfig.normalizeBalancer("selector"))
        assertEquals(RayConfig.GROUP_LTE, RayConfig.normalizeSubscriptionGroup("lte"))
    }

    @Test
    fun refreshSubscriptionsUpdatesAndKeepsNodesOnFailure() {
        val sub = RaySubscription("s1", "Sub", "https://example.com/sub", RayConfig.GROUP_AUTO)
        val library = RayLibrary(subscriptions = listOf(sub))
        val oldCache = XrayCache(nodes = listOf(node(sub.url, "old.example.com", name = "Old")))
        val okFetcher = object : XrayFetcher {
            override fun fetch(url: String): XrayFetchResult = XrayFetchResult(trojan, 12)
        }
        val (cache, updated) = RayLibrarySync.refreshSubscriptions(oldCache, library, okFetcher, nowMs = 1000L)
        val nodes = cache.nodesFor(XrayCatalog.GROUP_CUSTOM)
        assertEquals(1, nodes.size)
        assertEquals("NodeOne", nodes.first().name)
        assertEquals("n.example.com", JSONObject(nodes.first().configJson).getString("server"))
        assertEquals(1, updated.subscriptions.first().nodeCount)
        assertEquals(12, updated.subscriptions.first().intervalHours)
        assertEquals("", updated.subscriptions.first().error)

        val failFetcher = object : XrayFetcher {
            override fun fetch(url: String): XrayFetchResult? = null
        }
        val (kept, failedLib) = RayLibrarySync.refreshSubscriptions(cache, updated, failFetcher, nowMs = 2000L)
        assertEquals(1, kept.nodesFor(XrayCatalog.GROUP_CUSTOM).size)
        assertTrue(failedLib.subscriptions.first().error.isNotBlank())
        assertEquals("n.example.com", JSONObject(kept.nodesFor(XrayCatalog.GROUP_CUSTOM).first().configJson).getString("server"))
    }

    @Test
    fun syncLibraryRebuildsKeysAndRemovesDisabledSources() {
        val key = RayKey("k1", "Manual", trojan)
        val sub = RaySubscription("s1", "Sub", "https://example.com/sub", enabled = false)
        val library = RayLibrary(subscriptions = listOf(sub), keys = listOf(key))
        val cache = XrayCache(
            nodes = listOf(
                node(sub.url, "old.example.com"),
                node("other", "keep.example.com", XrayCatalog.GROUP_WIFI),
            ),
        )
        val synced = RayLibrarySync.syncLibrary(cache, library)
        val custom = synced.nodesFor(XrayCatalog.GROUP_CUSTOM)
        assertEquals(1, custom.size)
        assertEquals("key:k1", custom.first().source)
        assertEquals("NodeOne", custom.first().name)
        assertEquals(1, synced.nodesFor(XrayCatalog.GROUP_WIFI).size)
    }

    @Test
    fun nodePoolSelectsBuiltinAndCustomByModeAndNetwork() {
        val wifiSub = RaySubscription("s1", "W", "https://example.com/w", RayConfig.GROUP_WIFI)
        val autoSub = RaySubscription("s2", "A", "https://example.com/a", RayConfig.GROUP_AUTO)
        val library = RayLibrary(
            subscriptions = listOf(wifiSub, autoSub),
            keys = listOf(RayKey("k1", "Key", trojan)),
        )
        val cache = XrayCache(
            nodes = listOf(
                node(XrayCatalog.urlsForGroup(XrayCatalog.GROUP_WIFI).first(), "wifi.example.com", XrayCatalog.GROUP_WIFI),
                node(XrayCatalog.urlsForGroup(XrayCatalog.GROUP_LTE).first(), "lte.example.com", XrayCatalog.GROUP_LTE),
                node(wifiSub.url, "subw.example.com"),
                node(autoSub.url, "suba.example.com"),
                node("key:k1", "key.example.com"),
            ),
        )
        val autoLte = RayNodePool.available(cache, library, AppSettings(rayUserMode = RayConfig.USER_AUTO), wifiNetwork = false)
        assertEquals(setOf("lte.example.com", "suba.example.com"), autoLte.map { JSONObject(it.configJson).getString("server") }.toSet())

        val autoWifi = RayNodePool.available(cache, library, AppSettings(rayUserMode = RayConfig.USER_AUTO), wifiNetwork = true)
        assertEquals(setOf("wifi.example.com", "subw.example.com", "suba.example.com"), autoWifi.map { JSONObject(it.configJson).getString("server") }.toSet())

        val manual = RayNodePool.available(cache, library, AppSettings(rayUserMode = RayConfig.USER_MANUAL), wifiNetwork = false)
        assertEquals(setOf("subw.example.com", "suba.example.com", "key.example.com"), manual.map { JSONObject(it.configJson).getString("server") }.toSet())

        val shown = RayNodePool.userNodes(cache, library, AppSettings(rayUserMode = RayConfig.USER_AUTO))
        assertEquals(setOf("subw.example.com", "suba.example.com", "key.example.com"), shown.map { JSONObject(it.configJson).getString("server") }.toSet())
        val disabledLibrary = library.copy(keys = library.keys.map { it.copy(enabled = false) })
        val shownDisabled = RayNodePool.userNodes(cache, disabledLibrary, AppSettings(rayUserMode = RayConfig.USER_AUTO))
        assertEquals(setOf("subw.example.com", "suba.example.com"), shownDisabled.map { JSONObject(it.configJson).getString("server") }.toSet())
    }

    @Test
    fun needsRefreshDetectsDueSubscriptions() {
        val sub = RaySubscription("s1", "Sub", "https://example.com/sub", lastAttemptMs = 100L, intervalHours = 1)
        val library = RayLibrary(subscriptions = listOf(sub))
        val settings = AppSettings(rayUserMode = RayConfig.USER_MANUAL)
        val cache = XrayCache(nodes = listOf(node(sub.url, "n.example.com")))
        assertFalse(RayNodePool.needsRefresh(cache, library, settings, true, 200L))
        assertTrue(RayNodePool.needsRefresh(cache, library, settings, true, 4_000_000L))
        assertNotNull(RayNodePool.dueSubscriptionIds(library, 4_000_000L).firstOrNull())
    }
}
