package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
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
}
