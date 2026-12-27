package dev.framecraft.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal data class LabColor(val l: Double, val chroma: Double, val hue: Double)

internal fun Color.toLab(): LabColor {
  val r = srgbToLinear(red.toDouble())
  val g = srgbToLinear(green.toDouble())
  val b = srgbToLinear(blue.toDouble())
  val x = (0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047
  val y = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b
  val z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883
  val fx = labPivot(x)
  val fy = labPivot(y)
  val fz = labPivot(z)
  val l = 116.0 * fy - 16.0
  val a = 500.0 * (fx - fy)
  val bAxis = 200.0 * (fy - fz)
  return LabColor(l.coerceIn(0.0, 100.0), sqrt(a * a + bAxis * bAxis), Math.toDegrees(atan2(bAxis, a)))
}

internal fun labColor(l: Double, chroma: Double, hueDeg: Double): Color {
  val lightness = l.coerceIn(0.0, 100.0)
  var c = chroma.coerceAtLeast(0.0)
  repeat(24) {
    val linear = labToLinear(lightness, c, hueDeg)
    if (linear.all { it in -0.002..1.002 }) return colorFromLinear(linear)
    c *= 0.86
  }
  return colorFromLinear(labToLinear(lightness, 0.0, hueDeg))
}

internal fun onColorFor(background: Color, darkInk: Color = Color(0xFF141416)): Color {
  val white = 1.05 / (background.luminance() + 0.05)
  val dark = (background.luminance() + 0.05) / (darkInk.luminance() + 0.05)
  return if (white >= dark) Color.White else darkInk
}

private fun srgbToLinear(channel: Double): Double =
    if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

private fun linearToSrgb(channel: Double): Double {
  val v = channel.coerceIn(0.0, 1.0)
  return if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1.0 / 2.4) - 0.055
}

private fun labPivot(t: Double): Double =
    if (t > 216.0 / 24389.0) Math.cbrt(t) else (t * 24389.0 / 27.0 + 16.0) / 116.0

private fun inversePivot(t: Double): Double {
  val t3 = t * t * t
  return if (t3 > 216.0 / 24389.0) t3 else (116.0 * t - 16.0) * 27.0 / 24389.0
}

private fun labToLinear(l: Double, chroma: Double, hueDeg: Double): DoubleArray {
  val rad = Math.toRadians(hueDeg)
  val a = chroma * cos(rad)
  val b = chroma * sin(rad)
  val fy = (l + 16.0) / 116.0
  val fx = fy + a / 500.0
  val fz = fy - b / 200.0
  val x = 0.95047 * inversePivot(fx)
  val y = inversePivot(fy)
  val z = 1.08883 * inversePivot(fz)
  return doubleArrayOf(
      3.2404542 * x - 1.5371385 * y - 0.4985314 * z,
      -0.9692660 * x + 1.8760108 * y + 0.0415560 * z,
      0.0556434 * x - 0.2040259 * y + 1.0572252 * z,
  )
}

private fun colorFromLinear(linear: DoubleArray): Color = Color(
    red = linearToSrgb(linear[0]).toFloat(),
    green = linearToSrgb(linear[1]).toFloat(),
    blue = linearToSrgb(linear[2]).toFloat(),
    alpha = 1f,
)
