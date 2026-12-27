package dev.framecraft.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.theme.AppMotion

@Composable
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.97f,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 700f),
        label = "press_scale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
fun Modifier.pressResponse(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val dim by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.88f else 1f,
        animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
        label = "press_dim",
    )
    return graphicsLayer {
        alpha = dim
    }
}

@Composable
fun Modifier.dialogEnter(initialScale: Float = 0.94f): Modifier {
    val value = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        value.animateTo(1f, tween(220, easing = AppMotion.standard))
    }
    return graphicsLayer {
        val progress = value.value
        val currentScale = initialScale + (1f - initialScale) * progress
        scaleX = currentScale
        scaleY = currentScale
        alpha = progress.coerceIn(0f, 1f)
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
                fadeIn(tween(AppMotion.MID_MS, easing = AppMotion.standard)) togetherWith
                    fadeOut(tween(AppMotion.MID_MS, easing = AppMotion.standard))
            } else {
                val forward = targetState > initialState
                val slideSpec = tween<IntOffset>(AppMotion.COMMON_MS, easing = AppMotion.easeOut)
                val fadeSpec = tween<Float>(AppMotion.COMMON_MS, easing = AppMotion.easeOut)
                val enter = slideInHorizontally(slideSpec) { width -> if (forward) width else -width } +
                    fadeIn(fadeSpec)
                val exit = slideOutHorizontally(slideSpec) { width -> if (forward) -width else width } +
                    fadeOut(fadeSpec)
                enter togetherWith exit
            }
        },
        label = "tab_transition",
    ) { tab ->
        content(tab)
    }
}
