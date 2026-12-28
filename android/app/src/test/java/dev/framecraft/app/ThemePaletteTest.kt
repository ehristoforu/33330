package dev.framecraft.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.framecraft.app.ui.theme.FrameCraftPalette
import dev.framecraft.app.ui.theme.frameCraftColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePaletteTest {
    @Test
    fun paletteValuesNormalize() {
        assertEquals("monochrome", FrameCraftPalette.normalizeStyle("unknown"))
        assertEquals("monochrome", FrameCraftPalette.normalizeStyle(" MONOCHROME "))
        assertEquals(FrameCraftPalette.DEFAULT_COLOR, FrameCraftPalette.normalizeColor(0L))
        assertEquals(0xFFFF007AFFL, FrameCraftPalette.normalizeColor(0x00007AFFL))
    }

    @Test
    fun lightPageSitsBelowCard() {
        val scheme = frameCraftColorScheme(Color(0xFFF44847), dark = false, colorStyle = "vivid", pureBlack = false)
        assertTrue(scheme.surface.luminance() > scheme.background.luminance())
        assertTrue(scheme.surfaceVariant.luminance() < scheme.surface.luminance())
    }

    @Test
    fun darkPureBlackStartsWithBlackPage() {
        val scheme = frameCraftColorScheme(Color(0xFF007AFF), dark = true, colorStyle = "vivid", pureBlack = true)
        assertEquals(Color.Black, scheme.background)
        assertTrue(scheme.surface.luminance() > scheme.background.luminance())
    }

    @Test
    fun monochromeStyleDropsSeedHue() {
        val scheme = frameCraftColorScheme(Color(0xFF34C759), dark = false, colorStyle = "monochrome", pureBlack = false)
        val primary = scheme.primary
        assertEquals(primary.red, primary.green, 0.02f)
        assertEquals(primary.green, primary.blue, 0.02f)
    }
}
