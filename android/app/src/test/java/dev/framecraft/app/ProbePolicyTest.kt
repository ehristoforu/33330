package dev.framecraft.app

import dev.framecraft.app.tunnel.ProbePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbePolicyTest {
    @Test
    fun acceptsAnyValidHttpResponseAsReachable() {
        assertTrue(ProbePolicy.isPreferred(204))
        assertTrue(ProbePolicy.isPreferred(302))
        assertFalse(ProbePolicy.isPreferred(403))
        assertTrue(ProbePolicy.isReachableResponse(204))
        assertTrue(ProbePolicy.isReachableResponse(403))
        assertFalse(ProbePolicy.isReachableResponse(0))
    }

    @Test
    fun parsesCloudflareTrace() {
        val body = "fl=1f2\nh=www.cloudflare.com\nip=203.0.113.7\nts=1\nloc=de\n"
        val (ip, loc) = ProbePolicy.parseTrace(body)
        assertEquals("203.0.113.7", ip)
        assertEquals("DE", loc)
    }

    @Test
    fun traceFallbackReturnsEmptyValues() {
        assertEquals("" to "", ProbePolicy.parseTrace(""))
        assertEquals("" to "", ProbePolicy.parseTrace("not a trace"))
    }

    @Test
    fun endpointsPreferHttpsGenerate204() {
        assertTrue(ProbePolicy.connectivityUrls.size >= 2)
        assertTrue(ProbePolicy.connectivityUrls.all { it.startsWith("https://") && it.contains("generate_204") })
        assertTrue(ProbePolicy.traceUrl.startsWith("https://"))
    }
}
