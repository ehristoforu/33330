package dev.framecraft.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.LocalHaptics
import dev.framecraft.app.ui.theme.AppMotion
import dev.framecraft.app.ui.theme.AppShapes

private val toggleEasing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val position by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(AppMotion.COMMON_MS, easing = toggleEasing),
        label = "switch_position",
    )
    val lift by animateFloatAsState(
        targetValue = if (pressed && enabled && onCheckedChange != null) 1f else 0f,
        animationSpec = tween(150, easing = AppMotion.standard),
        label = "switch_lift",
    )
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surfaceContainerHighest.copy(alpha = 0.6f)
            checked -> colors.primary
            else -> colors.surfaceContainerHighest
        },
        animationSpec = tween(AppMotion.COMMON_MS, easing = AppMotion.standard),
        label = "switch_track",
    )
    val baseThumb = when {
        !enabled -> colors.onSurface.copy(alpha = 0.32f)
        checked -> colors.onPrimary
        else -> colors.outline
    }
    val thumbColor = lerp(baseThumb, Color.White, lift)
    Box(
        modifier = modifier
            .size(width = 52.dp, height = 32.dp)
            .clip(AppShapes.full)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled && onCheckedChange != null,
                role = Role.Switch,
            ) {
                haptics?.toggle()
                onCheckedChange?.invoke(!checked)
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(trackColor, AppShapes.full),
        )
        Box(
            modifier = Modifier
                .size(24.dp)
                .graphicsLayer {
                    translationX = (4f + position * 20f).dp.toPx()
                    val stretchX = 1f + 0.16f * lift
                    val stretchY = 1f - 0.05f * lift
                    scaleX = stretchX
                    scaleY = stretchY
                }
                .clip(CircleShape)
                .background(thumbColor, CircleShape),
        )
    }
}
