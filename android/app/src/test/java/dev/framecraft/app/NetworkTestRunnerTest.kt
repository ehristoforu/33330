package dev.framecraft.app

import dev.framecraft.app.base.NetworkTestRunner
import dev.framecraft.app.connect.BaseModeCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkTestRunnerTest {
    @Test
    fun recommendationDistinguishesBaseWhitelistAndNetwork() {
        assertEquals("base", NetworkTestRunner.recommend(baseOk = true, controlOk = true))
        assertEquals("base", NetworkTestRunner.recommend(baseOk = true, controlOk = false))
        assertEquals("whitelist", NetworkTestRunner.recommend(baseOk = false, controlOk = true))
        assertEquals("network", NetworkTestRunner.recommend(baseOk = false, controlOk = false))
    }

    @Test
    fun modeRecommendationCoversAvailableChannels() {
        assertEquals(BaseModeCatalog.HYBRID, NetworkTestRunner.recommendMode(true, true, true, true).first)
        assertEquals(BaseModeCatalog.BASE, NetworkTestRunner.recommendMode(true, false, false, false).first)
        assertEquals(BaseModeCatalog.AUTOWARP, NetworkTestRunner.recommendMode(false, true, false, false).first)
        assertEquals(BaseModeCatalog.MASQUE, NetworkTestRunner.recommendMode(false, false, true, false).first)
        assertEquals(BaseModeCatalog.PSIPHON, NetworkTestRunner.recommendMode(false, false, false, true).first)
        assertEquals(BaseModeCatalog.PSIPHON, NetworkTestRunner.recommendMode(false, false, false, false).first)
        assertTrue(NetworkTestRunner.recommendMode(false, true, false, false).second.isNotBlank())
    }

    @Test
    fun validatesQuicVersionNegotiationReply() {
        val reply = ByteArray(16)
        reply[0] = 0xC0.toByte()
        assertTrue(NetworkTestRunner.isValidQuicNegotiation(reply, 16))
        reply[4] = 1
        assertFalse(NetworkTestRunner.isValidQuicNegotiation(reply, 16))
        reply[4] = 0
        reply[0] = 0x40
        assertFalse(NetworkTestRunner.isValidQuicNegotiation(reply, 16))
        assertFalse(NetworkTestRunner.isValidQuicNegotiation(reply, 4))
    }

    @Test
    fun validatesDnsReply() {
        val reply = ByteArray(32)
        reply[0] = 0x12
        reply[1] = 0x34
        reply[2] = 0x81.toByte()
        reply[3] = 0x80.toByte()
        assertTrue(NetworkTestRunner.isValidDnsReply(reply, 32))
        assertFalse(NetworkTestRunner.isValidDnsReply(reply, 4))
        reply[3] = 0x83.toByte()
        assertFalse(NetworkTestRunner.isValidDnsReply(reply, 32))
        reply[3] = 0x80.toByte()
        reply[0] = 0x55
        assertFalse(NetworkTestRunner.isValidDnsReply(reply, 32))
    }
}
