package dev.framecraft.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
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
private const val MODE_TOR = 1
private const val MODE_DNS = 2
private const val MODE_TURN = 3
private const val MODE_TG = 4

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
        "tor" -> MODE_TOR
        "dns" -> MODE_DNS
        else -> MODE_TURN
    }
    val selectedIndex = if (tgOpen) MODE_TG else modeIndex
    val tgDot = when {
        tgBusy -> MaterialTheme.colorScheme.primary
        tgRunning -> FrameCraftColors.connected
        else -> null
    }
    val options = listOf("Base", "Tor", "DNS", "Turn", "TG")
    val enabledOptions = listOf(enabled, enabled, enabled, enabled, true)
    Surface(
        shape = AppShapes.full,
        color = AppSurfaces.block(),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth().height(44.dp),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
        ) {
            val segment = maxWidth / options.size
            val thumbOffset by animateDpAsState(
                targetValue = segment * selectedIndex,
                animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
                label = "mode_thumb",
            )
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .width(segment)
                    .fillMaxHeight()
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
                    val selected = index == selectedIndex
                    val optionEnabled = enabledOptions[index]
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
                            .pressResponse(interaction, optionEnabled)
                            .clip(AppShapes.full)
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                enabled = optionEnabled,
                            ) {
                                haptics?.tick()
                                when (index) {
                                    MODE_BASE -> if (optionEnabled) onChange("base")
                                    MODE_TOR -> if (optionEnabled) onChange("tor")
                                    MODE_DNS -> if (optionEnabled) onChange("dns")
                                    MODE_TURN -> if (optionEnabled) onChange("tunnel")
                                    MODE_TG -> onTgClick()
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 15.sp,
                                    lineHeight = 20.sp,
                                    letterSpacing = 0.sp,
                                ),
                                fontWeight = FontWeight.Medium,
                                color = if (optionEnabled) fg else fg.copy(alpha = 0.4f),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip,
                            )
                            if (index == MODE_TG && tgDot != null) {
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
}
