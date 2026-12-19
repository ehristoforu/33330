package dev.framecraft.app

import dev.framecraft.app.carrier.CarrierOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarrierOutputTest {
    @Test
    fun cleansAnsiAndExtractsReadableError() {
        assertEquals("session ready", CarrierOutput.clean("\u001B[32m session ready \u001B[0m"))
        assertEquals(
            "noise handshake: timeout",
            CarrierOutput.readable("\u001B[31m[DNS] tunnel not ready (attempt 2): noise handshake: timeout\u001B[0m"),
        )
        assertEquals(
            "dial tcp: connection refused",
            CarrierOutput.readable("time=12:00 level=ERROR msg=\"dial tcp: connection refused\" tag=dnstt"),
        )
        assertEquals(
            "runtime error",
            CarrierOutput.readable("CottenDNS: runtime error"),
        )
    }

    @Test
    fun classifiesFatalAndRecoverableErrors() {
        assertTrue(CarrierOutput.isFatal("SSH: ssh: handshake failed: ssh: unable to authenticate, attempted methods [none password]"))
        assertTrue(CarrierOutput.isFatal("CottenDNS: invalid configuration"))
        assertTrue(CarrierOutput.isFatal("Soar: listener must be IPv4 loopback"))
        assertFalse(CarrierOutput.isFatal("[DNS] tunnel not ready (attempt 1): noise handshake: timeout"))
        assertTrue(CarrierOutput.isError("[DNS] tunnel not ready (attempt 1): noise handshake: timeout"))
        assertFalse(CarrierOutput.isError("session ready"))
        assertFalse(CarrierOutput.isError("Listening on TCP port 1080"))
    }

    @Test
    fun formatsTimeoutReason() {
        assertEquals("туннель не ответил за 36 с", CarrierOutput.timeoutReason(36_000L))
        assertEquals("туннель не ответил за 1 с", CarrierOutput.timeoutReason(1L))
    }
}
