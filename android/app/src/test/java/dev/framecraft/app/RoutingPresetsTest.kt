package dev.framecraft.app

import dev.framecraft.app.data.DomainRuleError
import dev.framecraft.app.data.RoutingPresets
import dev.framecraft.app.data.SplitTunnel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingPresetsTest {
    @Test
    fun presetsAreUniqueAndResolvable() {
        val ids = RoutingPresets.presets.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        RoutingPresets.presets.forEach { assertNotNull(RoutingPresets.byId(it.id)) }
        assertNull(RoutingPresets.byId("missing"))
    }

    @Test
    fun applyEnablesExcludeAndMerges() {
        val preset = RoutingPresets.byId("full")!!
        val out = RoutingPresets.apply(SplitTunnel(mode = "off", packages = listOf("custom.app")), preset)
        assertEquals("exclude", out.mode)
        assertTrue(out.packages.contains("custom.app"))
        assertTrue(out.packages.containsAll(RoutingPresets.bankPackages))
        assertTrue(out.cidrs.containsAll(RoutingPresets.ruCidrs))
        assertTrue(out.domains.containsAll(RoutingPresets.ruDomains))
        assertEquals(out.packages.size, out.packages.distinct().size)
    }

    @Test
    fun applyIsIdempotent() {
        val preset = RoutingPresets.byId("banks")!!
        val once = RoutingPresets.apply(SplitTunnel(), preset)
        val twice = RoutingPresets.apply(once, preset)
        assertEquals(once, twice)
    }

    @Test
    fun withoutRemovesPresetRules() {
        val preset = RoutingPresets.byId("banks")!!
        val withPreset = RoutingPresets.apply(SplitTunnel(mode = "exclude", packages = listOf("keep.me")), preset)
        val removed = RoutingPresets.without(withPreset, preset)
        assertTrue(removed.packages.contains("keep.me"))
        assertFalse(removed.packages.any { it in RoutingPresets.bankPackages })
        assertEquals("exclude", removed.mode)
    }

    @Test
    fun containsDetectsAppliedPreset() {
        val preset = RoutingPresets.byId("domains")!!
        val s = RoutingPresets.apply(SplitTunnel(), preset)
        assertTrue(RoutingPresets.contains(s, preset))
        assertFalse(RoutingPresets.contains(SplitTunnel(), preset))
    }

    @Test
    fun matchesDomainHandlesSuffixAndExact() {
        val rules = listOf(".ru", "yandex.ru", ".рф")
        assertTrue(RoutingPresets.matchesDomain("sberbank.ru", rules))
        assertTrue(RoutingPresets.matchesDomain("www.yandex.ru", rules))
        assertTrue(RoutingPresets.matchesDomain("yandex.ru", rules))
        assertTrue(RoutingPresets.matchesDomain("почта.рф", rules))
        assertFalse(RoutingPresets.matchesDomain("example.com", rules))
    }

    @Test
    fun normalizeDomainStripsWildcards() {
        assertEquals("example.ru", RoutingPresets.normalizeDomain("*.Example.RU"))
        assertEquals(".ru", RoutingPresets.normalizeDomain(".RU"))
        assertNull(RoutingPresets.normalizeDomain(""))
        assertNull(RoutingPresets.normalizeDomain("bad domain"))
        assertNull(RoutingPresets.normalizeDomain("nodot"))
    }

    @Test
    fun ruCidrsAreValid() {
        assertTrue(RoutingPresets.ruCidrs.all { dev.framecraft.app.connect.Cidr.isValid(it) })
        assertTrue(RoutingPresets.bankPackages.all { it.contains('.') && !it.contains(' ') })
    }

    @Test
    fun engineRulesHandleRuTldsAndPunycode() {
        val (rules, ruDomestic) = RoutingPresets.engineDomainRules(listOf(".ru", ".рф", "example.com"))
        assertTrue(ruDomestic)
        assertTrue(".ru" in rules)
        assertTrue(".xn--p1ai" in rules)
        assertTrue("example.com" in rules)
        val (onlyExplicit, noWildcard) = RoutingPresets.engineDomainRules(listOf("example.com"))
        assertEquals(listOf("example.com"), onlyExplicit)
        assertFalse(noWildcard)
    }

    @Test
    fun matchesDomainHandlesCyrillicAndPunycode() {
        val puny = RoutingPresets.asciiDomain("почта.рф")
        assertNotNull(puny)
        assertTrue(RoutingPresets.matchesDomain(puny!!, listOf(".рф")))
        assertTrue(RoutingPresets.matchesDomain("почта.рф", listOf(".xn--p1ai")))
        assertFalse(RoutingPresets.matchesDomain("example.com", listOf(".рф")))
    }

    @Test
    fun normalizeDomainStripsUrlPathAndPort() {
        assertEquals("example.com", RoutingPresets.normalizeDomain("https://Example.COM/path?x=1#top"))
        assertEquals("example.com", RoutingPresets.normalizeDomain("http://example.com:8080/a"))
        assertEquals("example.com", RoutingPresets.normalizeDomain("example.com:443"))
        assertEquals("example.com", RoutingPresets.normalizeDomain("*.example.com."))
        assertNull(RoutingPresets.normalizeDomain("example.com:99999"))
        assertNull(RoutingPresets.normalizeDomain("example.com:abc"))
        assertNull(RoutingPresets.normalizeDomain("https://"))
    }

    @Test
    fun addDomainRejectsDuplicatesConflictsAndLimit() {
        assertEquals("yandex.ru", RoutingPresets.addDomain(emptyList(), "https://yandex.ru/path").domain)
        assertEquals(DomainRuleError.INVALID, RoutingPresets.addDomain(emptyList(), "bad domain").error)
        assertEquals(DomainRuleError.DUPLICATE, RoutingPresets.addDomain(listOf("yandex.ru"), "YANDEX.RU").error)

        val parent = RoutingPresets.addDomain(listOf("yandex.ru"), "www.yandex.ru")
        assertEquals(DomainRuleError.CONFLICT, parent.error)
        assertEquals("yandex.ru", parent.existing)
        val tld = RoutingPresets.addDomain(listOf(".ru"), "yandex.ru")
        assertEquals(DomainRuleError.CONFLICT, tld.error)
        assertEquals(".ru", tld.existing)
        val child = RoutingPresets.addDomain(listOf("www.yandex.ru"), ".yandex.ru")
        assertEquals(DomainRuleError.CONFLICT, child.error)

        val full = (1..RoutingPresets.MAX_DOMAIN_RULES).map { "s$it.example.com" }
        assertEquals(DomainRuleError.LIMIT, RoutingPresets.addDomain(full, "extra.example.com").error)
    }
}
