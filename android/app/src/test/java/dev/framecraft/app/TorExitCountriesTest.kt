package dev.framecraft.app

import dev.framecraft.app.tor.EXIT_COUNTRIES
import dev.framecraft.app.tor.EXIT_COUNTRY_CODES
import dev.framecraft.app.tor.exitCountryByCode
import dev.framecraft.app.tor.normalizeExitCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorExitCountriesTest {
    @Test
    fun codesAreUniqueAndOrbotSet() {
        assertEquals(EXIT_COUNTRY_CODES.size, EXIT_COUNTRY_CODES.toSet().size)
        assertTrue("RU" in EXIT_COUNTRY_CODES)
        assertEquals(24, EXIT_COUNTRY_CODES.size)
        assertEquals(EXIT_COUNTRY_CODES.size, EXIT_COUNTRIES.size)
    }

    @Test
    fun normalizeAndLookup() {
        assertEquals("DE", normalizeExitCode(" de "))
        assertNull(normalizeExitCode(""))
        assertNull(normalizeExitCode("XX"))
        assertEquals("US", exitCountryByCode("us")?.code)
        assertNull(exitCountryByCode("zz"))
    }
}
