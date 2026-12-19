package dev.framecraft.app

import dev.framecraft.app.base.BaseDomainResult
import dev.framecraft.app.base.BaseStrategyTestResult
import dev.framecraft.app.base.BaseStrategyTester
import dev.framecraft.app.base.BaseTestCache
import dev.framecraft.app.base.BaseTestProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseDomainTesterTest {
    @Test
    fun quickProfileContainsYoutubeAndLongRedirector() {
        assertEquals(
            listOf("www.youtube.com", "redirector.googlevideo.com"),
            BaseTestProfiles.QUICK.hosts,
        )
        assertEquals(10, BaseTestProfiles.YOUTUBE.hosts.size)
        assertEquals(14, BaseTestProfiles.FULL.hosts.size)
        assertTrue(BaseTestProfiles.FULL.hosts.contains("discord.com"))
        assertTrue(BaseTestProfiles.FULL.hosts.contains("www.instagram.com"))
    }

    @Test
    fun customDomainsNormalizedDedupedAndCapped() {
        val raw = (1..30).map { "Host$it.Example.RU" } + listOf("bad host", "nodot", "https://site.com/path", ".leading")
        val profile = BaseTestProfiles.custom(raw)
        assertEquals(BaseTestProfiles.ID_CUSTOM, profile.id)
        assertTrue(profile.hosts.size <= BaseTestProfiles.MAX_CUSTOM)
        assertEquals(profile.hosts.size, profile.hosts.distinct().size)
        assertEquals("host1.example.ru", profile.hosts.first())
        assertEquals("site.com", BaseTestProfiles.normalizeHost("https://site.com/path"))
        assertEquals("leading.com", BaseTestProfiles.normalizeHost("leading.com."))
    }

    @Test
    fun rankingSortsByPassRatioThenLatency() {
        fun result(id: String, passed: Int, avg: Long): BaseStrategyTestResult {
            val domains = (0 until 4).map { i ->
                BaseDomainResult("d$i.test", i < passed, if (i < passed) avg else 0L, 24576, i < passed, if (i < passed) "" else "timeout")
            }
            return BaseStrategyTestResult(id, id, BaseTestProfiles.ID_QUICK, domains)
        }
        val ranked = BaseStrategyTester.rank(
            listOf(result("half", 2, 50), result("allSlow", 4, 500), result("allFast", 4, 100)),
        )
        assertEquals(listOf("allFast", "allSlow", "half"), ranked.map { it.strategyId })
        assertEquals("4/4 (100%) · 100 мс", BaseStrategyTester.scoreLabel(ranked.first()))
    }

    @Test
    fun reportContainsPerDomainStatus() {
        val result = BaseStrategyTestResult(
            strategyId = "s1",
            strategyLabel = "Test",
            profileId = BaseTestProfiles.ID_QUICK,
            domains = listOf(
                BaseDomainResult("www.youtube.com", true, 152, 24576, true, ""),
                BaseDomainResult("redirector.googlevideo.com", false, 3000, 0, false, "timeout"),
            ),
        )
        val report = BaseStrategyTester.report(result)
        assertTrue(report.contains("Test — 1/2 (50%)"))
        assertTrue(report.contains("www.youtube.com: 1/1 · 152 мс"))
        assertTrue(report.contains("redirector.googlevideo.com: 0/1 · 3000 мс · таймаут"))
    }

    @Test
    fun testCacheRoundTripsResults() {
        val result = BaseStrategyTestResult(
            strategyId = "cache-1",
            strategyLabel = "Cache",
            profileId = BaseTestProfiles.ID_YOUTUBE,
            domains = listOf(
                BaseDomainResult("www.youtube.com", true, 200, 25000, true, ""),
                BaseDomainResult("i.ytimg.com", false, 900, 0, false, "reset"),
            ),
            atMs = 123456L,
        )
        val decoded = BaseTestCache.decode(BaseTestCache.encode(listOf(result)))
        assertEquals(1, decoded.size)
        assertEquals(result, decoded[0])
        assertTrue(BaseTestCache.decode("broken").isEmpty())
    }

    @Test
    fun resolvedProfileFallsBackToQuickWhenCustomEmpty() {
        assertEquals(BaseTestProfiles.ID_QUICK, BaseTestProfiles.resolve("custom", emptyList()).id)
        val p = BaseTestProfiles.resolve("youtube", emptyList())
        assertEquals(BaseTestProfiles.ID_YOUTUBE, p.id)
        assertEquals("example.com", BaseTestProfiles.normalizeHost("example.com"))
        assertNull(BaseTestProfiles.normalizeHost("bad host"))
    }
}
