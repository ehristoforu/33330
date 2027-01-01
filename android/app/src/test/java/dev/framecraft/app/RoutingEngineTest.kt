package dev.framecraft.app

import dev.framecraft.app.tunnel.BypassRoutes
import dev.framecraft.app.tunnel.DomainRouteResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingEngineTest {
    @Test
    fun parsesIpv4AndIpv6Cidrs() {
        val v4 = BypassRoutes.parseOne("10.0.0.0/8")
        assertNotNull(v4)
        assertEquals(4, v4!!.family)
        assertEquals(8, v4.prefix)
        assertEquals("10.0.0.0", v4.toAddressString())

        val v6 = BypassRoutes.parseOne("2a00:1450:4001::/48")
        assertNotNull(v6)
        assertEquals(6, v6!!.family)
        assertEquals(48, v6.prefix)
        assertTrue(v6.toAddressString().startsWith("2a00:1450:4001"))

        val single = BypassRoutes.parseOne("192.168.1.5")
        assertEquals(32, single!!.prefix)
        assertNull(BypassRoutes.parseOne("not-an-ip"))
        assertNull(BypassRoutes.parseOne("10.0.0.0/33"))
        assertNull(BypassRoutes.parseOne("2a00::/129"))
    }

    @Test
    fun complementOfExcludedCidrDoesNotCoverExcludedRange() {
        val excluded = listOf(BypassRoutes.parseOne("10.0.0.0/8")!!)
        val routes = BypassRoutes.allowedRoutesExcluding(excluded, 4)
        assertTrue(routes.isNotEmpty())
        val blocked = BypassRoutes.parseOne("10.20.30.40")!!
        assertTrue(routes.none { it == blocked })
        val totalA = BypassRoutes.parseOne("0.0.0.0/0")!!
        assertEquals(4, totalA.family)
        assertTrue(routes.none { it.prefix == 0 })
    }

    @Test
    fun multipleOverlappingExclusionsAreMerged() {
        val excluded = listOfNotNull(
            BypassRoutes.parseOne("10.0.0.0/8"),
            BypassRoutes.parseOne("10.1.0.0/16"),
            BypassRoutes.parseOne("11.0.0.0/8"),
        )
        val routes = BypassRoutes.allowedRoutesExcluding(excluded, 4)
        assertTrue(routes.none { it.prefix == 0 })
        assertTrue(routes.size <= 256)
    }

    @Test
    fun subtractRemovesHostFromRouteRanges() {
        val allowed = listOf(BypassRoutes.parseOne("0.0.0.0/0")!!)
        val excluded = listOf(BypassRoutes.parseOne("1.2.3.4")!!)
        val routes = BypassRoutes.subtract(allowed, excluded)
        assertEquals(32, routes.size)
        assertTrue(routes.none { it == excluded[0] })
        val v6 = BypassRoutes.subtract(
            listOf(BypassRoutes.parseOne("::/0")!!),
            listOf(BypassRoutes.parseOne("2001:db8::1")!!),
        )
        assertEquals(128, v6.size)
    }

    @Test
    fun domainRulesExpandSuffixAndSkipEmpty() {
        val expanded = DomainRouteResolver.expandRules(listOf(".ru", "example.com", "*.youtube.com", "bad domain"))
        assertTrue(expanded.contains("example.com"))
        assertTrue(expanded.contains("youtube.com"))
        assertTrue(expanded.contains("gosuslugi.ru"))
        assertTrue(expanded.none { it.startsWith(".") || it == "bad domain" })
    }
}
