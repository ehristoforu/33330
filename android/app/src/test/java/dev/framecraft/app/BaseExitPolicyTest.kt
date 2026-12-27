package dev.framecraft.app

import dev.framecraft.app.connect.BaseExitPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseExitPolicyTest {
    @Test
    fun allowPolicyAcceptsOnlySelectedCountries() {
        val policy = BaseExitPolicy.parsePolicy("de, us", exclude = false, checkSeconds = 30)
        assertTrue(policy.active)
        assertEquals(listOf("DE", "US"), policy.allow)
        assertTrue(policy.deny.isEmpty())
        assertTrue(policy.accepts("de"))
        assertFalse(policy.accepts("NL"))
        assertFalse(policy.accepts(""))
        assertEquals(30_000L, policy.intervalMs)
    }

    @Test
    fun excludePolicyRejectsSelectedCountries() {
        val policy = BaseExitPolicy.parsePolicy("IR, az", exclude = true, checkSeconds = 60)
        assertTrue(policy.allow.isEmpty())
        assertEquals(listOf("AZ", "IR"), policy.deny)
        assertFalse(policy.accepts("IR"))
        assertFalse(policy.accepts("az"))
        assertTrue(policy.accepts("DE"))
        assertFalse(policy.accepts(""))
    }

    @Test
    fun negatedSpecFromAetherUsesDenyList() {
        val policy = BaseExitPolicy.parsePolicy("!IR,RU", exclude = false, checkSeconds = 15)
        assertEquals(listOf("IR", "RU"), policy.deny)
        assertTrue(policy.allow.isEmpty())
        assertFalse(policy.accepts("RU"))
        assertTrue(policy.accepts("SE"))
        val eq = BaseExitPolicy.parsePolicy("=!IR", exclude = false, checkSeconds = 15)
        assertEquals(listOf("IR"), eq.deny)
        assertFalse(eq.accepts("IR"))
        assertTrue(eq.accepts("SE"))
    }

    @Test
    fun emptySelectionDisablesPolicy() {
        val policy = BaseExitPolicy.parsePolicy("", exclude = true, checkSeconds = 60)
        assertFalse(policy.active)
        assertTrue(policy.accepts(""))
        assertTrue(policy.accepts("DE"))
        assertEquals("Авто", policy.describe())
    }

    @Test
    fun checkIntervalIsNormalized() {
        assertEquals(60, BaseExitPolicy.normalizeCheckSeconds(0))
        assertEquals(60, BaseExitPolicy.normalizeCheckSeconds(-5))
        assertEquals(1, BaseExitPolicy.normalizeCheckSeconds(1))
        assertEquals(86_400, BaseExitPolicy.normalizeCheckSeconds(1_000_000))
        assertEquals(1_000L, BaseExitPolicy.parsePolicy("DE", exclude = false, checkSeconds = 1).intervalMs)
    }

    @Test
    fun policyDescribesMode() {
        assertEquals("только DE, US", BaseExitPolicy.parsePolicy("DE,US", exclude = false, checkSeconds = 60).describe())
        assertEquals("кроме IR", BaseExitPolicy.parsePolicy("IR", exclude = true, checkSeconds = 60).describe())
    }
}
