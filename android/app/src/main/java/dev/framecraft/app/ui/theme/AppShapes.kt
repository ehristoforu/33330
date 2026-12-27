package dev.framecraft.app.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

class SuperellipseShape(
    private val corner: Dp,
    private val exponent: Float = 4f,
) : Shape {
  override fun createOutline(
      size: Size,
      layoutDirection: LayoutDirection,
      density: Density,
  ): Outline {
    val radius = with(density) { corner.toPx() }
    return superellipseOutline(size, radius, exponent)
  }
}

class SuperellipseCornerShape(
    private val corner: Dp,
    private val exponent: Float = 4f,
) : CornerBasedShape(
    CornerSize(corner),
    CornerSize(corner),
    CornerSize(corner),
    CornerSize(corner),
) {
  override fun createOutline(
      size: Size,
      topStart: Float,
      topEnd: Float,
      bottomEnd: Float,
      bottomStart: Float,
      layoutDirection: LayoutDirection,
  ): Outline {
    val radius = minOf(topStart, topEnd, bottomEnd, bottomStart)
    return superellipseOutline(size, radius, exponent)
  }

  override fun copy(
      topStart: CornerSize,
      topEnd: CornerSize,
      bottomEnd: CornerSize,
      bottomStart: CornerSize,
  ): CornerBasedShape = SuperellipseCornerShape(corner, exponent)
}

private fun superellipseOutline(size: Size, rawRadius: Float, exponent: Float): Outline {
  val limit = min(size.width, size.height) / 2f
  val radius = rawRadius.coerceIn(0f, limit)
  if (radius <= 0f) return Outline.Rectangle(Rect(Offset.Zero, size))
  val path = Path()
  if (radius >= limit) {
    path.addRoundRect(
        RoundRect(Rect(Offset.Zero, size), CornerRadius(limit, limit)),
    )
    return Outline.Generic(path)
  }
  val width = size.width
  val height = size.height
  val power = (2f / exponent).toDouble()
  val steps = 10
  fun arc(cx: Float, cy: Float, startDeg: Double) {
    for (i in 1..steps) {
      val angle = Math.toRadians(startDeg + 90.0 * i / steps)
      val offsetX = (radius * signedPow(cos(angle), power)).toFloat()
      val offsetY = (radius * signedPow(sin(angle), power)).toFloat()
      path.lineTo(cx + offsetX, cy + offsetY)
    }
  }
  path.moveTo(radius, 0f)
  path.lineTo(width - radius, 0f)
  arc(width - radius, radius, -90.0)
  path.lineTo(width, height - radius)
  arc(width - radius, height - radius, 0.0)
  path.lineTo(radius, height)
  arc(radius, height - radius, 90.0)
  path.lineTo(0f, radius)
  arc(radius, radius, 180.0)
  path.close()
  return Outline.Generic(path)
}

private fun signedPow(value: Double, power: Double): Double =
    sign(value) * abs(value).pow(power)

object AppShapes {
  val xs: Shape = SuperellipseShape(4.dp)
  val sm: Shape = SuperellipseShape(8.dp)
  val md: Shape = SuperellipseShape(16.dp)
  val lg: Shape = SuperellipseShape(20.dp)
  val xl: Shape = SuperellipseShape(24.dp)
  val xxl: Shape = SuperellipseShape(28.dp)
  val listGroup: Shape = SuperellipseShape(26.dp)
  val card: Shape = SuperellipseShape(32.dp)
  val alert: Shape = SuperellipseShape(34.dp)
  val full: Shape = SuperellipseShape(1000.dp)

  fun all(corner: Dp): Shape = SuperellipseShape(corner)
}

object AppMotion {
  const val MID_MS = 200
  const val COMMON_MS = 300
  val emphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
  val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
  val easeOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
}

object AppSurfaces {
  @Composable
  fun page(): Color = MaterialTheme.colorScheme.let { scheme ->
    if (scheme.isDarkScheme()) scheme.surface else scheme.surfaceContainer
  }

  @Composable
  fun card(): Color = MaterialTheme.colorScheme.let { scheme ->
    if (scheme.isDarkScheme()) scheme.surfaceContainer else scheme.surfaceBright
  }

  @Composable
  fun block(): Color = MaterialTheme.colorScheme.let { scheme ->
    if (scheme.isDarkScheme()) scheme.surfaceContainerHigh else scheme.surfaceContainer
  }

  @Composable
  fun inset(): Color = MaterialTheme.colorScheme.surfaceContainerHighest

  @Composable
  fun floating(): Color = MaterialTheme.colorScheme.let { scheme ->
    if (scheme.isDarkScheme()) scheme.surfaceContainerHigh else scheme.surfaceBright
  }

  @Composable
  fun floatingNext(): Color = MaterialTheme.colorScheme.let { scheme ->
    if (scheme.isDarkScheme()) scheme.surfaceContainerHighest else scheme.surfaceContainer
  }

  @Composable
  fun floatingIndicator(): Color = floatingNext()
}

private fun ColorScheme.isDarkScheme(): Boolean = background.luminance() < 0.5f
