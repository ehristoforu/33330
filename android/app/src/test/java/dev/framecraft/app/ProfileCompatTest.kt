package dev.framecraft.app

import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.ProfileCompat
import dev.framecraft.app.data.Room
import dev.framecraft.app.data.S3
import dev.framecraft.app.data.Server
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.data.modeCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileCompatTest {
    @Test
    fun supportsOnlyTurnAndDirectWireGuard() {
        assertTrue(ProfileCompat.supportsWg("turn"))
        assertTrue(ProfileCompat.supportsWg("direct"))
        assertFalse(ProfileCompat.supportsWg("s3"))
        assertFalse(ProfileCompat.supportsWg("room-x"))
        assertFalse(ProfileCompat.supportsWg("tor"))
        assertEquals(ProfileCompat.supportsWg("direct"), ProfileCompat.supportsTransport("direct"))
        assertFalse(ProfileCompat.supportsTransport("s3"))
    }

    @Test
    fun sanitizeLeavesNativeProfilesUntouched() {
        val profile = Profile(protocol = "tots", carrier = "s3", provider = "ok", mode = "weird", transport = "tls")
        assertSame(profile, ProfileCompat.sanitize(profile))
        val jorey = Profile(protocol = "jorey", provider = "vk-anon", vkAccessToken = "token")
        assertSame(jorey, ProfileCompat.sanitize(jorey))
    }

    @Test
    fun sanitizeNormalizesModeCarrierAndAuth() {
        val normalized = ProfileCompat.sanitize(
            Profile(protocol = "turn", carrier = "s3", provider = "jitsi", mode = "weird", transport = "tls"),
        )
        assertEquals("raw", normalized.mode)
        assertEquals("s3", normalized.carrier)
        assertEquals("tls", normalized.transport)

        assertEquals("raw", ProfileCompat.sanitize(Profile(carrier = "s3", provider = "jitsi", mode = "wg")).mode)
        assertEquals("wg", ProfileCompat.sanitize(Profile(carrier = "turn", provider = "jitsi", mode = "wg")).mode)

        for (provider in listOf("vk", "vk-teams", "ok", "max", "manual")) {
            val out = ProfileCompat.sanitize(Profile(carrier = "s3", provider = provider, authMode = "guest"))
            assertEquals("turn", out.carrier)
        }
        assertEquals("tor", ProfileCompat.sanitize(Profile(carrier = "tor", provider = "vk")).carrier)

        val directNoPass = ProfileCompat.sanitize(
            Profile(carrier = "direct", provider = "jitsi", transport = "tls", obfs = "rtp-chacha", mode = "raw"),
        )
        assertEquals("tcp", directNoPass.transport)

        val directNoObfs = ProfileCompat.sanitize(
            Profile(
                carrier = "direct", provider = "jitsi", transport = "tls", obfs = "none", mode = "raw",
                server = Server(host = "host", password = "pw"),
            ),
        )
        assertEquals("tcp", directNoObfs.transport)

        val directTls = ProfileCompat.sanitize(
            Profile(
                carrier = "direct", provider = "jitsi", transport = "tls", obfs = "rtp-chacha", mode = "raw",
                server = Server(host = "host", password = "pw"),
            ),
        )
        assertEquals("tls", directTls.transport)

        val anonWithToken = ProfileCompat.sanitize(Profile(provider = "vk-anon", vkAccessToken = "tok", authMode = "guest"))
        assertEquals("vk", anonWithToken.provider)
        assertEquals("account", anonWithToken.authMode)
        assertEquals("vk-anon", ProfileCompat.sanitize(Profile(provider = "vk-anon", authMode = "guest")).provider)

        val teams = ProfileCompat.sanitize(Profile(provider = "vk-teams", authMode = "account"))
        assertEquals("guest", teams.authMode)
        assertEquals("guest", ProfileCompat.sanitize(Profile(provider = "vk-teams", authMode = "guest")).authMode)
    }

    @Test
    fun categorizesProfilesForModeSwitching() {
        val tor = profileCompatTestBase().copy(carrier = "tor")
        val grouped = profileCompatTestBase().copy(torBridgeGroup = "group-1")
        val dns = Profile(protocol = "dnstt")
        val slipnet = Profile(protocol = "slipnet")
        val native = Profile(protocol = "mrtt")
        val plain = profileCompatTestBase()

        assertEquals("tor", tor.modeCategory())
        assertEquals("tor", grouped.modeCategory())
        assertEquals("dns", dns.modeCategory())
        assertEquals("dns", slipnet.modeCategory())
        assertEquals("tunnel", native.modeCategory())
        assertEquals("tunnel", plain.modeCategory())

        assertTrue(tor.compatibleWithMode("tor"))
        assertFalse(tor.compatibleWithMode("dns"))
        assertFalse(tor.compatibleWithMode("tunnel"))
        assertFalse(tor.compatibleWithMode("base"))
        assertFalse(tor.compatibleWithMode("xray"))

        assertTrue(dns.compatibleWithMode("dns"))
        assertFalse(dns.compatibleWithMode("tor"))
        assertFalse(dns.compatibleWithMode("tunnel"))

        assertTrue(native.compatibleWithMode("tunnel"))
        assertTrue(plain.compatibleWithMode("tunnel"))
        assertTrue(plain.compatibleWithMode("auto"))
        assertFalse(plain.compatibleWithMode("tor"))
        assertFalse(plain.compatibleWithMode("dns"))
        assertFalse(plain.compatibleWithMode("base"))
        assertFalse(plain.compatibleWithMode("xray"))
    }
}
