package art.calebstew.launcher.data

import kotlin.math.ceil
import kotlin.math.floor

/** Size of one home grid cell, in dp. */
data class CellSize(val widthDp: Float, val heightDp: Float)

/**
 * The home grid's cells in both orientations (home can rotate when the setting allows it).
 * A widget is told the sizes it gets in both, so it needn't be told again on each rotation.
 */
data class GridCells(val portrait: CellSize, val landscape: CellSize)

/**
 * The home grid's cell as laid out for [grid] in one orientation, on a display whose sides
 * were [displayLongDp] and [displayShortDp]. A display size or density change (or another
 * display) makes it stale: the other orientation's cell, not laid out again yet, would be in
 * the old dp.
 */
data class MeasuredCell(val grid: GridSize, val cell: CellSize, val displayLongDp: Int, val displayShortDp: Int) {
    /** As stored: `columns,rows,dock,width,height,long,short`. */
    fun encode(): String =
        "${grid.homeColumns},${grid.homeRows},${grid.dockSlots},${cell.widthDp},${cell.heightDp},$displayLongDp,$displayShortDp"

    /** Whether this is the cell for [grid] on a display whose sides are [longDp] and [shortDp]. */
    fun matches(grid: GridSize, longDp: Int, shortDp: Int): Boolean =
        this.grid == grid && displayLongDp == longDp && displayShortDp == shortDp

    companion object {
        /** A cell stored by [encode], or null if [text] is missing or not one. */
        fun decode(text: String?): MeasuredCell? {
            val parts = text?.split(',')?.takeIf { it.size == 7 } ?: return null
            val c = parts[0].toIntOrNull() ?: return null
            val r = parts[1].toIntOrNull() ?: return null
            val d = parts[2].toIntOrNull() ?: return null
            val w = parts[3].toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: return null
            val h = parts[4].toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: return null
            val long = parts[5].toIntOrNull()?.takeIf { it > 0 } ?: return null
            val short = parts[6].toIntOrNull()?.takeIf { it > 0 } ?: return null
            return MeasuredCell(GridSize(c, r, d), CellSize(w, h), long, short)
        }
    }
}

/**
 * The sizes a widget is told it is shown at, in dp: [sizes] for `OPTION_APPWIDGET_SIZES`
 * (Android 12+), and the legacy min/max options. As in Launcher3, the minimum width and
 * maximum height are the portrait ones and the others the landscape ones (when landscape
 * cells are wider and shorter, as they usually are; otherwise whichever is smaller/larger).
 */
data class ReportedSizes(
    val sizes: List<Pair<Float, Float>>,
    val minWidth: Int,
    val minHeight: Int,
    val maxWidth: Int,
    val maxHeight: Int,
)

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

    /**
     * What a widget covering [span] is told about its size: its content size in portrait
     * and in landscape (once, if they are the same).
     */
    fun reportedSizes(span: Span, cells: GridCells): ReportedSizes {
        val sizes = listOf(contentSize(span, cells.portrait), contentSize(span, cells.landscape)).distinct()
        return ReportedSizes(
            sizes = sizes,
            minWidth = sizes.minOf { it.first }.toInt(),
            minHeight = sizes.minOf { it.second }.toInt(),
            maxWidth = sizes.maxOf { it.first }.toInt(),
            maxHeight = sizes.maxOf { it.second }.toInt(),
        )
    }

    /**
     * Estimated home grid cells for a display whose sides are [longDp] and [shortDp] (the
     * whole display, system bars included), for an orientation home hasn't been laid out in
     * yet. Approximates home's layout: in portrait the grid has the full width and what At a
     * Glance, the dock, the search pill and the system bars leave of the height; in landscape
     * it has [landscapeGridFraction] of the width (At a Glance and the dock go to the side)
     * and the height less the system bars, page dots and pill.
     */
    fun estimateCells(longDp: Float, shortDp: Float, grid: GridSize, landscapeGridFraction: Float): GridCells {
        val portraitHeight = maxOf(longDp - PORTRAIT_CHROME_DP, longDp / 2)
        val portraitWidth = shortDp - GRID_SIDE_PADDING_DP
        val landscapeWidth = (longDp - LANDSCAPE_SIDE_INSETS_DP) * landscapeGridFraction - GRID_SIDE_PADDING_DP
        val landscapeHeight = maxOf(shortDp - LANDSCAPE_CHROME_DP, shortDp / 2)
        return GridCells(
            portrait = CellSize(portraitWidth.coerceAtLeast(1f) / grid.homeColumns, portraitHeight / grid.homeRows),
            landscape = CellSize(landscapeWidth.coerceAtLeast(1f) / grid.homeColumns, landscapeHeight / grid.homeRows),
        )
    }

    // Rough figures for estimateCells. Portrait: status bar, At a Glance, page dots, dock,
    // search pill and navigation bar. Landscape: status bar, gesture bar, page dots and
    // search pill; and a cutout or 3-button navigation bar at the side.
    private const val PORTRAIT_CHROME_DP = 380f
    private const val LANDSCAPE_CHROME_DP = 150f
    private const val LANDSCAPE_SIDE_INSETS_DP = 48f
    private const val GRID_SIDE_PADDING_DP = 16f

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

    /**
     * Ends a resize gesture on a widget at [pos] covering [span] that was last proposed at
     * [proposed]: applies it with [apply] (a new position and span; false if refused) if it
     * differs, and returns the frame (and widget) to show: [proposed] if applied, else the
     * widget's current position and span (a refused resize mustn't leave the frame, the
     * widget's view or the size its provider was told at the rejected size).
     */
    fun finishResize(pos: ItemPos, span: Span, proposed: Pair<ItemPos, Span>, apply: (ItemPos, Span) -> Boolean): Pair<ItemPos, Span> =
        if (proposed != (pos to span) && apply(proposed.first, proposed.second)) proposed else pos to span

    /**
     * One-cell resizes for accessibility actions ("Wider", "Narrower", ...), best first:
     * growing moves the right (or bottom) edge out, or failing that the left (or top) edge;
     * shrinking moves the right (or bottom) edge in. Each is within [min]..[max] and the
     * grid, and differs from the current size; whether there's room is the caller's check.
     */
    fun resizeSteps(pos: ItemPos, span: Span, horizontal: Boolean, grow: Boolean, min: Span, max: Span, grid: GridSize): List<Pair<ItemPos, Span>> {
        val step = if (grow) 1 else -1
        val edges = when {
            horizontal && grow -> listOf(Edge.Right to step, Edge.Left to -step)
            horizontal -> listOf(Edge.Right to step)
            grow -> listOf(Edge.Bottom to step, Edge.Top to -step)
            else -> listOf(Edge.Bottom to step)
        }
        return edges.map { (edge, cells) -> resize(pos, span, edge, cells, min, max, grid) }
            .filter { it != (pos to span) }
            .distinct()
    }

    /** [pos] moved by ([dx], [dy]) cells, or null if a [span] widget there would leave the grid. */
    fun moved(pos: ItemPos, span: Span, dx: Int, dy: Int, grid: GridSize): ItemPos? {
        val to = pos.copy(x = pos.x + dx, y = pos.y + dy)
        return to.takeIf { it.x >= 0 && it.y >= 0 && it.x + span.x <= grid.homeColumns && it.y + span.y <= grid.homeRows }
    }

    /**
     * The cells an item at [pos] covering [span] is drawn on: its span, cut to the grid's
     * right and bottom edges (an item can outgrow a grid that was made smaller), and at
     * least one cell. The home grid lays tiles out on this, and a selected widget's frame
     * must use the same, so it lines up with the widget.
     */
    fun shownSpan(pos: ItemPos, span: Span, grid: GridSize): Span = Span(
        span.x.coerceIn(1, maxOf(1, grid.homeColumns - pos.x)),
        span.y.coerceIn(1, maxOf(1, grid.homeRows - pos.y)),
    )

    private fun smallest(resize: Float, min: Float) = if (resize > 0f) minOf(resize, min) else min
}

/**
 * Which spans of a widget are sent to its provider, and when, as it is resized live: only a
 * span other than the last one sent, and at most one every [intervalMs] (new size options make
 * the provider redraw, so a quick drag across several cells shouldn't send each). A span held
 * back is sent once the interval is up unless another replaces it meanwhile, so the last span
 * is always sent. Pure, so it can be unit tested; times are in ms on any one clock.
 */
class SpanReportThrottle(private val intervalMs: Long) {
    private var lastSpan: Span? = null
    private var lastAt: Long? = null

    /** How long to wait before sending [span] at [now]: 0 to send it now, null if it was the last sent. */
    fun waitFor(span: Span, now: Long): Long? {
        if (span == lastSpan) return null
        val at = lastAt ?: return 0
        return (at + intervalMs - now).coerceIn(0, intervalMs)
    }

    /** [span] was sent at [now]. */
    fun sent(span: Span, now: Long) {
        lastSpan = span
        lastAt = now
    }
}
