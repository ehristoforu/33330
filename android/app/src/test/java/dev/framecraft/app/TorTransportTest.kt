package dev.framecraft.app

import dev.framecraft.app.tor.TorBridges
import dev.framecraft.app.tor.TorTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorTransportTest {
    @Test
    fun legacyWebtunnelBecomesAuto() {
        assertEquals(TorTransport.AUTO, TorTransport.normalize("webtunnel", false))
    }

    @Test
    fun emptyWithOwnBridgesIsCustom() {
        assertEquals(TorTransport.CUSTOM, TorTransport.normalize("", true))
        assertEquals(TorTransport.AUTO, TorTransport.normalize("", false))
    }

    @Test
    fun ampAliasesNormalize() {
        assertEquals(TorTransport.SNOWFLAKE_AMP, TorTransport.normalize("snowflake_amp", false))
        assertEquals(TorTransport.SNOWFLAKE_AMP, TorTransport.normalize("snowflake-amp", false))
    }

    @Test
    fun unknownFallsBackToAuto() {
        assertEquals(TorTransport.AUTO, TorTransport.normalize("nonsense", false))
    }

    @Test
    fun ampRebuildKeepsIceAndReplacesBroker() {
        val src = "snowflake 192.0.2.4:80 8838 fingerprint=8838 url=https://cdn.example/ " +
            "fronts=app.datapacket.com ice=stun:stun.example:3478 utls-imitate=hellorandomizedalpn"
        val out = TorBridges.ampRebuild(src, 0)
        assertTrue(out.startsWith("snowflake 192.0.2.5:80 "))
        assertTrue(out.contains("url=" + TorBridges.AMP_BROKER))
        assertTrue(out.contains("fronts=www.google.com"))
        assertTrue(out.contains("ice=stun:stun.example:3478"))
        assertTrue(out.contains("utls-imitate=hellorandomizedalpn"))
        assertFalse(out.contains("cdn.example"))
        assertFalse(out.contains("datapacket"))
    }

    @Test
    fun ampRebuildSecondIndexUsesPlaceholder() {
        val out = TorBridges.ampRebuild("snowflake 192.0.2.25:80 ice=a", 1)
        assertTrue(out.startsWith("snowflake 192.0.2.6:80 "))
    }

    @Test
    fun parseWebtunnelTargetsUrlDomain() {
        val bridge = TorBridges.parse(
            "webtunnel [2001:db8::1]:443 5739 url=https://wtb006.example.org/ ver=0.0.5",
        )
        assertTrue(bridge != null)
        assertEquals("wtb006.example.org" to 443, TorBridges.target(bridge!!))
    }
}
