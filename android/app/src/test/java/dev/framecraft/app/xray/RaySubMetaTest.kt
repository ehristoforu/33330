package dev.framecraft.app.xray

import dev.framecraft.app.data.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RaySubMetaTest {
    @Test
    fun unwrapsSubscriptionWrappers() {
        assertEquals("https://example.com/sub", RaySubMeta.unwrapUrl("https://example.com/sub"))
        assertEquals(
            "https://example.com/sub",
            RaySubMeta.unwrapUrl("hiddify://install-config?url=https%3A%2F%2Fexample.com%2Fsub"),
        )
        assertEquals(
            "https://example.com/sub",
            RaySubMeta.unwrapUrl("v2raytun://import/aHR0cHM6Ly9leGFtcGxlLmNvbS9zdWI="),
        )
        assertEquals(
            "https://example.com/sub",
            RaySubMeta.unwrapUrl("happ://add/aHR0cHM6Ly9leGFtcGxlLmNvbS9zdWI="),
        )
        assertEquals(
            "https://example.com/sub",
            RaySubMeta.unwrapUrl("clash://install-config?url=https%3A%2F%2Fexample.com%2Fsub"),
        )
        assertEquals(
            "https://example.com/sub",
            RaySubMeta.unwrapUrl("sing-box://import-remote-profile?url=https%3A%2F%2Fexample.com%2Fsub"),
        )
        assertEquals("", RaySubMeta.unwrapUrl("vless://uuid@host:443#n"))
        assertEquals("", RaySubMeta.unwrapUrl("happ://crypt/abc"))
    }

    @Test
    fun parsesUserInfoAndHeadlines() {
        val info = RaySubMeta.parseUserInfo("upload=100; download=200; total=1000; expire=1893456000")!!
        assertEquals(100L, info.upload)
        assertEquals(200L, info.download)
        assertEquals(1000L, info.total)
        assertEquals(1893456000_000L, info.expireAtMs)
        val title = java.util.Base64.getEncoder().encodeToString("My Panel".toByteArray())
        val body = "# profile-title: base64:$title\n# profile-update-interval: 12\n# fragment: record\n# support-url: https://support.example\nvless://x\n"
        val meta = RaySubMeta.parseHeadlines(body)
        assertEquals("My Panel", meta.title)
        assertEquals(12, meta.intervalHours)
        assertEquals("record", meta.fragment)
        assertEquals("https://support.example", meta.supportUrl)
        assertEquals("panel.yaml", RaySubMeta.filenameFromDisposition("attachment; filename=\"panel.yaml\""))
        assertEquals("Sub Name.yaml", RaySubMeta.filenameFromDisposition("attachment; filename*=UTF-8''Sub%20Name.yaml"))
        assertEquals("15841afc", RaySubMeta.hwidForHost("abc", "example.com").take(8))
        assertEquals(32, RaySubMeta.hwidForHost("abc", "example.com").length)
    }

    @Test
    fun subscriptionNormalizesWrapperAndKeepsNewFields() {
        val sub = RaySubscription(
            id = "s1",
            name = "Sub",
            url = "https://example.com/sub",
            etag = "\"e1\"",
            lastModified = "Wed",
            uploadBytes = 10L,
            downloadBytes = 20L,
            totalBytes = 100L,
            expireAtMs = 1893456000_000L,
            supportUrl = "https://support.example",
            webPageUrl = "https://web.example",
            serverFragment = "record",
            autoName = false,
        )
        val restored = RaySubscription.fromJson(JSONObject(sub.toJson().toString()))!!
        assertEquals(sub, restored)
        assertTrue(RaySubscription.validUrl("hiddify://install-config?url=https%3A%2F%2Fexample.com%2Fsub"))
        val wrapped = JSONObject().put("url", "hiddify://install-config?url=https%3A%2F%2Fexample.com%2Fsub")
        assertEquals("https://example.com/sub", RaySubscription.fromJson(wrapped)!!.url)
        assertFalse(RaySubscription.validUrl("ftp://example.com/sub"))
        assertEquals(10, RayConfig.normalizeAutoExpected(99))
        assertEquals(2000, RayConfig.normalizeAutoTolerance(99999))
        assertEquals(10, RayConfig.normalizeAutoInterval(1))
    }

    @Test
    fun refreshAppliesMetadataFragmentAndNotModified() {
        val sub = RaySubscription("s1", "Sub", "https://example.com/sub", autoName = true)
        val library = RayLibrary(subscriptions = listOf(sub))
        val link = "trojan://pw@node.example.com:443?sni=node.example.com#Node"
        val etags = ArrayList<String>()
        val fetcher = object : XrayFetcher {
            override fun fetch(url: String): XrayFetchResult? = null
            override fun fetch(request: XrayFetchRequest): XrayFetchResult? {
                etags += request.etag
                return XrayFetchResult(
                    body = link,
                    intervalHours = 24,
                    title = "Panel",
                    uploadBytes = 5L,
                    downloadBytes = 7L,
                    totalBytes = 100L,
                    expireAtMs = 1893456000_000L,
                    etag = "e1",
                    lastModified = "L1",
                    fragment = "record",
                )
            }
        }
        val (cache, updated) = RayLibrarySync.refreshSubscriptions(
            XrayCache(), library, fetcher, nowMs = 1000L,
            requestFor = { XrayFetchRequest(it.url, etag = it.etag, lastModified = it.lastModified) },
        )
        val first = updated.subscriptions.first()
        assertEquals("Panel", first.name)
        assertEquals(24, first.intervalHours)
        assertEquals("e1", first.etag)
        assertEquals("L1", first.lastModified)
        assertEquals(5L, first.uploadBytes)
        assertEquals(7L, first.downloadBytes)
        assertEquals(100L, first.totalBytes)
        assertEquals(1893456000_000L, first.expireAtMs)
        assertEquals("record", first.serverFragment)
        assertEquals(listOf(""), etags)
        val node = cache.nodesFor(XrayCatalog.GROUP_CUSTOM).single()
        val tls = JSONObject(node.configJson).getJSONObject("tls")
        assertEquals("record", tls.getString("fragment"))

        val notModifiedFetcher = object : XrayFetcher {
            override fun fetch(url: String): XrayFetchResult? = null
            override fun fetch(request: XrayFetchRequest): XrayFetchResult? {
                etags += request.etag
                return XrayFetchResult(body = "", notModified = true, etag = request.etag, lastModified = "L2")
            }
        }
        val (keptCache, after304) = RayLibrarySync.refreshSubscriptions(
            cache, updated, notModifiedFetcher, nowMs = 2000L,
            requestFor = { XrayFetchRequest(it.url, etag = it.etag, lastModified = it.lastModified) },
        )
        assertEquals(listOf("", "e1"), etags)
        assertEquals("L2", after304.subscriptions.first().lastModified)
        assertEquals("e1", after304.subscriptions.first().etag)
        assertEquals(0L, after304.subscriptions.first().error.length.toLong())
        assertEquals(1, keptCache.nodesFor(XrayCatalog.GROUP_CUSTOM).size)
        assertEquals(2000L, after304.subscriptions.first().lastOkMs)
    }

    @Test
    fun customIntervalAndNameArePreserved() {
        val sub = RaySubscription(
            "s1", "My Name", "https://example.com/sub",
            intervalHours = 3, customInterval = true, autoName = false,
        )
        val fetcher = object : XrayFetcher {
            override fun fetch(url: String): XrayFetchResult? = XrayFetchResult(
                "trojan://pw@node.example.com:443#N", intervalHours = 24, title = "Other",
            )
        }
        val (_, updated) = RayLibrarySync.refreshSubscriptions(XrayCache(), RayLibrary(subscriptions = listOf(sub)), fetcher, 10L)
        assertEquals("My Name", updated.subscriptions.first().name)
        assertEquals(3, updated.subscriptions.first().intervalHours)
    }

    @Test
    fun cdnEdgesAndLatencyMeasure() {
        assertEquals(
            listOf("104.21.70.21", "188.114.97.6"),
            RayCdn.parseEdges("104.21.70.21, 8.8.8.8, bad, 188.114.97.6"),
        )
        val ok = RayDelayTest.measureLatency(1080, "u", "p", "http://x", 1000) { _, _, _, _, _ -> 204 }
        assertTrue(ok.error.isEmpty())
        val bad = RayDelayTest.measureLatency(1080, "u", "p", "http://x", 1000) { _, _, _, _, _ -> 500 }
        assertEquals("код 500", bad.error)
        val none = RayDelayTest.measureLatency(1080, "u", "p", "http://x", 1000) { _, _, _, _, _ -> null }
        assertEquals("нет ответа", none.error)
        assertTrue(AppSettings().rayBlockQuic)
    }

    @Test
    fun refreshFollowsClashProxyProviders() {
        val sub = RaySubscription("s1", "Main", "https://example.com/main")
        val mainBody = "proxy-providers:\n  main:\n    type: http\n    url: https://panel.example/sub\n"
        val fetcher = object : XrayFetcher {
            override fun fetch(url: String): XrayFetchResult? = when (url) {
                sub.url -> XrayFetchResult(mainBody, 6)
                "https://panel.example/sub" -> XrayFetchResult("trojan://pw@node.example.com:443#Node", 6)
                else -> null
            }
        }
        val (cache, updated) = RayLibrarySync.refreshSubscriptions(
            XrayCache(), RayLibrary(subscriptions = listOf(sub)), fetcher, nowMs = 50L,
        )
        assertEquals(1, cache.nodesFor(XrayCatalog.GROUP_CUSTOM).size)
        assertEquals(1, updated.subscriptions.first().nodeCount)
    }
}
