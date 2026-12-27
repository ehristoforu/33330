package dev.framecraft.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.theme.AppMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.97f,
    sparkleColor: Color? = null,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 700f),
        label = "press_scale",
    )
    val tint = sparkleColor ?: LocalContentColor.current
    val sparkle = remember { Animatable(1f) }
    val seed = remember { intArrayOf(0) }
    LaunchedEffect(pressed, enabled) {
        if (pressed && enabled) {
            seed[0]++
            sparkle.snapTo(0f)
            sparkle.animateTo(1f, tween(520, easing = LinearEasing))
        }
    }
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.drawWithContent {
        drawContent()
        drawSparkle(sparkle.value, seed[0], tint)
    }
}

@Composable
fun Modifier.pressResponse(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    sparkleColor: Color? = null,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val dim by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.86f else 1f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 600f),
        label = "press_dim",
    )
    val tint = sparkleColor ?: LocalContentColor.current
    val sparkle = remember { Animatable(1f) }
    val seed = remember { intArrayOf(0) }
    LaunchedEffect(pressed, enabled) {
        if (pressed && enabled) {
            seed[0]++
            sparkle.snapTo(0f)
            sparkle.animateTo(1f, tween(520, easing = LinearEasing))
        }
    }
    return graphicsLayer {
        alpha = dim
    }.drawWithContent {
        drawContent()
        drawSparkle(sparkle.value, seed[0], tint)
    }
}

@Composable
fun Modifier.dialogEnter(initialScale: Float = 0.92f): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = 380f))
    }
    return graphicsLayer {
        val value = progress.value
        val currentScale = initialScale + (1f - initialScale) * value
        scaleX = currentScale
        scaleY = currentScale
        alpha = value.coerceIn(0f, 1f)
    }
}

@Composable
fun ExpandableSection(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = expandVertically(
            animationSpec = tween(AppMotion.COMMON_MS, easing = AppMotion.emphasizedDecelerate),
            expandFrom = Alignment.Top,
        ) + fadeIn(tween(AppMotion.MID_MS)),
        exit = shrinkVertically(
            animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
            shrinkTowards = Alignment.Top,
        ) + fadeOut(tween(160)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
        }
    }
}

@Composable
fun TabTransition(
    target: Int,
    modifier: Modifier = Modifier,
    content: @Composable (Int) -> Unit,
) {
    AnimatedContent(
        targetState = target,
        modifier = modifier,
        transitionSpec = {
            val overlay = targetState == -1 || initialState == -1
            if (overlay) {
                fadeIn(tween(AppMotion.COMMON_MS, easing = AppMotion.standard)) togetherWith
                    fadeOut(tween(AppMotion.MID_MS, easing = AppMotion.standard))
            } else {
                val forward = targetState > initialState
                val enterShift = slideInHorizontally(
                    animationSpec = tween(AppMotion.COMMON_MS, easing = AppMotion.standard),
                ) { width -> if (forward) width else -width }
                val exitShift = slideOutHorizontally(
                    animationSpec = tween(AppMotion.COMMON_MS, easing = AppMotion.standard),
                ) { width -> if (forward) -width else width }
                enterShift togetherWith exitShift
            }
        },
        label = "tab_transition",
    ) { tab ->
        content(tab)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSparkle(
    progress: Float,
    current: Int,
    tint: Color,
) {
    if (progress >= 1f || tint.alpha <= 0f) return
    val envelope = (progress / 0.12f).coerceIn(0f, 1f) * (1f - progress)
    val eased = 1f - (1f - progress) * (1f - progress)
    val extent = size.minDimension * 0.72f + 6.dp.toPx()
    val origin = center
    repeat(8) { index ->
        val angle = ((index * 45f + current * 37f) % 360f) * (PI / 180.0)
        val reach = 0.48f + ((index * 29 + current * 17) % 52) / 100f
        val radius = extent * reach * eased
        val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat() * 0.78f)
        val dot = (1.5.dp.toPx() + (index % 3) * 0.5.dp.toPx()) * (1f - progress * 0.4f)
        val color = tint.copy(alpha = (tint.alpha * envelope * 0.9f).coerceIn(0f, 1f))
        val position = origin + direction * radius
        drawCircle(color = color, radius = dot, center = position)
        if (index % 3 == 0) {
            drawLine(
                color = color.copy(alpha = color.alpha * 0.6f),
                start = position + direction * dot,
                end = position + direction * (dot * 2.6f),
                strokeWidth = dot * 0.75f,
                cap = StrokeCap.Round,
            )
        }
    }
}
