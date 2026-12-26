package dev.framecraft.app.xray

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class XraySubscriptionsTest {
    private val validBody = "trojan://secret@n.example.com:443?sni=n.example.com#n"

    private fun hang(): Nothing {
        while (true) {
            runCatching { Thread.sleep(5_000) }
        }
    }

    private fun oldCache(url: String, config: String): XrayCache = XrayCache(
        sources = listOf(
            XraySourceState(
                url = url,
                group = XrayCatalog.GROUP_WIFI,
                lastAttemptMs = 10L,
                lastOkMs = 10L,
                nodeCount = 1,
            ),
        ),
        nodes = listOf(
            XrayNode(
                source = url,
                group = XrayCatalog.GROUP_WIFI,
                fingerprint = XrayCache.fingerprint(XrayCatalog.ENGINE_SINGBOX, config),
                protocol = "trojan",
                engine = XrayCatalog.ENGINE_SINGBOX,
                configJson = config,
            ),
        ),
    )

    @Test
    fun keepsOldNodesWhenSomeSourcesFail() {
        val urls = XrayCatalog.urlsForGroup(XrayCatalog.GROUP_WIFI)
        val oldConfig = """{"type":"trojan","server":"old.example.com","server_port":443,"password":"pw"}"""
        val old = oldCache(urls[0], oldConfig)
        val fetcher = object : XrayFetcher {
            override fun fetch(url: String): XrayFetchResult? =
                if (url == urls[1]) XrayFetchResult(validBody, 12) else null
        }
        val result = XraySubscriptions.refreshCache(
            old,
            setOf(XrayCatalog.GROUP_WIFI),
            yandexProxy = false,
            fetcher = fetcher,
            totalTimeoutMs = 2_000,
            candidateTimeoutMs = 500,
        )
        assertEquals(1, result.updatedSources)
        assertEquals(urls.size - 1, result.failedSources)
        assertEquals(12, result.cache.sources.first { it.url == urls[1] }.intervalHours)
        val nodes = result.cache.nodesFor(XrayCatalog.GROUP_WIFI)
        assertTrue(nodes.any { it.source == urls[0] && it.configJson.contains("old.example.com") })
        assertTrue(nodes.any { it.source == urls[1] && it.configJson.contains("n.example.com") })
        val failedState = result.cache.sources.first { it.url == urls[0] }
        assertEquals(10L, failedState.lastOkMs)
        assertTrue(failedState.lastAttemptMs > 10L)
    }

    @Test
    fun timesOutHungSourceAndUpdatesFastOne() {
        val urls = XrayCatalog.urlsForGroup(XrayCatalog.GROUP_WIFI)
        val fetcher = object : XrayFetcher {
            override fun fetch(url: String): XrayFetchResult? {
                if (url == urls[0]) hang()
                return if (url == urls[1]) XrayFetchResult(validBody, 6) else null
            }
        }
        val started = System.currentTimeMillis()
        val result = XraySubscriptions.refreshCache(
            XrayCache(),
            setOf(XrayCatalog.GROUP_WIFI),
            yandexProxy = false,
            fetcher = fetcher,
            totalTimeoutMs = 900,
            candidateTimeoutMs = 300,
        )
        val elapsed = System.currentTimeMillis() - started
        assertTrue("refresh took $elapsed ms", elapsed < 3_000)
        assertEquals(1, result.updatedSources)
        assertEquals(urls.size - 1, result.failedSources)
        assertTrue(result.cache.nodesFor(XrayCatalog.GROUP_WIFI).any { it.configJson.contains("n.example.com") })
    }

    @Test
    fun totalTimeoutBoundsSlowCandidates() {
        val urls = XrayCatalog.urlsForGroup(XrayCatalog.GROUP_LTE)
        val fetcher = object : XrayFetcher {
            override fun fetch(url: String): XrayFetchResult? = hang()
        }
        val started = System.currentTimeMillis()
        val result = XraySubscriptions.refreshCache(
            XrayCache(),
            setOf(XrayCatalog.GROUP_LTE),
            yandexProxy = true,
            fetcher = fetcher,
            totalTimeoutMs = 450,
            candidateTimeoutMs = 300,
        )
        val elapsed = System.currentTimeMillis() - started
        assertTrue("refresh took $elapsed ms", elapsed < 2_500)
        assertEquals(0, result.updatedSources)
        assertEquals(urls.size, result.failedSources)
        assertFalse(result.changed)
    }

    @Test
    fun fallsBackFromWrappedUrlToDirect() {
        val urls = XrayCatalog.urlsForGroup(XrayCatalog.GROUP_LTE)
        val calls = Collections.synchronizedList(ArrayList<String>())
        val fetcher = object : XrayFetcher {
            override fun fetch(url: String): XrayFetchResult? {
                calls += url
                return if (url.startsWith(XrayCatalog.YANDEX_PROXY_PREFIX)) {
                    null
                } else {
                    XrayFetchResult(validBody, 24)
                }
            }
        }
        val result = XraySubscriptions.refreshCache(
            XrayCache(),
            setOf(XrayCatalog.GROUP_LTE),
            yandexProxy = true,
            fetcher = fetcher,
            totalTimeoutMs = 5_000,
            candidateTimeoutMs = 2_000,
        )
        assertEquals(urls.size, result.updatedSources)
        assertEquals(0, result.failedSources)
        val wrappedCount = urls.count { XrayCatalog.wrapYandexProxy(it) != it }
        assertEquals(wrappedCount, calls.count { it.startsWith(XrayCatalog.YANDEX_PROXY_PREFIX) })
        assertTrue(result.cache.sources.all { it.intervalHours == 24 })
    }

    @Test
    fun skipsThrowingFetchSource() {
        val urls = XrayCatalog.urlsForGroup(XrayCatalog.GROUP_WIFI)
        val fetcher = object : XrayFetcher {
            override fun fetch(url: String): XrayFetchResult? = throw IllegalStateException("network down")
        }
        val result = XraySubscriptions.refreshCache(
            XrayCache(),
            setOf(XrayCatalog.GROUP_WIFI),
            yandexProxy = false,
            fetcher = fetcher,
            totalTimeoutMs = 1_000,
            candidateTimeoutMs = 300,
        )
        assertEquals(0, result.updatedSources)
        assertEquals(urls.size, result.failedSources)
        assertFalse(result.changed)
    }
}
