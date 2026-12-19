package dev.framecraft.app

import dev.framecraft.app.base.BaseCheckCache
import dev.framecraft.app.base.BaseCheckRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseCheckCacheTest {
    @Test
    fun encodeDecodeRoundTrips() {
        val records = listOf(
            BaseCheckRecord("Wi-Fi", "pq-tls-youtube", 24_600, true, 820, 12345, ""),
            BaseCheckRecord("Мобильная", "mobile-universal", 24_576, false, 1500, 999, "timeout"),
        )
        val decoded = BaseCheckCache.decode(BaseCheckCache.encode(records))
        assertEquals(records, decoded)
    }

    @Test
    fun brokenJsonReturnsEmpty() {
        assertTrue(BaseCheckCache.decode("bad").isEmpty())
        assertTrue(BaseCheckCache.decode("").isEmpty())
    }

    @Test
    fun invalidRecordsAreSkipped() {
        val text = """[{"network":"Wi-Fi","id":"a"},{"network":"","id":"b"},{"network":"Wi-Fi","id":""}]"""
        val decoded = BaseCheckCache.decode(text)
        assertEquals(1, decoded.size)
        assertEquals("a", decoded[0].id)
        assertFalse(decoded[0].pqOk)
    }

    @Test
    fun summaryContainsBytesAndPq() {
        val summary = BaseCheckCache.summary(
            BaseCheckRecord("Wi-Fi", "yt", 25_000, true, 700, 1, ""),
        )
        assertTrue(summary.contains("25 000") || summary.contains("25000"))
        assertTrue(summary.contains("PQ OK"))
        val failed = BaseCheckCache.summary(
            BaseCheckRecord("Wi-Fi", "x", 24_576, false, 200, 2, ""),
        )
        assertTrue(failed.contains("PQ FAIL"))
        assertEquals("", BaseCheckCache.summary(null))
    }
}
