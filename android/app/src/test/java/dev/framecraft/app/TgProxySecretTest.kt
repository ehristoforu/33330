package dev.framecraft.app

import dev.framecraft.app.base.TgProxySecret
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TgProxySecretTest {
    @Test
    fun normalizesLegacyAndPrefixedSecrets() {
        val raw = "0123456789abcdef0123456789abcdef"
        assertEquals("dd$raw", TgProxySecret.normalize(raw))
        assertEquals("dd$raw", TgProxySecret.normalize("DD${raw.uppercase()}"))
        assertEquals("dd$raw", TgProxySecret.normalize("dd$raw"))
        val ee = "ee${raw}7777772e676f6f676c652e636f6d"
        assertEquals(ee, TgProxySecret.normalize(ee))
        assertNull(TgProxySecret.normalize("bad"))
        assertFalse(TgProxySecret.valid(""))
        assertTrue(TgProxySecret.valid("dd$raw"))
    }

    @Test
    fun generatedSecretUsesDdPrefix() {
        val secret = TgProxySecret.generate()
        assertEquals(34, secret.length)
        assertTrue(secret.startsWith("dd"))
        assertTrue(TgProxySecret.valid(secret))
    }
}
