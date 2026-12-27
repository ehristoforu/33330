package dev.framecraft.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.framecraft.app.ui.theme.AppMotion
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.AppSurfaces
import dev.framecraft.app.ui.theme.FrameCraftColors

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
    val tgDot = when {
        tgBusy -> MaterialTheme.colorScheme.primary
        tgRunning -> FrameCraftColors.connected
        else -> null
    }
    Surface(
        shape = AppShapes.all(20.dp),
        color = AppSurfaces.block(),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ModeSegment("Base", mode == "base", enabled, Modifier.weight(1f)) {
                if (enabled) onChange("base")
            }
            ModeSegment("Tor", mode == "tor", enabled, Modifier.weight(1f)) {
                if (enabled) onChange("tor")
            }
            ModeSegment("DNS", mode == "dns", enabled, Modifier.weight(1f)) {
                if (enabled) onChange("dns")
            }
            ModeSegment("Turn", mode != "tor" && mode != "base" && mode != "dns", enabled, Modifier.weight(1f)) {
                if (enabled) onChange("tunnel")
            }
            ModeSegment("TG", tgOpen, true, Modifier.weight(1f), dotColor = tgDot, onClick = onTgClick)
        }
    }
}

@Composable
private fun ModeSegment(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    dotColor: Color? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (selected) colors.primary else Color.Transparent,
        animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
        label = "mode_seg_bg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) colors.onPrimary else colors.onSurface,
        animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
        label = "mode_seg_fg",
    )
    Surface(
        shape = AppShapes.md,
        color = bg,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .height(40.dp)
            .pressResponse(interaction, enabled, sparkleColor = fg)
            .clip(AppShapes.md)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
            ) { onClick() },
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    letterSpacing = 0.sp,
                ),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (enabled) fg else fg.copy(alpha = 0.45f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }
    }
}
