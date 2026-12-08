package art.calebstew.launcher.data

import kotlin.math.ceil
import kotlin.math.floor

/** Size of one home grid cell, in dp. */
data class CellSize(val widthDp: Float, val heightDp: Float)

/**
 * A widget provider's size rules, in dp, as declared in its `appwidget-provider` XML
 * (`AppWidgetProviderInfo`). A zero means "not declared".
 */
data class WidgetSizeSpec(
    val minWidthDp: Float,
    val minHeightDp: Float,
    val minResizeWidthDp: Float = 0f,
    val minResizeHeightDp: Float = 0f,
    val maxResizeWidthDp: Float = 0f,
    val maxResizeHeightDp: Float = 0f,
    val targetCellWidth: Int = 0,
    val targetCellHeight: Int = 0,
    val resizeHorizontal: Boolean = false,
    val resizeVertical: Boolean = false,
) {
    val resizable: Boolean get() = resizeHorizontal || resizeVertical
}

/** An edge of a widget being resized. */
enum class Edge { Left, Top, Right, Bottom }

/**
 * Cell spans for widgets: how many cells a widget takes by default, how small and how
 * large it may be resized, and the size in dp it is told it has. Pure, so it can be unit
 * tested.
 *
 * A widget covering n cells gets n cells' worth of space minus [PADDING_DP] (the gap kept
 * around every widget, half on each side), so a span is the fewest cells whose space is at
 * least the size asked for.
 */
object WidgetSizing {
    /** Space around a widget inside its cells, in total per axis (half on each side). */
    const val PADDING_DP = 8f

    // A dp or so of slack, so rounding in the provider's px -> dp sizes doesn't cost a cell.
    private const val SLACK_DP = 1f

    /** Size in dp a widget covering [span] cells is laid out at. */
    fun contentSize(span: Span, cell: CellSize): Pair<Float, Float> =
        (span.x * cell.widthDp - PADDING_DP).coerceAtLeast(1f) to (span.y * cell.heightDp - PADDING_DP).coerceAtLeast(1f)

    /** Fewest cells (of [cellDp]) whose space is at least [dp]; at least 1. */
    fun cellsFor(dp: Float, cellDp: Float): Int =
        if (cellDp <= 0f) 1 else ceil((dp + PADDING_DP - SLACK_DP) / cellDp).toInt().coerceAtLeast(1)

    /** Most cells (of [cellDp]) whose space is no more than [dp]; at least 1. */
    fun cellsWithin(dp: Float, cellDp: Float): Int =
        if (cellDp <= 0f) 1 else floor((dp + PADDING_DP + SLACK_DP) / cellDp).toInt().coerceAtLeast(1)

    /**
     * The span a new widget gets: its target cells if it declares them (Android 12+),
     * otherwise enough cells for its minimum size. Clamped to the grid.
     */
    fun defaultSpan(spec: WidgetSizeSpec, cell: CellSize, grid: GridSize): Span = grid.clamp(
        Span(
            if (spec.targetCellWidth > 0) spec.targetCellWidth else cellsFor(spec.minWidthDp, cell.widthDp),
            if (spec.targetCellHeight > 0) spec.targetCellHeight else cellsFor(spec.minHeightDp, cell.heightDp),
        ),
    )

    /**
     * The smallest span the widget may be resized to. Along an axis it can't be resized
     * on, that is its [current] span. Otherwise the cells for its minimum resize size (or
     * its minimum size, if smaller or no resize size is given), never more than [current].
     */
    fun minSpan(spec: WidgetSizeSpec, cell: CellSize, current: Span): Span = Span(
        if (spec.resizeHorizontal) minOf(current.x, cellsFor(smallest(spec.minResizeWidthDp, spec.minWidthDp), cell.widthDp)) else current.x,
        if (spec.resizeVertical) minOf(current.y, cellsFor(smallest(spec.minResizeHeightDp, spec.minHeightDp), cell.heightDp)) else current.y,
    )

    /**
     * The largest span the widget may be resized to: [current] along an axis it can't be
     * resized on; otherwise the cells within its maximum resize size if it declares one
     * (Android 12+), else the whole grid. Never less than [current].
     */
    fun maxSpan(spec: WidgetSizeSpec, cell: CellSize, current: Span, grid: GridSize): Span = Span(
        if (!spec.resizeHorizontal) current.x
        else maxOf(current.x, if (spec.maxResizeWidthDp > 0f) cellsWithin(spec.maxResizeWidthDp, cell.widthDp).coerceAtMost(grid.homeColumns) else grid.homeColumns),
        if (!spec.resizeVertical) current.y
        else maxOf(current.y, if (spec.maxResizeHeightDp > 0f) cellsWithin(spec.maxResizeHeightDp, cell.heightDp).coerceAtMost(grid.homeRows) else grid.homeRows),
    )

    /**
     * Resize the [span] rectangle at [pos] by dragging [edge] [cells] cells (positive is
     * right or down). The opposite edge stays put. The result stays within [min]..[max] and
     * inside the grid; moving the left or top edge moves [pos].
     */
    fun resize(pos: ItemPos, span: Span, edge: Edge, cells: Int, min: Span, max: Span, grid: GridSize): Pair<ItemPos, Span> {
        fun clampX(w: Int, room: Int) = w.coerceAtMost(maxOf(max.x, span.x)).coerceAtMost(room).coerceAtLeast(minOf(min.x, span.x))
        fun clampY(h: Int, room: Int) = h.coerceAtMost(maxOf(max.y, span.y)).coerceAtMost(room).coerceAtLeast(minOf(min.y, span.y))
        return when (edge) {
            Edge.Right -> pos to span.copy(x = clampX(span.x + cells, grid.homeColumns - pos.x))
            Edge.Bottom -> pos to span.copy(y = clampY(span.y + cells, grid.homeRows - pos.y))
            Edge.Left -> {
                val right = pos.x + span.x
                val w = clampX(span.x - cells, right)
                pos.copy(x = right - w) to span.copy(x = w)
            }
            Edge.Top -> {
                val bottom = pos.y + span.y
                val h = clampY(span.y - cells, bottom)
                pos.copy(y = bottom - h) to span.copy(y = h)
            }
        }
    }

    private fun smallest(resize: Float, min: Float) = if (resize > 0f) minOf(resize, min) else min
}
