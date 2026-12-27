package dev.framecraft.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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
                    animationSpec = tween(AppMotion.COMMON_MS, easing = AppMotion.emphasizedDecelerate),
                ) { width -> if (forward) width / 6 else -width / 6 }
                val exitShift = slideOutHorizontally(
                    animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
                ) { width -> if (forward) -width / 8 else width / 8 }
                (enterShift + fadeIn(tween(AppMotion.MID_MS))) togetherWith
                    (exitShift + fadeOut(tween(160)))
            }
        },
        label = "tab_transition",
    ) { tab ->
        content(tab)
    }
}
