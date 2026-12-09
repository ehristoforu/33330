package dev.unitt.app

import dev.unitt.app.data.Profile
import dev.unitt.app.data.ProfileCompat
import dev.unitt.app.data.WarpConf
import dev.unitt.app.data.WarpPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WarpCompatTest {
    @Test
    fun presetEndpointParsed() {
        assertEquals("compup.ahpc.fi:500", ProfileCompat.warpEndpoint(WarpPresets.publicWarp))
    }

    @Test
    fun endpointOnlyFromPeerSection() {
        val ini = """
            [Interface]
            Endpoint = wrong.example:1
            [Peer]
            PublicKey = abc
            Endpoint = right.example:51820
        """.trimIndent()
        assertEquals("right.example:51820", ProfileCompat.warpEndpoint(ini))
    }

    @Test
    fun warpWithoutEndpointIsBlocked() {
        val p = Profile(mode = "warp", warp = "[Interface]\nPrivateKey = x\nAddress = 172.16.0.2/32")
        assertTrue(ProfileCompat.blockers(p).any { it.contains("Endpoint") })
    }

    @Test
    fun warpWithEndpointNeedsNoServerHost() {
        val p = Profile(mode = "warp", carrier = "turn", provider = "vk-teams", warp = WarpPresets.publicWarp)
        val blockers = ProfileCompat.blockers(p)
        assertTrue(blockers.none { it == "не задан сервер" })
    }

    @Test
    fun withEndpointReplacesPeerEndpoint() {
        val out = ProfileCompat.withEndpoint(WarpPresets.publicWarp, "162.159.192.1:2408")
        assertEquals("162.159.192.1:2408", ProfileCompat.warpEndpoint(out))
        assertTrue(out.contains("PrivateKey = Bxe+"))
    }

    @Test
    fun withEndpointInsertsIntoPeerSection() {
        val ini = "[Interface]\nPrivateKey = x\nAddress = 172.16.0.2/32\n\n[Peer]\nPublicKey = abc"
        val out = ProfileCompat.withEndpoint(ini, "1.2.3.4:2408")
        assertEquals("1.2.3.4:2408", ProfileCompat.warpEndpoint(out))
        assertTrue(out.indexOf("[Peer]") < out.indexOf("Endpoint"))
    }

    @Test
    fun junkParamsSetAndRemoved() {
        val withJunk = ProfileCompat.withJunk(WarpPresets.publicWarp, 16, 40, 70)
        assertTrue(withJunk.contains("Jc = 16"))
        assertTrue(withJunk.contains("Jmin = 40"))
        assertTrue(withJunk.contains("Jmax = 70"))
        val changed = ProfileCompat.withJunk(withJunk, 6, 10, 50)
        assertTrue(changed.contains("Jc = 6"))
        assertTrue(!changed.contains("Jc = 16"))
        val clean = ProfileCompat.withJunk(changed, null)
        assertTrue(!clean.contains("Jc ="))
    }

    @Test
    fun versionBuildsExpectedKeys() {
        val awg = WarpConf.build(WarpPresets.publicWarp, "3.1", "DNS")
        assertTrue(awg.contains("Jc = 4"))
        assertTrue(awg.contains("S3 = 0"))
        assertTrue(awg.contains("I1 = <b 0x"))
        assertTrue(awg.contains("RekeyAfterTime = 100-120"))
        assertTrue(awg.contains("RandomTrailers = off"))
        assertTrue(awg.contains("PersistentKeepalive = 25-35"))
        assertEquals("3.1", WarpConf.versionOf(awg))
        val wg = WarpConf.build(awg, "wg")
        assertEquals("wg", WarpConf.versionOf(wg))
        assertTrue(!wg.contains("Jc"))
        assertTrue(wg.contains("PrivateKey = Bxe+"))
    }

    @Test
    fun dnsReplaced() {
        val out = ProfileCompat.withDns(WarpPresets.publicWarp, "9.9.9.9")
        assertTrue(out.contains("DNS = 9.9.9.9"))
        assertTrue(!out.contains("77.88.8.8"))
    }

    @Test
    fun randomHeadersReplaceDefaults() {
        val ini = WarpConf.build(WarpPresets.publicWarp, "3.1", "DNS")
        val out = WarpConf.randomHeaders(ini)
        for (k in listOf("H1", "H2", "H3", "H4", "S1", "S2", "S3", "S4")) {
            assertTrue("missing $k", out.contains("$k = "))
        }
        assertTrue(out.lines().none { it.trim() == "H1 = 1" })
        assertEquals("3.1", WarpConf.versionOf(out))
    }

    @Test
    fun privateKeyReplaced() {
        val out = ProfileCompat.withPrivateKey(WarpPresets.publicWarp, "NEWKEY=")
        assertTrue(out.contains("PrivateKey = NEWKEY="))
        assertTrue(!out.contains("Bxe+"))
        val added = ProfileCompat.withPrivateKey("[Interface]\nAddress = 1.2.3.4/32", "K")
        assertTrue(added.contains("PrivateKey = K"))
    }

    @Test
    fun sanitizeKeepsWarpOnTurn() {
        val p = Profile(mode = "warp", carrier = "s3", provider = "vk-teams")
        val q = ProfileCompat.sanitize(p)
        assertEquals("warp", q.mode)
        assertEquals("turn", q.carrier)
    }
}
