package dev.framecraft.app

import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseStrategyBuilder
import dev.framecraft.app.base.StrategyOperatorCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyOperatorCatalogTest {
    @Test
    fun detectsCarrierAliasesAndMccMnc() {
        assertEquals("mts", StrategyOperatorCatalog.detect("MTS RUS")?.key)
        assertEquals("mts", StrategyOperatorCatalog.detect("МТС")?.key)
        assertEquals("mts", StrategyOperatorCatalog.detect("", "25001")?.key)
        assertEquals("megafon", StrategyOperatorCatalog.detect("МегаФон")?.key)
        assertEquals("megafon", StrategyOperatorCatalog.detect("", "25002")?.key)
        assertEquals("tele2", StrategyOperatorCatalog.detect("Tele2")?.key)
        assertEquals("tele2", StrategyOperatorCatalog.detect("Теле2")?.key)
        assertEquals("tele2", StrategyOperatorCatalog.detect("T2")?.key)
        assertEquals("tele2", StrategyOperatorCatalog.detect("Yota")?.key)
        assertEquals("tele2", StrategyOperatorCatalog.detect("", "25020,25011")?.key)
        assertEquals("beeline", StrategyOperatorCatalog.detect("Билайн")?.key)
        assertEquals("beeline", StrategyOperatorCatalog.detect("", "25099")?.key)
        assertEquals("rostelecom", StrategyOperatorCatalog.detect("Ростелеком")?.key)
        assertEquals("rostelecom", StrategyOperatorCatalog.detect("Дом.ру")?.key)
        assertEquals("rostelecom", StrategyOperatorCatalog.detect("Dom.Ru")?.key)
        assertEquals("rostelecom", StrategyOperatorCatalog.detect("", "25003")?.key)
        assertEquals("motiv", StrategyOperatorCatalog.detect("Мотив")?.key)
        assertNull(StrategyOperatorCatalog.detect("Unknown ISP"))
        assertNull(StrategyOperatorCatalog.detect(""))
    }

    @Test
    fun profilesReferenceExistingTemplatesAndStrategies() {
        val templateIds = BaseStrategyBuilder.templates.map { it.id }.toSet()
        StrategyOperatorCatalog.profiles.forEach { profile ->
            assertTrue(profile.key.isNotBlank())
            assertTrue(profile.label.isNotBlank())
            assertTrue(profile.recommendedStrategyIds.isNotEmpty())
            assertTrue(profile.preferredTemplateIds.isNotEmpty())
            profile.preferredTemplateIds.forEach { assertTrue("$it for ${profile.key}", it in templateIds) }
        }
        val ids = StrategyOperatorCatalog.profiles.flatMap { it.recommendedStrategyIds }.toSet()
        assertTrue(ids.contains("real-29-operator-mts-megafon"))
        assertTrue(ids.contains("real-30-operator-tele2-yota"))
        assertTrue(ids.contains("real-31-operator-beeline"))
        assertTrue(ids.contains("real-32-operator-rostelecom"))
    }

    @Test
    fun affinityPromotesOperatorNetworkAndFlags() {
        val generic = BaseStrategy(id = "g", name = "g", tags = listOf("tls", "universal"), args = listOf("-r1+s"))
        val rt = BaseStrategy(
            id = "real-32-operator-rostelecom",
            name = "rt",
            tags = listOf("tls", "rostelecom", "operator", "wifi", "clean", "no-oob"),
            args = listOf("-r1+s"),
        )
        val rtProfile = StrategyOperatorCatalog.profile("rostelecom")
        assertTrue(StrategyOperatorCatalog.affinity(rt, rtProfile, true) > StrategyOperatorCatalog.affinity(generic, rtProfile, true))
        assertTrue(StrategyOperatorCatalog.affinity(rt, rtProfile, true) > StrategyOperatorCatalog.affinity(rt, rtProfile, false))
        val tele2Profile = StrategyOperatorCatalog.profile("tele2")
        assertTrue(tele2Profile?.prefersFakePrimary == true)
        val fake = BaseStrategy(id = "f", name = "f", tags = listOf("tls", "tele2", "chameleon", "mobile"), args = listOf("-f-1"))
        val clean = BaseStrategy(id = "c", name = "c", tags = listOf("tls", "tele2", "wifi", "clean"), args = listOf("-r1+s"))
        assertTrue(StrategyOperatorCatalog.affinity(fake, tele2Profile, false) > StrategyOperatorCatalog.affinity(clean, tele2Profile, false))
    }

    @Test
    fun networkKindMapsTransports() {
        assertEquals("mobile", StrategyOperatorCatalog.networkKind(false, true, false))
        assertEquals("wifi", StrategyOperatorCatalog.networkKind(true, false, false))
        assertEquals("ethernet", StrategyOperatorCatalog.networkKind(false, false, true))
        assertEquals("other", StrategyOperatorCatalog.networkKind(false, false, false))
    }
}
