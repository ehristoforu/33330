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
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.AppSurfaces
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private val travelSpring = spring<Float>(dampingRatio = 0.85f, stiffness = 246f)
private val pressSpring = spring<Float>(dampingRatio = 0.593f, stiffness = 311f)
private val liftSpring = spring<Float>(dampingRatio = 1f, stiffness = 632f)
private val jellySpring = spring<Float>(dampingRatio = 0.4f, stiffness = 100f)
private val trackSpring = spring<Float>(dampingRatio = 1f, stiffness = 2741f)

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
    val textMeasurer = rememberTextMeasurer()
    val selectedIndex = navItems.indexOfFirst { it.id == selectedTab }.coerceAtLeast(0)
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = DOCK_LABEL_SIZE.sp,
        lineHeight = DOCK_LABEL_LEADING.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.sp,
        textAlign = TextAlign.Center,
    )
    val labelWidths = remember(navItems, labelStyle) {
        navItems.map { item ->
            textMeasurer.measure(AnnotatedString(item.label), labelStyle, maxLines = 1).size.width / density.density
        }
    }
    val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp().value }
    val bottomMargin = max(DOCK_EDGE_MARGIN, bottomInset)
    val restPosition = if (dragTargetIndex in navItems.indices) {
        selectedIndex + (dragTargetIndex - selectedIndex) * dragProgress.coerceIn(0f, 1f)
    } else {
        selectedIndex.toFloat()
    }
    val lens = remember { Animatable(selectedIndex.toFloat()) }
    var lensTarget by remember { mutableFloatStateOf(selectedIndex.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    var fingerDown by remember { mutableStateOf(false) }
    var liftUp by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(selectedIndex.toFloat()) }
    var pressedIndex by remember { mutableIntStateOf(-1) }
    var releaseFrom by remember { mutableFloatStateOf(Float.NaN) }
    var releaseToken by remember { mutableIntStateOf(0) }
    var pull by remember { mutableFloatStateOf(0f) }
    var jellyTarget by remember { mutableFloatStateOf(0f) }
    val lift by animateFloatAsState(if (liftUp) 1f else 0f, liftSpring, label = "dock_lift")
    val swell by animateFloatAsState(if (fingerDown) 1f else 0f, pressSpring, label = "dock_swell")
    val jelly by animateFloatAsState(jellyTarget, jellySpring, label = "dock_jelly")
    val pullAnim by animateFloatAsState(pull, trackSpring, label = "dock_pull")
    LaunchedEffect(restPosition) {
        if (!dragging) lensTarget = restPosition
    }
    LaunchedEffect(lensTarget, releaseToken, navItems) {
        if (dragging) return@LaunchedEffect
        if (!releaseFrom.isNaN()) {
            lens.snapTo(releaseFrom)
            releaseFrom = Float.NaN
        }
        lens.animateTo(lensTarget, travelSpring)
    }
    LaunchedEffect(pressedIndex, dragging, lensTarget) {
        if (pressedIndex < 0 && !dragging && liftUp) {
            snapshotFlow { abs(lens.value - lensTarget) }.first { it <= 0.04f }
            liftUp = false
        }
    }
    val latestLayout = remember { arrayOfNulls<DockLayout>(1) }
    val latestItems = rememberUpdatedState(navItems)
    val latestSelected = rememberUpdatedState(selectedIndex)
    val latestSelect = rememberUpdatedState(onTabSelected)
    val latestHaptic = rememberUpdatedState(onHaptic)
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
        val cap = if (navItems.size >= 5) 398f else navItems.size * 86f + 16f
        val barWidth = min(maxWidth.value, cap)
        val span = (barWidth - DOCK_BAR_PADDING * 2f).coerceAtLeast(1f)
        val layout = remember(navItems.size, labelWidths, span) { DockLayout.of(span, labelWidths) }
        latestLayout[0] = layout
        val position = when {
            dragging -> dragPosition
            !releaseFrom.isNaN() -> releaseFrom
            else -> lens.value
        }
        val innerHeight = DOCK_BAR_HEIGHT - DOCK_BAR_PADDING * 2f
        val lifted = lift.coerceIn(0f, 1f)
        val lensRect = layout.lensRect(position, jelly, innerHeight, lifted)
        val lensColor = lerp(AppSurfaces.floatingNext(), colors.onSurface, 0.08f * lifted)
        val dark = colors.surface.luminance() < 0.5f
        val swellFactor = 1f + min(0.25f, 16f / barWidth.coerceAtLeast(1f)) * swell
        val stretchX = swellFactor * (1f + abs(pullAnim) / barWidth.coerceAtLeast(1f) * 0.5f)
        DockBar(
            navItems = navItems,
            layout = layout,
            labelWidths = labelWidths,
            labelStyle = labelStyle,
            lensRect = lensRect,
            lensColor = lensColor,
            dark = dark,
            barScaleX = stretchX,
            barScaleY = swellFactor,
            barTranslationX = pullAnim,
            itemScale = 1f + 0.16f * lifted,
            unreadErrors = unreadErrors,
            tunnelRunning = tunnelRunning,
            pointerModifier = Modifier
                .fillMaxSize()
                .pointerInput(navItems.size) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val barLayout = latestLayout[0] ?: return@awaitEachGesture
                                val items = latestItems.value
                                if (items.isEmpty()) return@awaitEachGesture
                                val lastIndex = (items.size - 1).toFloat()
                                val slop = with(density) { 6.dp.toPx() }
                                fun xDp(x: Float): Float = with(density) { x.toDp().value }
                                fun positionFor(x: Float): Float {
                                    val raw = barLayout.positionOf(xDp(x))
                                    return when {
                                        raw < 0f -> rubberBand(raw, 0.35f)
                                        raw > lastIndex -> lastIndex + rubberBand(raw - lastIndex, 0.35f)
                                        else -> raw
                                    }
                                }
                                fun indexAt(position: Float): Int =
                                    barLayout.indexAt(barLayout.centerAt(position.coerceIn(0f, lastIndex)))
                                        .coerceIn(0, items.lastIndex)
                                val initialPosition = positionFor(down.position.x)
                                val initialIndex = indexAt(initialPosition)
                                fingerDown = true
                                liftUp = true
                                dragging = false
                                pressedIndex = initialIndex
                                lensTarget = initialIndex.toFloat()
                                jellyTarget = 0f
                                pull = 0f
                                var lastX = down.position.x
                                var lastTime = down.uptimeMillis
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        val commit = if (dragging) {
                                            releaseFrom = dragPosition
                                            releaseToken++
                                            indexAt(dragPosition)
                                        } else {
                                            pressedIndex.coerceIn(0, items.lastIndex)
                                        }
                                        lensTarget = commit.toFloat()
                                        dragging = false
                                        fingerDown = false
                                        pressedIndex = -1
                                        jellyTarget = 0f
                                        pull = 0f
                                        if (commit != latestSelected.value) latestSelect.value(commit)
                                        change.consume()
                                        break
                                    }
                                    val x = change.position.x
                                    if (!dragging && abs(x - down.position.x) > slop) dragging = true
                                    if (dragging) {
                                        val positionNow = positionFor(x)
                                        dragPosition = positionNow
                                        val index = indexAt(positionNow)
                                        if (index != pressedIndex) {
                                            pressedIndex = index
                                            latestHaptic.value()
                                        }
                                        val xDpValue = xDp(x)
                                        val over = when {
                                            xDpValue < 0f -> xDpValue
                                            xDpValue > span -> xDpValue - span
                                            else -> 0f
                                        }
                                        pull = if (over == 0f) 0f else rubberBand(over, DOCK_BAR_HEIGHT * 7f / 32f)
                                        val dt = (change.uptimeMillis - lastTime).coerceAtLeast(1L)
                                        val speed = abs((x - lastX) / dt) / density.density
                                        jellyTarget = 0.2f * saturate(speed / 3f)
                                    }
                                    lastX = x
                                    lastTime = change.uptimeMillis
                                    change.consume()
                                }
                            }
},
            modifier = Modifier
                .align(Alignment.Center)
                .width(barWidth.dp)
                .height(DOCK_BAR_HEIGHT.dp),
        )
    }
}
