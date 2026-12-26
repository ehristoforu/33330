package dev.framecraft.app

import dev.framecraft.app.base.BaseBuiltins
import dev.framecraft.app.base.BaseStrategyBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseYoutubeCoverageTest {
    @Test
    fun presetsValidateAndIncludeYoutubeCascade() {
        val presets = BaseBuiltins.presets()
        presets.forEach { s ->
            val validation = BaseStrategyBuilder.validateTokens(s.args)
            assertTrue("${s.id}: ${validation.errors}", validation.ok)
            assertTrue(s.id, s.command.contains("-H googlevideo.com,youtube.com"))
            assertTrue(s.id, s.command.contains("-d1"))
        }
    }

    @Test
    fun youtubeCoveragePrependedOnlyWithoutFilter() {
        val raw = listOf("-Kt", "-V443", "-r1+s")
        val covered = BaseBuiltins.withYoutubeCoverage(raw).joinToString(" ")
        assertTrue(covered.contains("-H googlevideo.com,youtube.com"))
        assertTrue(covered.contains("-Kt -V443 -r1+s"))
        val filtered = BaseBuiltins.YOUTUBE_HOSTS.split(" ") + raw
        assertEquals(filtered, BaseBuiltins.withYoutubeCoverage(filtered))
    }
}
