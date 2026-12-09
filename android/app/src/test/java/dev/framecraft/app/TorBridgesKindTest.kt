package dev.framecraft.app

import dev.framecraft.app.tor.TorBridges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TorBridgesKindTest {
    @Test
    fun recognizesAllOrbotTypes() {
        val cases = mapOf(
            "obfs4 1.2.3.4:443 CERT=abc" to "obfs4",
            "webtunnel [2001:db8::1]:443 FP url=https://a/" to "webtunnel",
            "snowflake 192.0.2.1:80 FP url=https://b/" to "snowflake",
            "meek_lite 1.2.3.4:443 url=https://c/" to "meek",
            "dnstt 1.2.3.4:53 pubkey=abc" to "dnstt",
            "5.6.7.8:9001 0123456789ABCDEF0123456789ABCDEF01234567" to "vanilla",
            "5.6.7.8:9001 fp=0123456789ABCDEF0123456789ABCDEF01234567" to "vanilla",
        )
        cases.forEach { (line, kind) ->
            assertEquals(line, kind, TorBridges.kindOf(line))
        }
    }

    @Test
    fun rejectsUnknownAndComments() {
        assertNull(TorBridges.kindOf("# comment"))
        assertNull(TorBridges.kindOf("UseBridges 1"))
        assertNull(TorBridges.kindOf("unknownproto 1.2.3.4:1 x=y"))
    }

    @Test
    fun bridgeLinesKeepsKnownTypesOnly() {
        val text = """
            # header
            obfs4 1.2.3.4:443 cert=x
            Bridge webtunnel 5.6.7.8:443 fp url=https://b/
            5.6.7.8:9001 0123456789ABCDEF0123456789ABCDEF01234567
        """.trimIndent()
        val lines = TorBridges.bridgeLines(text)
        assertEquals(2, lines.size)
        assertEquals(true, lines[0].startsWith("obfs4 "))
        assertEquals(true, lines[1].startsWith("5.6.7.8:"))
    }
}
