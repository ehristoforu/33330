package dev.framecraft.app.ui.components

import android.annotation.SuppressLint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.AppSurfaces
import dev.framecraft.app.ui.theme.FrameCraftColors
import kotlin.math.abs
import kotlin.math.round

data class NavItem(
    val id: Int,
    val label: String,
    val icon: ImageVector,
)

@SuppressLint("UnusedBoxWithConstraintsScope")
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
) {
    val colors = MaterialTheme.colorScheme
    val selectedColor = colors.primary
    val unselectedColor = colors.onSurfaceVariant
    val shellColor = AppSurfaces.floating()
    val indicatorColor = AppSurfaces.floatingIndicator()
    val indicatorIndex = remember { Animatable(0f) }
    val selectedVisualIndex = navItems.indexOfFirst { it.id == selectedTab }.coerceAtLeast(0)
    val dragVisualIndex = indicatorIndex.value
    val isDark = colors.background.luminance() < 0.5f
    val gooFraction = (abs(dragVisualIndex - round(dragVisualIndex)) * 2f).coerceIn(0f, 1f)
    var pressedIndex by remember { mutableIntStateOf(-1) }
    val swell by animateFloatAsState(
        targetValue = if (pressedIndex >= 0) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 480f),
        label = "goo_swell",
    )

    LaunchedEffect(selectedVisualIndex, navItems) {
        if (dragTargetIndex !in navItems.indices) {
            indicatorIndex.animateTo(
                targetValue = selectedVisualIndex.toFloat(),
                animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
            )
        }
    }

    LaunchedEffect(selectedVisualIndex, dragTargetIndex, dragProgress, navItems) {
        if (dragTargetIndex in navItems.indices) {
            val target = selectedVisualIndex.toFloat() + (dragTargetIndex - selectedVisualIndex) * dragProgress
            indicatorIndex.snapTo(target)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        val trackPadding = 4.dp
        val itemWidth = (maxWidth - trackPadding * 2) / navItems.size.coerceAtLeast(1)
        val indicatorOffset = trackPadding + itemWidth * dragVisualIndex

        val sheenAlpha = if (isDark) 0.08f else 0.16f
        val rimAlpha = if (isDark) 0.24f else 0.55f
        Surface(
            shape = AppShapes.full,
            color = shellColor,
            tonalElevation = 0.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(
                1.dp,
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = rimAlpha),
                        Color.White.copy(alpha = rimAlpha * 0.15f),
                        Color.White.copy(alpha = rimAlpha * 0.5f),
                    ),
                ),
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .drawBehind {
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = sheenAlpha),
                                        Color.Transparent,
                                    ),
                                    startY = 0f,
                                    endY = size.height * 0.55f,
                                ),
                            )
                        },
                )
                Surface(
                    shape = AppShapes.full,
                    color = indicatorColor,
                    modifier = Modifier
                        .offset { IntOffset(x = indicatorOffset.roundToPx(), y = 0) }
                        .padding(vertical = 4.dp)
                        .width(itemWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            scaleX = 1f + 0.24f * gooFraction + 0.05f * swell
                            scaleY = 1f - 0.10f * gooFraction + 0.10f * swell
                        },
                ) {}

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = trackPadding, vertical = 6.dp),
                ) {
                    navItems.forEachIndexed { index, item ->
                        val interaction = remember(item.id) { MutableInteractionSource() }
                        val pressed by interaction.collectIsPressedAsState()
                        val emphasis = (1f - abs(index - dragVisualIndex)).coerceIn(0f, 1f)
                        val iconColor = lerp(unselectedColor, selectedColor, emphasis)
                        val droplet by animateFloatAsState(
                            targetValue = if (pressed) 1f else 0f,
                            animationSpec = spring(dampingRatio = 0.5f, stiffness = 520f),
                            label = "goo_droplet",
                        )
                        LaunchedEffect(pressed) {
                            if (pressed) {
                                pressedIndex = index
                            } else if (pressedIndex == index) {
                                pressedIndex = -1
                            }
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .pressScale(interaction, pressedScale = 0.94f, sparkleColor = iconColor)
                                .clip(AppShapes.full)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                ) { onTabSelected(index) },
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .graphicsLayer {
                                            val scale = 0.4f + 0.6f * droplet
                                            scaleX = scale
                                            scaleY = scale
                                            alpha = droplet.coerceIn(0f, 1f)
                                        }
                                        .clip(AppShapes.full)
                                        .background(colors.primary.copy(alpha = 0.18f)),
                                )
                                Box(contentAlignment = Alignment.TopEnd) {
                                    Icon(
                                        imageVector = item.icon,
                                        contentDescription = item.label,
                                        modifier = Modifier.size(20.dp),
                                        tint = iconColor,
                                    )
                                    if (item.id == 4 && unreadErrors > 0) {
                                        Badge(
                                            containerColor = if (tunnelRunning) colors.primary else FrameCraftColors.warning,
                                            contentColor = colors.onPrimary,
                                            modifier = Modifier.offset(x = 12.dp, y = (-8).dp),
                                        ) {
                                            Text("$unreadErrors")
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                fontWeight = if (emphasis > 0.55f) FontWeight.SemiBold else FontWeight.Medium,
                                color = iconColor.copy(alpha = if (emphasis > 0.4f) 1f else 0.6f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TabDragPreview(item: NavItem, progress: Float, modifier: Modifier = Modifier) {
    val fraction = progress.coerceIn(0f, 1f)
    Surface(
        shape = AppShapes.full,
        color = AppSurfaces.floating(),
        contentColor = MaterialTheme.colorScheme.primary,
        shadowElevation = 8.dp,
        modifier = modifier.graphicsLayer {
            val scale = 0.88f + 0.12f * fraction
            scaleX = scale
            scaleY = scale
            alpha = fraction
            translationY = (1f - fraction) * 14.dp.toPx()
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(item.icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(
                text = item.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}
