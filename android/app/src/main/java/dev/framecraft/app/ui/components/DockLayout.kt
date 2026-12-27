package dev.framecraft.app.ui.components

import kotlin.math.max
import kotlin.math.min

internal const val DOCK_BAR_HEIGHT = 62f
internal const val DOCK_BAR_PADDING = 4f
internal const val DOCK_EDGE_MARGIN = 21f
internal const val DOCK_SHADOW_ROOM = 8f
internal const val DOCK_LABEL_SIZE = 10f
internal const val DOCK_LABEL_LEADING = 12f

private const val MIN_CELL = 54f
private const val TITLE_ROOM = 12f
private const val CROWDED_OVERLAP = 20f
private const val MIN_FOUR_LENS = 94f

internal data class DockLensRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

internal class DockLayout(
    val inset: Float,
    val cells: List<Float>,
    val lenses: List<Float>,
) {
    val centers: List<Float> = buildList {
        var start = inset
        for (cell in cells) {
            add(start + cell / 2f)
            start += cell
        }
    }

    private val last: Int get() = cells.size - 1

    fun pitchAt(position: Float): Float {
        if (last < 1) return if (cells.isEmpty()) 1f else cells.first()
        val index = position.toInt().coerceIn(0, last - 1)
        return centers[index + 1] - centers[index]
    }

    fun centerAt(position: Float): Float {
        if (cells.isEmpty()) return 0f
        if (last < 1) return centers.first() + position * pitchAt(0f)
        val index = position.toInt().coerceIn(0, last - 1)
        return centers[index] + (position - index) * pitchAt(position)
    }

    fun lensAt(position: Float): Float {
        if (cells.isEmpty()) return 0f
        val clamped = position.coerceIn(0f, last.toFloat())
        val index = clamped.toInt()
        if (index >= last) return lenses[last]
        val fraction = clamped - index
        return lenses[index] + (lenses[index + 1] - lenses[index]) * fraction
    }

    fun indexAt(dx: Float): Int {
        var end = inset
        for (index in 0 until last) {
            end += cells[index]
            if (dx < end) return index
        }
        return max(last, 0)
    }

    fun positionOf(dx: Float): Float {
        if (cells.isEmpty()) return 0f
        var index = 0
        while (index < last - 1 && dx > centers[index + 1]) index++
        return index + (dx - centers[index]) / pitchAt(index.toFloat())
    }

    fun lensRect(position: Float, stretch: Float, height: Float, lift: Float): DockLensRect {
        val growth = 8f * 2f * lift
        val width = (lensAt(position) + growth) * (1f + stretch)
        val lensHeight = (height + growth) * (1f - stretch * 1.4f)
        return DockLensRect(
            left = centerAt(position) - width / 2f,
            top = (height - lensHeight) / 2f,
            width = width,
            height = lensHeight,
        )
    }

    companion object {
        fun even(span: Float, count: Int, lens: Float): DockLayout {
            if (count <= 1) {
                return DockLayout(
                    DOCK_BAR_PADDING,
                    if (count == 1) listOf(max(span - DOCK_BAR_PADDING * 2f, 0f)) else emptyList(),
                    if (count == 1) listOf(span) else emptyList(),
                )
            }
            val overlap = (lens * count - span) / (count - 1)
            return DockLayout(
                overlap / 2f,
                List(count) { max(lens - overlap, 0f) },
                List(count) { lens },
            )
        }

        fun titled(span: Float, rooms: List<Float>, overlap: Float): DockLayout {
            val room = max(span - overlap, 0f)
            val total = rooms.sum()
            val cells = if (total <= room) {
                rooms.map { it * room / total }
            } else {
                squeeze(rooms, room)
            }
            return DockLayout(overlap / 2f, cells, cells.map { it + overlap })
        }

        private fun squeeze(rooms: List<Float>, room: Float): List<Float> {
            val floor = min(room / rooms.size, 32f)
            val wide = rooms.sortedDescending()
            var cut = 0f
            var taken = 0f
            for (count in 1..wide.size) {
                taken += wide[count - 1]
                cut = (taken - (room - (wide.size - count) * floor)) / count
                if (count == wide.size || wide[count] - cut <= floor) break
            }
            return rooms.map { max(it - cut, floor) }
        }

        fun of(span: Float, labelWidths: List<Float>): DockLayout {
            val count = labelWidths.size
            if (count <= 3) {
                return even(span, count, (span + DOCK_BAR_PADDING * 2f * (count - 1)) / max(count, 1))
            }
            val widest = labelWidths.maxOrNull() ?: 0f
            val rooms = labelWidths.map { max(MIN_CELL, it + TITLE_ROOM) }
            val shortTitles = widest + TITLE_ROOM <= MIN_CELL
            val rest = if (count == 4) {
                if (shortTitles) 40f / 3f else 28f / 3f
            } else {
                8.25f
            }
            val reach = if (count == 4) 40f else 34f
            val most = if (count == 4) 22f else 20f
            val loose = if (count == 4) 28f else 22f
            val slack = if (count == 4) 82f else 78f
            if (span < rooms.sum() + slack) {
                return titled(span, rooms, CROWDED_OVERLAP)
            }
            val lens = max((span + rest * (count - 1)) / count, widest + reach)
            if ((lens * count - span) / (count - 1) > most) {
                return titled(span, rooms, loose)
            }
            return even(span, count, if (count == 4 && shortTitles) max(lens, MIN_FOUR_LENS) else lens)
        }
    }
}
