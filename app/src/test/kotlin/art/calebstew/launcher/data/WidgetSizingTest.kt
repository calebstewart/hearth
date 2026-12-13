package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSizingTest {
    // Cells of 80×100 dp; a widget gets n cells minus 8 dp.
    private val cell = CellSize(80f, 100f)
    private val grid = GridSize(homeColumns = 4, homeRows = 4, dockSlots = 4)
    private fun home(x: Int, y: Int) = ItemPos(Container.Home, x, y)

    @Test
    fun `cells for a size are the fewest whose space is big enough`() {
        assertEquals(1, WidgetSizing.cellsFor(40f, 80f))
        assertEquals(1, WidgetSizing.cellsFor(72f, 80f)) // exactly one cell's space
        assertEquals(2, WidgetSizing.cellsFor(110f, 80f)) // the old "2 cells" formula
        assertEquals(2, WidgetSizing.cellsFor(152f, 80f)) // exactly two cells' space
        assertEquals(2, WidgetSizing.cellsFor(152.6f, 80f)) // rounding slack
        assertEquals(3, WidgetSizing.cellsFor(160f, 80f))
        assertEquals(1, WidgetSizing.cellsFor(0f, 80f))
        assertEquals(1, WidgetSizing.cellsFor(100f, 0f)) // no layout yet
    }

    @Test
    fun `cells within a size are the most whose space isn't bigger`() {
        assertEquals(2, WidgetSizing.cellsWithin(152f, 80f))
        assertEquals(2, WidgetSizing.cellsWithin(200f, 80f))
        assertEquals(1, WidgetSizing.cellsWithin(10f, 80f))
    }

    @Test
    fun `content size is the span's cells less the padding`() {
        assertEquals(152f to 192f, WidgetSizing.contentSize(Span(2, 2), cell))
    }

    @Test
    fun `default span uses target cells when declared, else the minimum size, clamped to the grid`() {
        assertEquals(Span(3, 2), WidgetSizing.defaultSpan(WidgetSizeSpec(110f, 40f, targetCellWidth = 3, targetCellHeight = 2), cell, grid))
        assertEquals(Span(2, 1), WidgetSizing.defaultSpan(WidgetSizeSpec(110f, 40f), cell, grid))
        assertEquals(Span(4, 4), WidgetSizing.defaultSpan(WidgetSizeSpec(1000f, 1000f), cell, grid))
        assertEquals(Span(4, 1), WidgetSizing.defaultSpan(WidgetSizeSpec(40f, 40f, targetCellWidth = 5, targetCellHeight = 1), cell, grid))
    }

    @Test
    fun `min span follows the resize mode and minimum resize size`() {
        val current = Span(3, 2)
        // Horizontal only, down to 40 dp: 1 column; height stays.
        assertEquals(Span(1, 2), WidgetSizing.minSpan(WidgetSizeSpec(250f, 180f, minResizeWidthDp = 40f, minResizeHeightDp = 40f, resizeHorizontal = true), cell, current))
        // Both ways, no resize minimum: the minimum size (110 -> 2, 180 -> 2).
        assertEquals(Span(2, 2), WidgetSizing.minSpan(WidgetSizeSpec(110f, 180f, resizeHorizontal = true, resizeVertical = true), cell, current))
        // Not resizable: its current span.
        assertEquals(current, WidgetSizing.minSpan(WidgetSizeSpec(40f, 40f), cell, current))
        // A minimum resize bigger than the minimum size is ignored in favour of the smaller.
        assertEquals(Span(1, 1), WidgetSizing.minSpan(WidgetSizeSpec(40f, 40f, 300f, 300f, resizeHorizontal = true, resizeVertical = true), cell, current))
        // Never bigger than it is now (cells got smaller since it was placed).
        assertEquals(Span(1, 1), WidgetSizing.minSpan(WidgetSizeSpec(300f, 300f, resizeHorizontal = true, resizeVertical = true), cell, Span(1, 1)))
    }

    @Test
    fun `max span follows the resize mode and maximum resize size`() {
        val current = Span(1, 1)
        val both = WidgetSizeSpec(40f, 40f, resizeHorizontal = true, resizeVertical = true)
        assertEquals(Span(4, 4), WidgetSizing.maxSpan(both, cell, current, grid))
        // 160 dp wide fits 2 columns; 1000 dp high is clamped to the grid.
        assertEquals(Span(2, 4), WidgetSizing.maxSpan(both.copy(maxResizeWidthDp = 160f, maxResizeHeightDp = 1000f), cell, current, grid))
        // Not resizable vertically: the current height.
        assertEquals(Span(4, 1), WidgetSizing.maxSpan(both.copy(resizeVertical = false), cell, current, grid))
        // Never smaller than it is now.
        assertEquals(Span(3, 4), WidgetSizing.maxSpan(both.copy(maxResizeWidthDp = 80f), cell, Span(3, 1), grid))
    }

    @Test
    fun `resizing an edge keeps the opposite edge and stays in bounds`() {
        val pos = home(1, 1)
        val span = Span(2, 2)
        val min = Span(1, 1)
        val max = Span(4, 4)
        fun resize(edge: Edge, cells: Int, maxSpan: Span = max) = WidgetSizing.resize(pos, span, edge, cells, min, maxSpan, grid)

        assertEquals(pos to Span(3, 2), resize(Edge.Right, 5)) // up to the grid edge
        assertEquals(pos to Span(1, 2), resize(Edge.Right, -5)) // down to the minimum
        assertEquals(home(2, 1) to Span(1, 2), resize(Edge.Left, 1))
        assertEquals(home(0, 1) to Span(3, 2), resize(Edge.Left, -3)) // left edge stops at column 0
        assertEquals(home(1, 0) to Span(2, 3), resize(Edge.Top, -1))
        assertEquals(pos to Span(2, 3), resize(Edge.Bottom, 1))
        assertEquals(pos to Span(2, 2), resize(Edge.Bottom, 1, maxSpan = Span(4, 2))) // at its maximum
        assertEquals(pos to span, resize(Edge.Right, 0))
    }

    @Test
    fun `resizing never forces a span outside limits it already breaks`() {
        // A widget bigger than its maximum (e.g. squeezed onto a smaller grid) can still shrink,
        // and isn't grown or shrunk just by touching a handle.
        val pos = home(0, 0)
        val span = Span(3, 3)
        assertEquals(pos to span, WidgetSizing.resize(pos, span, Edge.Right, 0, Span(1, 1), Span(2, 2), grid))
        assertEquals(pos to Span(2, 3), WidgetSizing.resize(pos, span, Edge.Right, -1, Span(1, 1), Span(2, 2), grid))
    }

    // Sizes a widget is told (#41)

    @Test
    fun `a widget is told its size in portrait and landscape, and the legacy min and max`() {
        val cells = GridCells(portrait = CellSize(100f, 150f), landscape = CellSize(160f, 60f))
        val reported = WidgetSizing.reportedSizes(Span(2, 2), cells)
        assertEquals(listOf(192f to 292f, 312f to 112f), reported.sizes)
        // As Launcher3: min width and max height are portrait's, max width and min height landscape's.
        assertEquals(192, reported.minWidth)
        assertEquals(292, reported.maxHeight)
        assertEquals(312, reported.maxWidth)
        assertEquals(112, reported.minHeight)
    }

    @Test
    fun `the same size in both orientations is reported once`() {
        val reported = WidgetSizing.reportedSizes(Span(1, 1), GridCells(cell, cell))
        assertEquals(listOf(72f to 92f), reported.sizes)
        assertEquals(ReportedSizes(listOf(72f to 92f), 72, 92, 72, 92), reported)
    }

    @Test
    fun `reported sizes change with the span, not with anything else`() {
        val cells = GridCells(portrait = CellSize(100f, 150f), landscape = CellSize(160f, 60f))
        assertEquals(WidgetSizing.reportedSizes(Span(3, 1), cells), WidgetSizing.reportedSizes(Span(3, 1), cells.copy()))
        assertNotEquals(WidgetSizing.reportedSizes(Span(3, 1), cells), WidgetSizing.reportedSizes(Span(3, 2), cells))
    }

    @Test
    fun `estimated landscape cells are wider and shorter than portrait ones`() {
        val g = GridSize(homeColumns = 4, homeRows = 5, dockSlots = 5)
        val est = WidgetSizing.estimateCells(longDp = 915f, shortDp = 412f, grid = g, landscapeGridFraction = 0.64f)
        assertEquals((412f - 16f) / 4, est.portrait.widthDp, 0.01f)
        assertEquals((915f - 380f) / 5, est.portrait.heightDp, 0.01f)
        assertEquals(((915f - 48f) * 0.64f - 16f) / 4, est.landscape.widthDp, 0.01f)
        assertEquals((412f - 150f) / 5, est.landscape.heightDp, 0.01f)
        assertTrue(est.landscape.widthDp > est.portrait.widthDp)
        assertTrue(est.landscape.heightDp < est.portrait.heightDp)
    }

    @Test
    fun `estimates stay positive on tiny displays`() {
        val est = WidgetSizing.estimateCells(longDp = 100f, shortDp = 10f, grid = grid, landscapeGridFraction = 0.64f)
        listOf(est.portrait, est.landscape).forEach { assertTrue("$it", it.widthDp > 0f && it.heightDp > 0f) }
    }

    @Test
    fun `measured cells round-trip through storage, bad entries are dropped`() {
        val m = MeasuredCell(GridSize(5, 6, 4), CellSize(82.28571f, 117.5f), 915, 412)
        assertEquals(m, MeasuredCell.decode(m.encode()))
        assertNull(MeasuredCell.decode(null))
        assertNull(MeasuredCell.decode(""))
        assertNull(MeasuredCell.decode("5,6,4,82.2"))
        assertNull(MeasuredCell.decode("5,6,4,82.2,117.5")) // without the display size
        assertNull(MeasuredCell.decode("5,6,4,x,1,915,412"))
        assertNull(MeasuredCell.decode("5,6,4,NaN,1,915,412"))
        assertNull(MeasuredCell.decode("5,6,4,0,1,915,412"))
        assertNull(MeasuredCell.decode("5,6,4,1,1,0,412"))
    }

    @Test
    fun `a measured cell is for its grid and display size only`() {
        val m = MeasuredCell(GridSize(5, 6, 4), CellSize(80f, 110f), 915, 412)
        assertTrue(m.matches(GridSize(5, 6, 4), 915, 412))
        assertFalse(m.matches(GridSize(4, 6, 4), 915, 412))
        assertFalse(m.matches(GridSize(5, 6, 4), 841, 380)) // display size or density changed
    }

    @Test
    fun `accessibility resize steps grow right or left and shrink from the right`() {
        val min = Span(1, 1)
        val max = Span(4, 4)
        // 2×2 at (1, 1) in a 4×4 grid.
        assertEquals(
            listOf(home(1, 1) to Span(3, 2), home(0, 1) to Span(3, 2)),
            WidgetSizing.resizeSteps(home(1, 1), Span(2, 2), horizontal = true, grow = true, min, max, grid),
        )
        assertEquals(
            listOf(home(1, 1) to Span(1, 2)),
            WidgetSizing.resizeSteps(home(1, 1), Span(2, 2), horizontal = true, grow = false, min, max, grid),
        )
        assertEquals(
            listOf(home(1, 1) to Span(2, 3), home(1, 0) to Span(2, 3)),
            WidgetSizing.resizeSteps(home(1, 1), Span(2, 2), horizontal = false, grow = true, min, max, grid),
        )
        // Against the right edge, growing can only take the left edge out.
        assertEquals(
            listOf(home(1, 1) to Span(3, 2)),
            WidgetSizing.resizeSteps(home(2, 1), Span(2, 2), horizontal = true, grow = true, min, max, grid),
        )
    }

    @Test
    fun `accessibility resize steps respect the widget's limits`() {
        // Already at its largest width and its smallest height.
        val min = Span(1, 2)
        val max = Span(2, 4)
        assertEquals(emptyList<Pair<ItemPos, Span>>(), WidgetSizing.resizeSteps(home(0, 0), Span(2, 2), true, grow = true, min, max, grid))
        assertEquals(emptyList<Pair<ItemPos, Span>>(), WidgetSizing.resizeSteps(home(0, 0), Span(2, 2), false, grow = false, min, max, grid))
        // At the top-left corner, a full-grid widget can't grow at all.
        assertEquals(emptyList<Pair<ItemPos, Span>>(), WidgetSizing.resizeSteps(home(0, 0), Span(4, 4), true, grow = true, Span.ONE, Span(4, 4), grid))
    }

    @Test
    fun `moving a widget keeps it on the grid`() {
        assertEquals(home(0, 1), WidgetSizing.moved(home(1, 1), Span(2, 2), -1, 0, grid))
        assertEquals(home(2, 1), WidgetSizing.moved(home(1, 1), Span(2, 2), 1, 0, grid))
        assertNull(WidgetSizing.moved(home(2, 1), Span(2, 2), 1, 0, grid))
        assertNull(WidgetSizing.moved(home(0, 0), Span(2, 2), 0, -1, grid))
        assertEquals(home(0, 2), WidgetSizing.moved(home(0, 1), Span(2, 2), 0, 1, grid))
        assertNull(WidgetSizing.moved(home(0, 2), Span(2, 2), 0, 1, grid))
    }

    @Test
    fun `shown span is the span, cut to the grid's right and bottom edges`() {
        // Full width, and the last column: all of it.
        assertEquals(Span(4, 2), WidgetSizing.shownSpan(home(0, 0), Span(4, 2), grid))
        assertEquals(Span(1, 1), WidgetSizing.shownSpan(home(3, 3), Span(1, 1), grid))
        // Outgrew a grid made smaller: cut to it, never less than a cell.
        assertEquals(Span(2, 1), WidgetSizing.shownSpan(home(2, 3), Span(4, 3), grid))
        assertEquals(Span(1, 1), WidgetSizing.shownSpan(home(5, 5), Span(2, 2), grid))
    }

    @Test
    fun `finishing a resize keeps the frame if applied and resets it if refused`() {
        val pos = home(1, 1)
        val span = Span(2, 2)
        val proposed = home(0, 1) to Span(3, 2)
        val applied = mutableListOf<Pair<ItemPos, Span>>()

        assertEquals(proposed, WidgetSizing.finishResize(pos, span, proposed) { p, s -> applied += p to s; true })
        assertEquals(listOf(proposed), applied)

        // Refused (e.g. auto-add took the space meanwhile): back to the widget's own frame.
        assertEquals(pos to span, WidgetSizing.finishResize(pos, span, proposed) { _, _ -> false })

        // Nothing changed: nothing to apply.
        applied.clear()
        assertEquals(pos to span, WidgetSizing.finishResize(pos, span, pos to span) { p, s -> applied += p to s; true })
        assertTrue(applied.isEmpty())
    }

    // #167: live resizing tells the provider only of span changes, throttled

    @Test
    fun `a live resize sends the first span at once, and only changes after`() {
        val throttle = SpanReportThrottle(intervalMs = 150)
        assertEquals(0L, throttle.waitFor(Span(2, 2), now = 1000))
        throttle.sent(Span(2, 2), now = 1000)
        // The same span again (a pointer move within the cell): nothing to send.
        assertNull(throttle.waitFor(Span(2, 2), now = 1010))
        assertNull(throttle.waitFor(Span(2, 2), now = 5000))
    }

    @Test
    fun `a span change within the interval waits out the rest of it`() {
        val throttle = SpanReportThrottle(intervalMs = 150)
        throttle.sent(Span(2, 2), now = 1000)
        assertEquals(110L, throttle.waitFor(Span(3, 2), now = 1040))
        // Replaced by a newer span before it went: that one waits for the same moment.
        assertEquals(60L, throttle.waitFor(Span(4, 2), now = 1090))
        throttle.sent(Span(4, 2), now = 1150)
        // After the interval, a change goes at once.
        assertEquals(0L, throttle.waitFor(Span(3, 2), now = 1400))
        // Back to the span sent before last (a refused resize): it is a change, so it goes.
        throttle.sent(Span(3, 2), now = 1400)
        assertEquals(150L, throttle.waitFor(Span(4, 2), now = 1400))
    }

    @Test
    fun `a clock that goes back never waits longer than the interval`() {
        val throttle = SpanReportThrottle(intervalMs = 150)
        throttle.sent(Span(2, 2), now = 1000)
        assertEquals(150L, throttle.waitFor(Span(3, 2), now = 10))
    }
}
