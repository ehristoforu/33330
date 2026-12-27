package dev.framecraft.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.AppSurfaces
import kotlin.math.abs
import kotlin.math.max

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
    val density = LocalDensity.current
    val selectedIndex = navItems.indexOfFirst { it.id == selectedTab }.coerceAtLeast(0)
    val labelWidths = remember(navItems) { navItems.map { it.label.length * 5.4f } }
    val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp().value }
    val bottomMargin = max(DOCK_EDGE_MARGIN, bottomInset)
    val restPosition = if (dragTargetIndex in navItems.indices) {
        selectedIndex + (dragTargetIndex - selectedIndex) * dragProgress.coerceIn(0f, 1f)
    } else {
        selectedIndex.toFloat()
    }
    val lens = remember { Animatable(selectedIndex.toFloat()) }
    val lensTravel = spring<Float>(dampingRatio = 0.68f, stiffness = 320f)
    var dragging by remember { mutableStateOf(false) }
    var releaseFrom by remember { mutableFloatStateOf(Float.NaN) }
    var releaseToken by remember { mutableIntStateOf(0) }
    var dragPosition by remember { mutableFloatStateOf(selectedIndex.toFloat()) }
    var pressedIndex by remember { mutableIntStateOf(-1) }
    var jellyTarget by remember { mutableFloatStateOf(0f) }
    val lift by animateFloatAsState(
        targetValue = if (pressedIndex >= 0) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 480f),
        label = "dock_lift",
    )
    val swell by animateFloatAsState(
        targetValue = if (pressedIndex >= 0) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 520f),
        label = "dock_swell",
    )
    val jelly by animateFloatAsState(
        targetValue = jellyTarget,
        animationSpec = spring(dampingRatio = 0.4f, stiffness = 100f),
        label = "dock_jelly",
    )
    LaunchedEffect(restPosition, releaseToken, navItems) {
        if (dragging) return@LaunchedEffect
        if (!releaseFrom.isNaN()) {
            lens.snapTo(releaseFrom)
            releaseFrom = Float.NaN
        }
        lens.animateTo(restPosition, lensTravel)
    }
    val latestLayout = remember { arrayOfNulls<DockLayout>(1) }
    val latestItems = rememberUpdatedState(navItems)
    val latestSelected = rememberUpdatedState(selectedIndex)
    val latestSelect = rememberUpdatedState(onTabSelected)
    val latestHaptic = rememberUpdatedState(onHaptic)
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = DOCK_LABEL_SIZE.sp,
        lineHeight = DOCK_LABEL_LEADING.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.sp,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(
                start = DOCK_EDGE_MARGIN.dp,
                end = DOCK_EDGE_MARGIN.dp,
                top = DOCK_SHADOW_ROOM.dp,
                bottom = bottomMargin.dp,
            ),
    ) {
        val span = (maxWidth.value - DOCK_BAR_PADDING * 2f).coerceAtLeast(1f)
        val layout = remember(navItems.size, labelWidths, span) { DockLayout.of(span, labelWidths) }
        latestLayout[0] = layout
        val position = if (dragging) dragPosition else lens.value
        val innerHeight = DOCK_BAR_HEIGHT - DOCK_BAR_PADDING * 2f
        val lensRect = layout.lensRect(position, jelly, innerHeight, lift.coerceIn(0f, 1f))
        val lensBase = AppSurfaces.floatingNext()
        val lensColor = lerp(lensBase, colors.onSurface, 0.08f * lift.coerceIn(0f, 1f))
        val lensCenterFraction = ((lensRect.left + lensRect.width / 2f) / span).coerceIn(0f, 1f)
        val litOther = lerp(colors.onSurfaceVariant, colors.onSurface, lift.coerceIn(0f, 1f))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(DOCK_BAR_HEIGHT.dp)
                .graphicsLayer {
                    val s = 1f + 0.025f * swell
                    scaleX = s
                    scaleY = s
                },
        ) {
            Surface(
                shape = AppShapes.full,
                color = AppSurfaces.floating(),
                tonalElevation = 0.dp,
                shadowElevation = 12.dp,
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
                    selectedIndex = selectedIndex,
                    labelWidths = labelWidths,
                    labelStyle = labelStyle,
                    selectedColor = colors.primary,
                    otherColor = colors.onSurfaceVariant,
                    unreadErrors = unreadErrors,
                    tunnelRunning = tunnelRunning,
                    modifier = Modifier.fillMaxSize(),
                )
                val lensShapeModifier = if (lift > 0.01f) {
                    Modifier.shadow(
                        elevation = (8f * lift).dp,
                        shape = AppShapes.full,
                        ambientColor = Color.Black.copy(alpha = 0.12f),
                        spotColor = Color.Black.copy(alpha = 0.16f),
                    )
                } else {
                    Modifier
                }
                Box(
                    modifier = Modifier
                        .offset(x = lensRect.left.dp, y = lensRect.top.dp)
                        .width(max(lensRect.width, 1f).dp)
                        .height(max(lensRect.height, 1f).dp)
                        .then(lensShapeModifier)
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
                                addRoundRect(
                                    RoundRect(Rect(left, top, left + w, top + h), CornerRadius(radius, radius)),
                                )
                            }
                            clipPath(path) { outer.drawContent() }
                        }
                        .graphicsLayer {
                            val scale = 1f + 0.16f * lift
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(lensCenterFraction, 0.5f)
                        },
                ) {
                    DockRow(
                        navItems = navItems,
                        layout = layout,
                        selectedIndex = selectedIndex,
                        labelWidths = labelWidths,
                        labelStyle = labelStyle,
                        selectedColor = colors.primary,
                        otherColor = litOther,
                        unreadErrors = unreadErrors,
                        tunnelRunning = tunnelRunning,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(navItems.size) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val barLayout = latestLayout[0] ?: return@awaitEachGesture
                                val items = latestItems.value
                                val lastIndex = (items.size - 1).toFloat()
                                fun xDp(x: Float): Float = with(density) { x.toDp().value }
                                fun clampedPosition(x: Float): Float {
                                    val raw = barLayout.positionOf(xDp(x))
                                    return when {
                                        raw < 0f -> rubberBand(raw, 0.35f)
                                        raw > lastIndex -> lastIndex + rubberBand(raw - lastIndex, 0.35f)
                                        else -> raw
                                    }
                                }
                                fun indexOfPosition(value: Float): Int =
                                    barLayout.indexAt(barLayout.centerAt(value)).coerceIn(0, items.lastIndex)
                                dragPosition = clampedPosition(down.position.x)
                                pressedIndex = indexOfPosition(dragPosition)
                                dragging = true
                                jellyTarget = 0f
                                var lastX = down.position.x
                                var lastTime = down.uptimeMillis
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        val commit = pressedIndex.coerceIn(0, items.lastIndex)
                                        releaseFrom = commit.toFloat()
                                        releaseToken++
                                        dragging = false
                                        pressedIndex = -1
                                        jellyTarget = 0f
                                        if (commit != latestSelected.value) latestSelect.value(commit)
                                        change.consume()
                                        break
                                    }
                                    val x = change.position.x
                                    val dx = x - lastX
                                    val dt = (change.uptimeMillis - lastTime).coerceAtLeast(1L)
                                    val speedDp = with(density) { (dx / dt).toDp().value }
                                    jellyTarget = 0.2f * saturate(abs(speedDp) / 3f)
                                    if (abs(x - down.position.x) > 1f) {
                                        val next = clampedPosition(x)
                                        dragPosition = next
                                        val index = indexOfPosition(next)
                                        if (index != pressedIndex) {
                                            pressedIndex = index
                                            latestHaptic.value()
                                        }
                                    }
                                    lastX = x
                                    lastTime = change.uptimeMillis
                                    change.consume()
                                }
                            }
                        },
                )
            }
        }
    }
}
