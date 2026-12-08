package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Workspace] with items covering several cells (widgets). */
class WidgetWorkspaceTest {
    private val size = GridSize(homeColumns = 4, homeRows = 4, dockSlots = 3)
    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)
    private fun Workspace<String>.posOf(key: String) = items.single { it.key == key }.pos
    private fun Workspace<String>.spanOf(key: String) = items.single { it.key == key }.span

    /** Every cell of every page covered at most once. */
    private fun Workspace<String>.assertNoOverlap() {
        items.forEachIndexed { i, a ->
            items.drop(i + 1).forEach { b -> assertFalse("$a overlaps $b", a.overlaps(b.pos, b.span)) }
        }
    }

    // 2×2 widget "w" at (1,1); apps at (0,0) and (3,3); dock app.
    private val ws = Workspace(
        listOf(
            PlacedItem("w", home(1, 1), Span(2, 2)),
            PlacedItem("a", home(0, 0)),
            PlacedItem("z", home(3, 3)),
            PlacedItem("d", dock(0)),
        ),
    )

    // Occupancy

    @Test
    fun `a widget covers every cell of its rectangle`() {
        for (x in 1..2) for (y in 1..2) assertEquals("w", ws.at(home(x, y))?.key)
        assertNull(ws.at(home(3, 1)))
        assertNull(ws.at(home(1, 3)))
        assertNull(ws.at(home(1, 1, page = 1)))
    }

    @Test
    fun `isFree checks the whole footprint and the grid edge`() {
        assertTrue(ws.isFree(home(0, 1), Span(1, 3), size))
        assertFalse(ws.isFree(home(0, 1), Span(2, 1), size)) // clips the widget
        assertFalse(ws.isFree(home(3, 0), Span(2, 1), size)) // off the right edge
        assertFalse(ws.isFree(dock(1), Span(2, 1), size)) // the dock is single cells
        val w = ws.items.first()
        assertTrue(ws.isFree(home(2, 1), Span(2, 2), size, ignoring = w))
    }

    @Test
    fun `nearestEmpty finds room for the whole span`() {
        // No free 2x2 area on this page.
        assertNull(ws.nearestEmpty(home(1, 1), size, Span(2, 2)))
        // 1x3 column at x=0, rows 1..3.
        assertEquals(home(0, 1), ws.nearestEmpty(home(1, 1), size, Span(1, 3)))
        // Ignoring the widget itself, it fits where it is.
        assertEquals(home(1, 1), ws.nearestEmpty(home(1, 1), size, Span(2, 2), ignoring = ws.items.first()))
    }

    // Adding

    @Test
    fun `add puts a widget in the first area that fits, in reading order`() {
        val out = ws.add("n", Container.Home, size, Span(2, 1))!!
        assertEquals(home(1, 0), out.posOf("n"))
        assertEquals(Span(2, 1), out.spanOf("n"))
        out.assertNoOverlap()
    }

    @Test
    fun `add goes to a later page, then a new page, when no page has room`() {
        val big = Span(3, 3)
        val first = ws.add("n", Container.Home, size, big)!!
        assertEquals(home(0, 0, page = 1), first.posOf("n"))
        val second = first.add("m", Container.Home, size, big)!!
        assertEquals(home(0, 0, page = 2), second.posOf("m"))
    }

    @Test
    fun `add rejects a span bigger than a page or a widget in the dock`() {
        assertNull(ws.add("n", Container.Home, size, Span(5, 1)))
        assertNull(ws.add("n", Container.Dock, size, Span(2, 1)))
    }

    // Dropping

    @Test
    fun `a new icon dropped on a widget goes to the nearest free cell`() {
        val out = ws.drop("n", null, home(2, 2), size)!!
        // (3,2) and (2,3) are both one away; the upper row wins.
        assertEquals(home(3, 2), out.posOf("n"))
        assertEquals(home(1, 1), out.posOf("w"))
        out.assertNoOverlap()
    }

    @Test
    fun `an icon moved onto a widget goes beside it instead of swapping`() {
        val out = ws.drop("a", home(0, 0), home(1, 1), size)!!
        // Nearest free cell to (1,1): (1,0) and (0,1) are one away; the upper row wins.
        assertEquals(home(1, 0), out.posOf("a"))
        assertEquals(home(1, 1), out.posOf("w"))
        out.assertNoOverlap()
    }

    @Test
    fun `a widget moves to a free area, even one overlapping where it was`() {
        val out = ws.drop("w", home(1, 1), home(1, 2), size)!!
        assertEquals(home(1, 2), out.posOf("w"))
        assertEquals(Span(2, 2), out.spanOf("w"))
        out.assertNoOverlap()
    }

    @Test
    fun `a widget dropped on icons goes to the nearest area that fits`() {
        // (2,2) would cover "z" at (3,3). Nearest 2x2 that fits, counting its own area as
        // free: (2,1) and (1,2) are one away; the upper row wins.
        val out = ws.drop("w", home(1, 1), home(2, 2), size)!!
        assertEquals(home(2, 1), out.posOf("w"))
        out.assertNoOverlap()

        // With no other room on the page it stays where it was.
        val crowded = Workspace(
            listOf(PlacedItem("w", home(0, 0), Span(2, 2))) +
                size.positions(Container.Home).filterNot { it.x < 2 && it.y < 2 }.map { PlacedItem(it.toString(), it) },
        )
        assertEquals(home(0, 0), crowded.drop("w", home(0, 0), home(2, 2), size)!!.posOf("w"))
    }

    @Test
    fun `a new widget dropped on a full page is rejected`() {
        val full = Workspace(size.positions(Container.Home).filterNot { it == home(0, 0) }.map { PlacedItem(it.toString(), it) })
        assertNull(full.drop("n", null, home(0, 0), size, Span(2, 1)))
    }

    @Test
    fun `two widgets of the same size swap`() {
        val two = Workspace(listOf(PlacedItem("w1", home(0, 0), Span(2, 2)), PlacedItem("w2", home(2, 2), Span(2, 2))))
        val out = two.drop("w1", home(0, 0), home(2, 2), size)!!
        assertEquals(home(2, 2), out.posOf("w1"))
        assertEquals(home(0, 0), out.posOf("w2"))
    }

    @Test
    fun `widgets of different sizes don't swap`() {
        val two = Workspace(listOf(PlacedItem("w1", home(0, 0), Span(2, 1)), PlacedItem("w2", home(2, 2), Span(2, 2))))
        val out = two.drop("w1", home(0, 0), home(2, 2), size)!!
        assertEquals(home(2, 2), out.posOf("w2"))
        out.assertNoOverlap()
    }

    @Test
    fun `a widget can't leave the grid or go in the dock`() {
        assertNull(ws.drop("w", home(1, 1), home(3, 0), size))
        assertNull(ws.drop("w", home(1, 1), dock(1), size))
        assertNull(ws.drop("n", null, dock(1), size, Span(2, 1)))
    }

    @Test
    fun `a widget can move to a new page`() {
        val out = ws.drop("w", home(1, 1), home(0, 0, page = 1), size)!!
        assertEquals(home(0, 0, page = 1), out.posOf("w"))
        assertEquals(2, out.pageCount)
    }

    @Test
    fun `icons still swap with icons beside a widget`() {
        val out = ws.drop("a", home(0, 0), home(3, 3), size)!!
        assertEquals(home(3, 3), out.posOf("a"))
        assertEquals(home(0, 0), out.posOf("z"))
    }

    @Test
    fun `remove takes a widget off by its top-left cell`() {
        assertEquals(listOf("a", "z", "d"), ws.remove(home(1, 1)).items.map { it.key })
    }

    // Resizing

    @Test
    fun `resize grows into free cells and moves the top-left for left and top edges`() {
        val wider = ws.resize(home(1, 1), home(1, 1), Span(3, 2), size)!!
        assertEquals(Span(3, 2), wider.spanOf("w"))
        val leftward = ws.resize(home(1, 1), home(0, 1), Span(3, 2), size)!!
        assertEquals(home(0, 1), leftward.posOf("w"))
        leftward.assertNoOverlap()
    }

    @Test
    fun `resize is refused over another item, off the grid, or with no item there`() {
        assertNull(ws.resize(home(1, 1), home(1, 1), Span(3, 3), size)) // covers "z"
        assertNull(ws.resize(home(1, 1), home(0, 0), Span(2, 2), size)) // covers "a"
        assertNull(ws.resize(home(1, 1), home(1, 1), Span(4, 2), size)) // off the right
        assertNull(ws.resize(home(2, 2), home(2, 2), Span(1, 1), size)) // not a top-left
        assertNull(ws.resize(home(1, 1), home(1, 1, page = 1), Span(2, 2), size))
    }

    // Fitting to a smaller grid

    private val three = GridSize(homeColumns = 3, homeRows = 3, dockSlots = 3)

    @Test
    fun `fitTo keeps widgets that still fit`() {
        val layout = Workspace(listOf(PlacedItem("w", home(0, 0), Span(2, 2))))
        assertSame(layout, layout.fitTo(three))
    }

    @Test
    fun `fitTo moves a widget back inside, keeping its size`() {
        val layout = Workspace(listOf(PlacedItem("w", home(2, 2), Span(2, 2))))
        val out = layout.fitTo(three)
        assertEquals(home(1, 1), out.posOf("w"))
        assertEquals(Span(2, 2), out.spanOf("w"))
    }

    @Test
    fun `fitTo shrinks a too-big widget as far as the grid needs, not below its minimum`() {
        val layout = Workspace(listOf(PlacedItem("w", home(0, 0), Span(4, 2))))
        // Resizable down to 1 column: becomes 3 wide.
        assertEquals(Span(3, 2), layout.fitTo(three) { Span(1, 1) }.spanOf("w"))
    }

    @Test
    fun `fitTo shrinks to the minimum span when that's the only way to stay on the page`() {
        // A 3x2 widget at (1,0) on 4x4, icons down column 0 and along row 2. On 3x3 it must
        // shrink to 2 columns' width... but 2 rows high is all that's free, at (1,0).
        val layout = Workspace(
            listOf(PlacedItem("w", home(1, 0), Span(3, 2))) +
                listOf(home(0, 1), home(0, 2), home(1, 2), home(2, 2)).map { PlacedItem(it.toString(), it) },
        )
        // As wide as the grid allows (3x2) doesn't fit anywhere; the minimum (2x2) does.
        val out = layout.fitTo(three) { Span(2, 2) }
        assertEquals(home(1, 0), out.posOf("w"))
        assertEquals(Span(2, 2), out.spanOf("w"))
        out.assertNoOverlap()
    }

    @Test
    fun `fitTo moves a widget that can't shrink to a later page where it fits`() {
        val layout = Workspace(
            listOf(PlacedItem("w", home(2, 0), Span(2, 2))) +
                three.positions(Container.Home).filterNot { it == home(2, 0) || it == home(2, 1) }.map { PlacedItem(it.toString(), it) },
        )
        val out = layout.fitTo(three) { it.span }
        assertEquals(home(0, 0, page = 1), out.posOf("w"))
        assertEquals(Span(2, 2), out.spanOf("w"))
        out.assertNoOverlap()
    }

    @Test
    fun `fitTo overflow starts at the widget's own page, not page 0`() {
        val layout = Workspace(
            listOf(PlacedItem("w", home(2, 2, page = 1), Span(2, 2))) +
                three.positions(Container.Home, 1).filterNot { it == home(2, 2, page = 1) }.map { PlacedItem(it.toString(), it) },
        )
        // Page 0 is empty, but the widget stays with its page: it goes to the first page
        // from 1 on with room (a new page 2).
        val out = layout.fitTo(three) { it.span }
        assertEquals(home(0, 0, page = 2), out.posOf("w"))
    }

    @Test
    fun `fitTo squeezes a widget whose minimum is bigger than the grid`() {
        val layout = Workspace(listOf(PlacedItem("w", home(0, 0), Span(4, 4))))
        val out = layout.fitTo(three) { it.span }
        assertEquals(Span(3, 3), out.spanOf("w"))
    }

    @Test
    fun `fitTo re-places items that overlap an earlier one`() {
        // A corrupt layout: an icon stored inside a widget's area.
        val layout = Workspace(listOf(PlacedItem("w", home(0, 0), Span(2, 2)), PlacedItem("i", home(1, 1))))
        val out = layout.fitTo(size)
        assertEquals(home(0, 0), out.posOf("w"))
        assertEquals(home(2, 1), out.posOf("i"))
        out.assertNoOverlap()
    }

    @Test
    fun `removeEmptyPages renumbers widgets too`() {
        val layout = Workspace(listOf(PlacedItem("w", home(0, 0, page = 3), Span(2, 2))))
        val out = layout.removeEmptyPages()
        assertEquals(home(0, 0, page = 1), out.posOf("w"))
        assertEquals(Span(2, 2), out.spanOf("w"))
    }

    @Test
    fun `mapKeysNotNull keeps spans`() {
        assertEquals(Span(2, 2), ws.mapKeysNotNull { it.uppercase() }.items.first { it.key == "W" }.span)
    }
}
