package dev.unitt.app

import dev.unitt.app.data.Profile
import dev.unitt.app.data.ProfileCompat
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
    fun sanitizeKeepsWarpOnTurn() {
        val p = Profile(mode = "warp", carrier = "s3", provider = "vk-teams")
        val q = ProfileCompat.sanitize(p)
        assertEquals("warp", q.mode)
        assertEquals("turn", q.carrier)
    }
}
