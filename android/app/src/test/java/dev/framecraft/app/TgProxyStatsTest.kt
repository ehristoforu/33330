package dev.framecraft.app

import dev.framecraft.app.base.TgProxyStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TgProxyStatsTest {
    @Test
    fun parsesFlatAndNestedStatsAndComputesRates() {
        val raw = TgProxyStats.parse(
            """{"bytes_down": 4096, "bytes_up": "1024", "connections_active": 3, "connections_total": 10, "balancer_median_rtt_ms": 42, "ws_errors": 2, "balancer_active_domain": "edge.example"}""",
        )
        assertNotNull(raw)
        assertEquals(4096L, raw!!.bytesDownTotal)
        assertEquals(1024L, raw.bytesUpTotal)
        assertEquals(3L, raw.active)
        assertEquals(10L, raw.total)
        assertEquals(42.0, raw.rttMs!!, 0.01)
        assertEquals(2L, raw.errors)
        assertEquals("edge.example", raw.domain)

        val next = TgProxyStats.parse("""{"socks5":{"bytes_down":6144,"bytes_up":2048,"connections_active":5,"connections_total":12},"mtproto":{"bytes_down":0,"bytes_up":0,"connections_active":1}}""")
        assertNotNull(next)
        assertEquals(6144L, next!!.bytesDownTotal)
        assertEquals(6L, next.active)
        val point = TgProxyStats.sample(next, raw, 1_000L, 3_000L)
        assertEquals(1024.0, point.downBps, 0.01)
        assertEquals(512.0, point.upBps, 0.01)
        assertEquals(6L, point.active)
    }

    @Test
    fun invalidOrEmptyStatsReturnNull() {
        assertNull(TgProxyStats.parse(""))
        assertNull(TgProxyStats.parse("not json"))
    }
}
