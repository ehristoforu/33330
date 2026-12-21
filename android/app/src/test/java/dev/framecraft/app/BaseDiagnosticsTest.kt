package dev.framecraft.app

import dev.framecraft.app.base.BaseDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseDiagnosticsTest {
    @Test
    fun parsesEngineStatsJson() {
        val json = """
            {"running":true,"version":"1.2.3","totalTcp":10,"totalUdp":4,
             "activeTcp":3,"dohQueries":9,"dohFails":2,"dnsFallback":1,"dnsFails":0,
             "dnsSuppressed":6,"dnsFiltered":4,"youtubeDns":5,"quicDropped":7,"cascadeFails":2,
             "hostCacheCount":7,"hostCacheHits":5,"autoTtlHits":3,
             "groups":[{"id":0,"calls":8,"fails":1,"pri":1,"comment":"tls"}]}
        """.trimIndent()
        val parsed = BaseDiagnostics.parseStats(json)
        assertNotNull(parsed)
        val stats = parsed!!
        assertTrue(stats.running)
        assertEquals("1.2.3", stats.version)
        assertEquals(10L, stats.totalTcp)
        assertEquals(4L, stats.totalUdp)
        assertEquals(7L, stats.hostCacheCount)
        assertEquals(5L, stats.hostCacheHits)
        assertEquals(3L, stats.autoTtlHits)
        assertEquals(3L, stats.activeTcp)
        assertEquals(9L, stats.dohQueries)
        assertEquals(2L, stats.dohFails)
        assertEquals(1L, stats.dnsFallback)
        assertEquals(6L, stats.dnsSuppressed)
        assertEquals(4L, stats.dnsFiltered)
        assertEquals(5L, stats.youtubeDns)
        assertEquals(7L, stats.quicDropped)
        assertEquals(2L, stats.cascadeFails)
        assertEquals(1, stats.groups.size)
        assertEquals(8, stats.groups[0].calls)
        assertEquals("tls", stats.groups[0].comment)
        val formatted = BaseDiagnostics.formatStats(stats)
        assertTrue(formatted.contains("TCP=10"))
        assertTrue(formatted.contains("группа #0"))
        assertTrue(formatted.contains("DoH=9/2"))
        assertTrue(formatted.contains("QUIC-drop=7"))
    }

    @Test
    fun rejectsBrokenStatsJson() {
        assertNull(BaseDiagnostics.parseStats(""))
        assertNull(BaseDiagnostics.parseStats("not json"))
    }

    @Test
    fun mapsErrorKindsToHumanLabels() {
        assertEquals("таймаут", BaseDiagnostics.errorLabel("timeout"))
        assertEquals("RST/сброс", BaseDiagnostics.errorLabel("reset"))
        assertEquals("малый ответ (<24 КБ)", BaseDiagnostics.errorLabel("short_body"))
        assertEquals("капча/согласие", BaseDiagnostics.errorLabel("captcha_or_consent"))
        assertEquals("не YouTube HTML", BaseDiagnostics.errorLabel("not_youtube_html"))
        assertEquals("не Discord HTML", BaseDiagnostics.errorLabel("not_discord_html"))
        assertTrue(BaseDiagnostics.errorLabel("http_403").contains("403"))
        assertEquals("OK", BaseDiagnostics.errorLabel(""))
        assertEquals("статистика недоступна", BaseDiagnostics.formatStats(null))
    }
}
