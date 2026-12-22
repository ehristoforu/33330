package dev.framecraft.app

import dev.framecraft.app.dns.DnsScanner
import org.junit.Assert.assertEquals
import org.junit.Test

class DnsScannerTest {
    @Test
    fun buildsValidDnsQuery() {
        val q = DnsScanner.buildQuery()
        assertEquals(29, q.size)
        assertEquals(0x12, q[0].toInt() and 0xff)
        assertEquals(0x34, q[1].toInt() and 0xff)
        assertEquals(1, q[2].toInt() and 0xff)
        assertEquals(1, q[5].toInt() and 0xff)
        assertEquals(7, q[12].toInt() and 0xff)
        assertEquals("example", String(q, 13, 7, Charsets.US_ASCII))
        assertEquals(3, q[20].toInt() and 0xff)
        assertEquals("com", String(q, 21, 3, Charsets.US_ASCII))
        assertEquals(0, q[24].toInt() and 0xff)
        assertEquals(0, q[25].toInt() and 0xff)
        assertEquals(1, q[26].toInt() and 0xff)
        assertEquals(0, q[27].toInt() and 0xff)
        assertEquals(1, q[28].toInt() and 0xff)
    }
}
