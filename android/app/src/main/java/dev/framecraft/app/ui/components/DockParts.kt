package dev.framecraft.app.ui.components

import androidx.compose.ui.graphics.vector.ImageVector

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.framecraft.app.ui.theme.FrameCraftColors
import kotlin.math.abs
import kotlin.math.exp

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
    selectedIndex: Int,
    labelWidths: List<Float>,
    labelStyle: TextStyle,
    selectedColor: Color,
    otherColor: Color,
    unreadErrors: Int,
    tunnelRunning: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.padding(horizontal = layout.inset.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        navItems.forEachIndexed { index, item ->
            val selected = index == selectedIndex
            val cell = layout.cells.getOrElse(index) { 0f }
            val room = (cell - 4f).coerceAtLeast(1f)
            val labelScale = (room / labelWidths.getOrElse(index) { room }).coerceIn(0.9f, 1f)
            val tint = if (selected) selectedColor else otherColor
            Column(
                modifier = Modifier
                    .width(cell.dp)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.TopEnd) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = item.label,
                        tint = tint,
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
                    color = tint,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
