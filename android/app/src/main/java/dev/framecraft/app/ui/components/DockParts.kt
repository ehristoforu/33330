package dev.framecraft.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.AppSurfaces
import dev.framecraft.app.ui.theme.FrameCraftColors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

internal fun rubberBand(overshoot: Float, limit: Float): Float {
    val pull = 1f - 1f / (abs(overshoot) * 0.55f / limit + 1f)
    return limit * pull * (if (overshoot >= 0f) 1f else -1f)
}

internal fun saturate(value: Float): Float = 1f - 2f / (exp(2f * value) + 1f)

data class NavItem(
    val id: Int,
    val label: String,
    val icon: ImageVector,
)

@Composable
internal fun DockRow(
    navItems: List<NavItem>,
    layout: DockLayout,
    labelWidths: List<Float>,
    labelStyle: TextStyle,
    color: Color,
    unreadErrors: Int,
    tunnelRunning: Boolean,
    modifier: Modifier = Modifier,
    itemScale: Float = 1f,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.padding(horizontal = layout.inset.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        navItems.forEachIndexed { index, item ->
            val cell = layout.cells.getOrElse(index) { 0f }
            val room = (cell - 4f).coerceAtLeast(1f)
            val labelScale = (room / labelWidths.getOrElse(index) { room }).coerceIn(0.9f, 1f)
            Column(
                modifier = Modifier
                    .width(cell.dp)
                    .fillMaxHeight()
                    .graphicsLayer {
                        scaleX = itemScale
                        scaleY = itemScale
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    },
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.TopEnd) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = item.label,
                        tint = color,
                        modifier = Modifier.size(28.dp),
                    )
                    if (item.id == 4 && unreadErrors > 0) {
                        Badge(
                            containerColor = if (tunnelRunning) colors.primary else FrameCraftColors.warning,
                            contentColor = colors.onPrimary,
                            modifier = Modifier.offset(x = 10.dp, y = (-6).dp),
                        ) {
                            Text("$unreadErrors", style = labelStyle.copy(fontSize = 9.sp))
                        }
                    }
                }
                Spacer(Modifier.height(1.dp))
                Text(
                    text = item.label,
                    style = labelStyle.copy(fontSize = (DOCK_LABEL_SIZE * labelScale).sp),
                    color = color,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun DockBar(
    navItems: List<NavItem>,
    layout: DockLayout,
    labelWidths: List<Float>,
    labelStyle: TextStyle,
    lensRect: DockLensRect,
    lensColor: Color,
    dark: Boolean,
    barScaleX: Float,
    barScaleY: Float,
    barTranslationX: Float,
    itemScale: Float,
    unreadErrors: Int,
    tunnelRunning: Boolean,
    pointerModifier: Modifier,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = barScaleX
                scaleY = barScaleY
                translationX = barTranslationX.dp.toPx()
            }
            .shadow(
                elevation = if (dark) 16.dp else 10.dp,
                shape = AppShapes.full,
                clip = false,
                ambientColor = Color.Black.copy(alpha = if (dark) 0.18f else 0.05f),
                spotColor = Color.Black.copy(alpha = if (dark) 0.24f else 0.11f),
            ),
    ) {
        Surface(
            shape = AppShapes.full,
            color = AppSurfaces.floating(),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = Modifier.matchParentSize(),
        ) {}
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(DOCK_BAR_PADDING.dp),
        ) {
            DockRow(
                navItems = navItems,
                layout = layout,
                labelWidths = labelWidths,
                labelStyle = labelStyle,
                color = colors.onSurfaceVariant,
                unreadErrors = unreadErrors,
                tunnelRunning = tunnelRunning,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .offset(x = lensRect.left.dp, y = lensRect.top.dp)
                    .width(max(lensRect.width, 1f).dp)
                    .height(max(lensRect.height, 1f).dp)
                    .clip(AppShapes.full)
                    .drawBehind { drawRect(lensColor) },
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val outer = this
                        val left = lensRect.left.dp.toPx()
                        val top = lensRect.top.dp.toPx()
                        val w = max(lensRect.width, 1f).dp.toPx()
                        val h = max(lensRect.height, 1f).dp.toPx()
                        val radius = minOf(w, h) / 2f
                        val path = Path().apply {
                            addRoundRect(RoundRect(Rect(left, top, left + w, top + h), CornerRadius(radius, radius)))
                        }
                        clipPath(path) { outer.drawContent() }
                    },
            ) {
                DockRow(
                    navItems = navItems,
                    layout = layout,
                    labelWidths = labelWidths,
                    labelStyle = labelStyle,
                    color = colors.primary,
                    unreadErrors = unreadErrors,
                    tunnelRunning = tunnelRunning,
                    modifier = Modifier.fillMaxSize(),
                    itemScale = itemScale,
                )
            }
            Box(modifier = pointerModifier)
        }
    }
}
