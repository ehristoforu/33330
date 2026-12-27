package dev.framecraft.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.max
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
      FrameCraftColorStyle.entries.firstOrNull { it.key == key.trim().lowercase() }?.key ?: "vivid"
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
  val hue = if (monochrome) 0.0 else seed.hue
  val chroma = if (monochrome) 0.0 else seed.chroma
  val surfaceChroma = when {
    monochrome -> 0.0
    style == "tinted" -> min(max(chroma * 0.16, 0.0), 6.0)
    else -> min(max(chroma * 0.02, 0.0), 1.2)
  }
  val blackMode = dark && pureBlack
  val bodyChroma = min(max(chroma * 0.05, 0.0), 4.5)
  fun neutral(tone: Double, tint: Double = surfaceChroma): Color = labColor(tone, tint, hue)
  fun text(tone: Double): Color = labColor(tone, bodyChroma, hue)

  val seedPrimary = when (style) {
    "monochrome" -> labColor(if (dark) 93.0 else 10.0, 0.0, 0.0)
    "soft" -> labColor(if (dark) 78.0 else 42.0, min(chroma * 0.55, 42.0), hue)
    else -> labColor(
        l = if (dark) (seed.l + 6.0).coerceIn(60.0, 82.0) else seed.l.coerceIn(42.0, 60.0),
        chroma = min(chroma, 95.0),
        hueDeg = hue,
    )
  }
  val onSeedPrimary = when (style) {
    "monochrome" -> labColor(if (dark) 12.0 else 98.0, 0.0, 0.0)
    else -> onColorFor(seedPrimary)
  }
  val containerChroma = min(chroma * 0.35, 24.0)
  val primaryContainer = labColor(if (dark) 30.0 else 90.0, containerChroma, hue)
  val onPrimaryContainer = labColor(if (dark) 90.0 else 20.0, min(chroma * 0.2, 14.0), hue)
  val secondary = labColor(if (dark) 80.0 else 40.0, min(chroma * 0.4, 28.0), hue)
  val onSecondary = onColorFor(secondary)
  val secondaryContainer = labColor(if (dark) 30.0 else 90.0, min(chroma * 0.22, 18.0), hue)
  val onSecondaryContainer = labColor(if (dark) 90.0 else 20.0, min(chroma * 0.1, 8.0), hue)
  val tertiaryHue = if (monochrome) 0.0 else (hue + 60.0) % 360.0
  val tertiary = labColor(if (dark) 80.0 else 40.0, min(chroma * 0.65, 42.0), tertiaryHue)
  val onTertiary = onColorFor(tertiary)
  val tertiaryContainer = labColor(if (dark) 30.0 else 90.0, min(chroma * 0.35, 22.0), tertiaryHue)
  val onTertiaryContainer = labColor(if (dark) 90.0 else 20.0, min(chroma * 0.15, 10.0), tertiaryHue)
  val page = if (blackMode) Color.Black else neutral(if (dark) 6.0 else 94.0)
  val card = neutral(if (blackMode) 9.0 else if (dark) 15.0 else 98.0)
  val surfaceBright = neutral(if (blackMode) 15.0 else if (dark) 21.0 else 98.0)
  val surfaceContainerLowest = if (blackMode) Color.Black else neutral(if (dark) 3.0 else 100.0)
  val surfaceContainerLow = neutral(if (blackMode) 5.0 else if (dark) 10.0 else 96.0)
  val surfaceContainer = neutral(if (blackMode) 9.0 else if (dark) 15.0 else 94.0)
  val surfaceContainerHigh = neutral(if (blackMode) 15.0 else if (dark) 21.0 else 92.0)
  val surfaceContainerHighest = neutral(if (blackMode) 21.0 else if (dark) 27.0 else 90.0)
  val inset = neutral(if (blackMode) 21.0 else if (dark) 27.0 else 90.0)
  val onSurface = text(if (dark) 92.0 else 12.0)
  val onSurfaceVariant = text(if (dark) 72.0 else 45.0)
  val outline = neutral(if (dark) 58.0 else 60.0)
  val outlineVariant = neutral(if (dark) 32.0 else 82.0)
  val inverseSurface = neutral(if (dark) 92.0 else 20.0)
  val inverseOnSurface = neutral(if (dark) 20.0 else 94.0)
  val inversePrimary = if (dark) {
    labColor(if (monochrome) 20.0 else 45.0, min(chroma * 0.6, 55.0), hue)
  } else {
    labColor(if (monochrome) 90.0 else 80.0, min(chroma * 0.65, 55.0), hue)
  }

  val error = if (dark) Color(0xFFF2B8B5) else Color(0xFFB3261E)
  val onError = if (dark) Color(0xFF601410) else Color(0xFFFFFFFF)
  val errorContainer = if (dark) Color(0xFF8C1D18) else Color(0xFFFFDAD6)
  val onErrorContainer = if (dark) Color(0xFFFFDAD6) else Color(0xFF410002)

  val base = if (dark) darkColorScheme() else lightColorScheme()
  return base.copy(
      primary = seedPrimary,
      onPrimary = onSeedPrimary,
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
      background = page,
      onBackground = onSurface,
      surface = card,
      onSurface = onSurface,
      surfaceVariant = inset,
      onSurfaceVariant = onSurfaceVariant,
      surfaceTint = seedPrimary,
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
      surfaceDim = neutral(if (dark) 6.0 else 90.0),
      surfaceContainer = surfaceContainer,
      surfaceContainerHigh = surfaceContainerHigh,
      surfaceContainerHighest = surfaceContainerHighest,
      surfaceContainerLow = surfaceContainerLow,
      surfaceContainerLowest = surfaceContainerLowest,
  )
}
