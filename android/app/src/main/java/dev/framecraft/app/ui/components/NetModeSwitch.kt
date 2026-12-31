package dev.framecraft.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.framecraft.app.ui.LocalHaptics
import dev.framecraft.app.ui.theme.AppMotion
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.AppSurfaces
import dev.framecraft.app.ui.theme.FrameCraftColors

private const val MODE_BASE = 0
private const val MODE_RAY = 1
private const val MODE_TOR = 2
private const val MODE_DNS = 3
private const val MODE_TURN = 4

@Composable
fun NetModeSwitch(
    mode: String,
    enabled: Boolean = true,
    tgOpen: Boolean = false,
    tgRunning: Boolean = false,
    tgBusy: Boolean = false,
    onChange: (String) -> Unit,
    onTgClick: () -> Unit = {},
) {
    val haptics = LocalHaptics.current
    val modeIndex = when (mode) {
        "base" -> MODE_BASE
        "ray", "xray" -> MODE_RAY
        "tor" -> MODE_TOR
        "dns" -> MODE_DNS
        else -> MODE_TURN
    }
    val options = listOf("Base", "Ray", "Tor", "DNS", "Turn")
    val buttons = listOf("base", "ray", "tor", "dns", "tunnel")
    val tgDot = when {
        tgBusy -> if (tgOpen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary
        tgRunning -> FrameCraftColors.connected
        else -> null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = AppShapes.full,
            color = AppSurfaces.block(),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            ) {
                val segment = maxWidth / options.size
                val thumbOffset by animateDpAsState(
                    targetValue = segment * modeIndex,
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
                    label = "mode_thumb",
                )
                val thumbAlpha by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (tgOpen) 0f else 1f,
                    animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
                    label = "mode_thumb_alpha",
                )
                Box(
                    modifier = Modifier
                        .offset(x = thumbOffset)
                        .width(segment)
                        .fillMaxHeight()
                        .alpha(thumbAlpha)
                        .shadow(
                            elevation = 2.dp,
                            shape = AppShapes.full,
                            clip = false,
                            ambientColor = Color.Black.copy(alpha = 0.05f),
                            spotColor = Color.Black.copy(alpha = 0.06f),
                        )
                        .clip(AppShapes.full)
                        .background(MaterialTheme.colorScheme.primary),
                )
                Row(modifier = Modifier.fillMaxSize()) {
                    options.forEachIndexed { index, label ->
                        val selected = !tgOpen && index == modeIndex
                        val interaction = remember { MutableInteractionSource() }
                        val fg by animateColorAsState(
                            targetValue = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
                            label = "mode_fg",
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .pressResponse(interaction, enabled)
                                .clip(AppShapes.full)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    enabled = enabled,
                                ) {
                                    haptics?.tick()
                                    if (enabled) onChange(buttons[index])
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    letterSpacing = 0.sp,
                                ),
                                fontWeight = FontWeight.Medium,
                                color = if (enabled) fg else fg.copy(alpha = 0.4f),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip,
                            )
                        }
                    }
                }
            }
        }
        Surface(
            shape = AppShapes.full,
            color = AppSurfaces.block(),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = Modifier.width(72.dp).fillMaxHeight(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            ) {
                val interaction = remember { MutableInteractionSource() }
                val tgScale by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (tgOpen) 1f else 0.86f,
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
                    label = "tg_thumb_scale",
                )
                val tgAlpha by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (tgOpen) 1f else 0f,
                    animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
                    label = "tg_thumb_alpha",
                )
                val fg by animateColorAsState(
                    targetValue = if (tgOpen) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
                    label = "tg_fg",
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(tgAlpha)
                        .graphicsLayer {
                            scaleX = tgScale
                            scaleY = tgScale
                        }
                        .shadow(
                            elevation = 2.dp,
                            shape = AppShapes.full,
                            clip = false,
                            ambientColor = Color.Black.copy(alpha = 0.05f),
                            spotColor = Color.Black.copy(alpha = 0.06f),
                        )
                        .clip(AppShapes.full)
                        .background(MaterialTheme.colorScheme.primary),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pressResponse(interaction, true)
                        .clip(AppShapes.full)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                        ) {
                            haptics?.tick()
                            onTgClick()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "TG",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 15.sp,
                                lineHeight = 20.sp,
                                letterSpacing = 0.sp,
                            ),
                            fontWeight = FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                            softWrap = false,
                        )
                        if (tgDot != null) {
                            Box(
                                modifier = Modifier
                                    .padding(start = 4.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(tgDot),
                            )
                        }
                    }
                }
            }
        }
    }
}
