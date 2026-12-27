package dev.framecraft.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.framecraft.app.ui.LocalHaptics
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.AppSurfaces
import dev.framecraft.app.ui.theme.FrameCraftColors

data class NavItem(
    val id: Int,
    val label: String,
    val icon: ImageVector,
)

private val indicatorEasing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)

@Composable
fun ProxyNavigationBar(
    navItems: List<NavItem>,
    selectedTab: Int,
    dragTargetIndex: Int,
    dragProgress: Float,
    unreadErrors: Int,
    tunnelRunning: Boolean,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onHaptic: () -> Unit = {},
) {
    if (navItems.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    val selectedIndex = navItems.indexOfFirst { it.id == selectedTab }.coerceAtLeast(0)
    val indicatorColor = AppSurfaces.floatingNext()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.sp,
    )
    Surface(
        color = AppSurfaces.floating(),
        contentColor = colors.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                .height(80.dp),
        ) {
            navItems.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val interaction = remember { MutableInteractionSource() }
                val indicator by animateFloatAsState(
                    targetValue = if (selected) 1f else 0f,
                    animationSpec = tween(500, easing = indicatorEasing),
                    label = "nav_indicator",
                )
                val iconTint by animateColorAsState(
                    targetValue = if (selected) colors.primary else colors.onSurfaceVariant,
                    animationSpec = tween(200, easing = indicatorEasing),
                    label = "nav_icon_tint",
                )
                val labelTint by animateColorAsState(
                    targetValue = if (selected) colors.onSurface else colors.onSurfaceVariant,
                    animationSpec = tween(200, easing = indicatorEasing),
                    label = "nav_label_tint",
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Tab,
                        ) {
                            haptics?.tick()
                            onTabSelected(index)
                        },
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier.size(width = 64.dp, height = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    alpha = indicator
                                    scaleX = indicator
                                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                                }
                                .background(indicatorColor, AppShapes.full),
                        )
                        Box {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = item.label,
                                tint = iconTint,
                                modifier = Modifier.size(24.dp),
                            )
                            if (item.id == 4 && unreadErrors > 0) {
                                Badge(
                                    containerColor = if (tunnelRunning) colors.primary else FrameCraftColors.warning,
                                    contentColor = colors.onPrimary,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 8.dp, y = (-4).dp),
                                ) {
                                    Text("$unreadErrors", style = labelStyle.copy(fontSize = 9.sp))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = item.label,
                        style = labelStyle,
                        color = labelTint,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
