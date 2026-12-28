package dev.framecraft.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.min

enum class FrameCraftColorStyle(val key: String) {
  VIVID("vivid"),
  TINTED("tinted"),
  SOFT("soft"),
  MONOCHROME("monochrome"),
}

object FrameCraftPalette {
  const val DEFAULT_COLOR = 0xFFF44847L

  val presets: List<Long> = listOf(
      0xFFF44847L,
      0xFF007AFFL,
      0xFFCB30E0L,
      0xFFFF2D55L,
      0xFFFF8D28L,
      0xFFFFCC00L,
      0xFF34C759L,
      0xFF8E8E93L,
  )

  fun normalizeColor(value: Long): Long {
    val rgb = value and 0xFFFFFFL
    return if (rgb == 0L) DEFAULT_COLOR else 0xFF000000L or rgb
  }

  fun normalizeStyle(key: String): String =
      FrameCraftColorStyle.entries.firstOrNull { it.key == key.trim().lowercase() }?.key ?: "monochrome"
}

fun frameCraftColorScheme(
    seedColor: Color,
    dark: Boolean,
    colorStyle: String,
    pureBlack: Boolean,
): ColorScheme {
  val style = FrameCraftPalette.normalizeStyle(colorStyle)
  val seed = seedColor.toLab()
  val monochrome = style == "monochrome"
  val hue = if (monochrome) 250.0 else seed.hue
  val chroma = if (monochrome) 2.0 else seed.chroma
  val vivid = style == "vivid" || style == "tinted"
  val tintChroma = when {
    style == "tinted" -> min(chroma / 6.0, 10.0)
    else -> null
  }

  fun neutral(tone: Double, maxChroma: Double = 3.0): Color {
    val c = if (monochrome) min(maxChroma, 1.4) else tintChroma ?: maxChroma
    return labColor(tone, c, hue)
  }

  val shift = if (dark && pureBlack) 6.0 else 0.0
  fun tone(base: Double): Double =
      if (dark) (base - shift).coerceAtLeast(0.0) else base

  val primaryTone = if (dark) (seed.l + 3.0).coerceIn(50.0, 75.0) else seed.l.coerceIn(35.0, 60.0)
  val primary = when (style) {
    "monochrome" -> labColor(if (dark) 82.0 else 24.0, 1.8, hue)
    "soft" -> labColor(if (dark) 80.0 else 40.0, min(chroma * 0.55, 42.0), hue)
    else -> labColor(primaryTone, min(chroma, 95.0), hue)
  }
  val onPrimary = when (style) {
    "monochrome" -> labColor(if (dark) 12.0 else 98.0, 1.2, hue)
    "soft" -> onColorFor(primary)
    else -> if (primaryTone <= 60.0) Color.White else labColor(10.0, min(chroma, 90.0), hue)
  }
  val containerChroma = min(chroma, 48.0)
  val primaryContainer = if (monochrome) {
    labColor(if (dark) 28.0 else 90.0, 1.6, hue)
  } else {
    labColor(if (dark) 30.0 else 90.0, containerChroma, hue)
  }
  val onPrimaryContainer = if (monochrome) {
    labColor(if (dark) 90.0 else 22.0, 1.2, hue)
  } else {
    labColor(if (dark) 90.0 else 30.0, min(containerChroma * 0.25, 12.0), hue)
  }
  val secondaryTone = if (dark) 80.0 else 40.0
  val secondaryChroma = if (monochrome) 0.0 else if (vivid) min(chroma, 16.0) else min(chroma * 0.5, 16.0)
  val secondary = if (monochrome) {
    labColor(if (dark) 82.0 else 30.0, 1.2, hue)
  } else {
    labColor(secondaryTone, secondaryChroma, hue)
  }
  val onSecondary = if (monochrome) {
    labColor(if (dark) 12.0 else 98.0, 0.8, hue)
  } else {
    onColorFor(secondary)
  }
  val secondaryContainer = if (monochrome) {
    labColor(if (dark) 28.0 else 90.0, 1.2, hue)
  } else {
    labColor(if (dark) 30.0 else 90.0, secondaryChroma, hue)
  }
  val onSecondaryContainer = if (monochrome) {
    labColor(if (dark) 90.0 else 24.0, 1.0, hue)
  } else {
    labColor(if (dark) 90.0 else 10.0, min(secondaryChroma * 0.5, 8.0), hue)
  }
  val tertiaryHue = if (monochrome) hue else (hue + 60.0) % 360.0
  val tertiaryChroma = if (monochrome) 1.2 else if (vivid) min(chroma, 24.0) else min(chroma * 0.6, 24.0)
  val tertiaryTone = if (monochrome) (if (dark) 82.0 else 30.0) else if (dark) 80.0 else 40.0
  val tertiary = labColor(tertiaryTone, tertiaryChroma, tertiaryHue)
  val onTertiary = if (monochrome) labColor(if (dark) 12.0 else 98.0, 0.8, hue) else onColorFor(tertiary)
  val tertiaryContainer = labColor(if (dark) 30.0 else 90.0, tertiaryChroma, tertiaryHue)
  val onTertiaryContainer = labColor(if (dark) 90.0 else 10.0, min(tertiaryChroma * 0.4, 10.0), tertiaryHue)
  val inversePrimary = labColor(if (dark) 24.0 else 82.0, min(chroma, 95.0), hue)

  val surface = neutral(tone(if (dark) 6.0 else 98.0), if (dark) 3.0 else 1.5)
  val surfaceBright = neutral(tone(if (dark) 24.0 else 98.0), if (dark) 3.0 else 1.5)
  val surfaceDim = neutral(tone(if (dark) 6.0 else 90.0))
  val surfaceContainerLowest = neutral(tone(if (dark) 4.0 else 100.0))
  val surfaceContainerLow = neutral(tone(if (dark) 10.0 else 96.0))
  val surfaceContainer = neutral(tone(if (dark) 15.0 else 94.0))
  val surfaceContainerHigh = neutral(tone(if (dark) 21.0 else 92.0))
  val surfaceContainerHighest = neutral(tone(if (dark) 27.0 else 90.0))
  val onSurface = neutral(if (dark) 91.0 else 15.0)
  val onSurfaceVariant = neutral(if (dark) 68.0 else 44.0)
  val outline = neutral(if (dark) 50.0 else 52.0)
  val outlineVariant = neutral(if (dark) 28.0 else 82.0)
  val inverseSurface = neutral(if (dark) 90.0 else 20.0)
  val inverseOnSurface = neutral(if (dark) 20.0 else 96.0)

  val error = if (dark) Color(0xFFF2B8B5) else Color(0xFFB3261E)
  val onError = if (dark) Color(0xFF601410) else Color(0xFFFFFFFF)
  val errorContainer = if (dark) Color(0xFF8C1D18) else Color(0xFFFFDAD6)
  val onErrorContainer = if (dark) Color(0xFFF9DEDC) else Color(0xFF410002)

  val base = if (dark) darkColorScheme() else lightColorScheme()
  return base.copy(
      primary = primary,
      onPrimary = onPrimary,
      primaryContainer = primaryContainer,
      onPrimaryContainer = onPrimaryContainer,
      inversePrimary = inversePrimary,
      secondary = secondary,
      onSecondary = onSecondary,
      secondaryContainer = secondaryContainer,
      onSecondaryContainer = onSecondaryContainer,
      tertiary = tertiary,
      onTertiary = onTertiary,
      tertiaryContainer = tertiaryContainer,
      onTertiaryContainer = onTertiaryContainer,
      background = if (dark) { if (pureBlack) Color.Black else surface } else surfaceContainer,
      onBackground = onSurface,
      surface = surface,
      onSurface = onSurface,
      surfaceVariant = surfaceContainerHighest,
      onSurfaceVariant = onSurfaceVariant,
      surfaceTint = primary,
      inverseSurface = inverseSurface,
      inverseOnSurface = inverseOnSurface,
      error = error,
      onError = onError,
      errorContainer = errorContainer,
      onErrorContainer = onErrorContainer,
      outline = outline,
      outlineVariant = outlineVariant,
      scrim = Color.Black,
      surfaceBright = surfaceBright,
      surfaceDim = surfaceDim,
      surfaceContainer = surfaceContainer,
      surfaceContainerHigh = surfaceContainerHigh,
      surfaceContainerHighest = surfaceContainerHighest,
      surfaceContainerLow = surfaceContainerLow,
      surfaceContainerLowest = surfaceContainerLowest,
  )
}
