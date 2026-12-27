package dev.framecraft.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

private fun Context.findActivity(): Activity? {
  var ctx: Context? = this
  while (ctx is ContextWrapper) {
    if (ctx is Activity) return ctx
    ctx = ctx.baseContext
  }
  return null
}

val FrameCraftShapes = Shapes(
    extraSmall = SuperellipseCornerShape(16.dp),
    small = SuperellipseCornerShape(16.dp),
    medium = SuperellipseCornerShape(20.dp),
    large = SuperellipseCornerShape(24.dp),
    extraLarge = SuperellipseCornerShape(34.dp),
)

private fun textStyle(size: Int, leading: Int, weight: FontWeight) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = leading.sp,
    letterSpacing = 0.sp,
)

val FrameCraftTypography = Typography(
    displayLarge = textStyle(40, 44, FontWeight.Bold),
    displayMedium = textStyle(34, 41, FontWeight.Bold),
    displaySmall = textStyle(28, 34, FontWeight.Bold),
    headlineLarge = textStyle(24, 30, FontWeight.SemiBold),
    headlineMedium = textStyle(20, 25, FontWeight.SemiBold),
    headlineSmall = textStyle(17, 22, FontWeight.SemiBold),
    titleLarge = textStyle(20, 25, FontWeight.SemiBold),
    titleMedium = textStyle(15, 20, FontWeight.SemiBold),
    titleSmall = textStyle(15, 20, FontWeight.SemiBold),
    bodyLarge = textStyle(16, 21, FontWeight.Normal),
    bodyMedium = textStyle(15, 20, FontWeight.Normal),
    bodySmall = textStyle(13, 18, FontWeight.Normal),
    labelLarge = textStyle(14, 18, FontWeight.Medium),
    labelMedium = textStyle(12, 16, FontWeight.Medium),
    labelSmall = textStyle(11, 13, FontWeight.Medium),
)

object FrameCraftColors {
    val connected = Color(0xFF34C759)
    val warning = Color(0xFFFF8D28)
    val terminalBg = Color(0xFF151517)
    val terminalBgDark = Color(0xFF08090A)
    val terminalText = Color(0xFFF2F2F5)
    val terminalGreen = Color(0xFF7AD98A)
    val terminalBlue = Color(0xFF9CC4FF)
    val terminalRed = Color(0xFFFF8A8A)
}

@Composable
fun FrameCraftTheme(
    themeMode: String = "dark",
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        "light" -> false
        "system" -> isSystemInDarkTheme()
        else -> true
    }
    val colorScheme = remember(darkTheme) {
        frameCraftColorScheme(
            seedColor = Color(FrameCraftPalette.DEFAULT_COLOR.toInt()),
            dark = darkTheme,
            colorStyle = "monochrome",
            pureBlack = false,
        )
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.Transparent.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.Transparent.toArgb()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = true
                window.isStatusBarContrastEnforced = false
            }
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = FrameCraftTypography,
        shapes = FrameCraftShapes,
    ) {
        CompositionLocalProvider(LocalContentColor provides colorScheme.onSurface) {
            content()
        }
    }
}
