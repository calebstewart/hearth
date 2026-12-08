package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class WorkspaceTest {
    private val size = GridSize(homeColumns = 3, homeRows = 2, dockSlots = 2)
    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)

    private val ws = Workspace(
        listOf(
            PlacedItem("a", home(0, 0)),
            PlacedItem("b", home(1, 0)),
            PlacedItem("d", dock(0)),
        ),
    )

    private fun Workspace<String>.layout() = items.associate { it.pos to it.key }

    @Test
    fun `moving to an empty cell moves the item`() {
        val out = ws.drop("a", home(0, 0), home(2, 1), size)!!
        assertEquals(mapOf(home(2, 1) to "a", home(1, 0) to "b", dock(0) to "d"), out.layout())
    }

    @Test
    fun `dropping on an occupied cell swaps`() {
        val out = ws.drop("a", home(0, 0), home(1, 0), size)!!
        assertEquals(mapOf(home(1, 0) to "a", home(0, 0) to "b", dock(0) to "d"), out.layout())
    }

    @Test
    fun `items can move between home and dock, swapping across containers`() {
        val out = ws.drop("d", dock(0), home(0, 0), size)!!
        assertEquals(mapOf(home(0, 0) to "d", dock(0) to "a", home(1, 0) to "b"), out.layout())
    }

    @Test
    fun `new item on an empty cell is added`() {
        val out = ws.drop("n", null, home(2, 0), size)!!
        assertEquals("n", out.at(home(2, 0))?.key)
        assertEquals(4, out.items.size)
    }

    @Test
    fun `new item on an occupied cell goes to the nearest empty cell`() {
        val out = ws.drop("n", null, home(1, 0), size)!!
        // (2,0) and (1,1) are both distance 1; top row wins.
        assertEquals("n", out.at(home(2, 0))?.key)
        assertEquals("b", out.at(home(1, 0))?.key)
    }

    @Test
    fun `new item is rejected when the container is full`() {
        val full = ws.drop("e", null, dock(1), size)!!
        assertNull(full.drop("n", null, dock(0), size))
    }

    @Test
    fun `dropping in place is a no-op and out of bounds is rejected`() {
        assertSame(ws, ws.drop("a", home(0, 0), home(0, 0), size))
        assertNull(ws.drop("a", home(0, 0), home(5, 5), size))
        assertNull(ws.drop("a", home(0, 0), dock(2), size))
    }

    @Test
    fun `a stale source position is treated as a new item`() {
        // "z" claims to come from (0,0), but "a" is there: don't move "a".
        val out = ws.drop("z", home(0, 0), home(2, 0), size)!!
        assertEquals("a", out.at(home(0, 0))?.key)
        assertEquals("z", out.at(home(2, 0))?.key)
    }

    @Test
    fun `add fills the first free position in reading order`() {
        assertEquals(home(2, 0), ws.add("n", Container.Home, size)!!.items.last().pos)
        assertEquals(dock(1), ws.add("n", Container.Dock, size)!!.items.last().pos)
    }

    @Test
    fun `fitTo keeps a layout that already fits`() {
        assertSame(ws, ws.fitTo(size))
    }

    @Test
    fun `fitTo moves out-of-bounds items to the nearest free cell`() {
        val layout = Workspace(
            listOf(
                PlacedItem("kept", home(0, 0)),
                PlacedItem("right", home(4, 0)),
                PlacedItem("corner", home(4, 4)),
                PlacedItem("dock", dock(4)),
            ),
        )
        val small = GridSize(homeColumns = 4, homeRows = 4, dockSlots = 4)

        val out = layout.fitTo(small).layout()

        assertEquals(
            mapOf(home(0, 0) to "kept", home(3, 0) to "right", home(3, 3) to "corner", dock(3) to "dock"),
            out,
        )
    }

    @Test
    fun `fitTo resolves collisions and drops items with no room`() {
        // Two items clamp onto the same cell; one dock item has nowhere to go.
        val layout = Workspace(
            listOf(
                PlacedItem("a", home(3, 0)),
                PlacedItem("b", home(4, 0)),
                PlacedItem("d0", dock(0)),
                PlacedItem("d3", dock(3)),
                PlacedItem("d4", dock(4)),
            ),
        )
        val small = GridSize(homeColumns = 3, homeRows = 1, dockSlots = 2)

        val out = layout.fitTo(small)

        assertEquals("a", out.at(home(2, 0))?.key)
        assertEquals("b", out.at(home(1, 0))?.key)
        assertEquals(listOf("d0", "d3"), out.inContainer(Container.Dock).sortedBy { it.pos.x }.map { it.key })
        assertNull(out.items.firstOrNull { it.key == "d4" })
    }

    @Test
    fun `removeAll drops every placement of a key`() {
        val twice = ws.drop("a", null, home(2, 1), size)!!
        assertEquals(listOf("b", "d"), twice.removeAll { it == "a" }.items.map { it.key })
    }

    // Pages

    /** Page 0 full, page 1 with one free cell at (2,1). */
    private val paged = Workspace(
        size.positions(Container.Home, 0).mapIndexed { i, pos -> PlacedItem("p0-$i", pos) } +
            size.positions(Container.Home, 1).dropLast(1).mapIndexed { i, pos -> PlacedItem("p1-$i", pos) },
    )

    @Test
    fun `page count covers the highest page and is at least one`() {
        assertEquals(1, Workspace<String>().pageCount)
        assertEquals(1, Workspace(listOf(PlacedItem("d", dock(0)))).pageCount)
        assertEquals(2, paged.pageCount)
    }

    @Test
    fun `dropping a new item on a full page does not spill onto another page`() {
        assertNull(paged.drop("n", null, home(1, 1, page = 0), size))
    }

    @Test
    fun `nearest empty cell is searched on the target page only`() {
        val out = paged.drop("n", null, home(0, 0, page = 1), size)!!
        assertEquals("n", out.at(home(2, 1, page = 1))?.key)
        assertEquals(paged.items.size + 1, out.items.size)
    }

    @Test
    fun `items move and swap between pages`() {
        val moved = ws.drop("a", home(0, 0), home(1, 1, page = 1), size)!!
        assertEquals("a", moved.at(home(1, 1, page = 1))?.key)
        assertNull(moved.at(home(0, 0)))

        val swapped = moved.drop("b", home(1, 0), home(1, 1, page = 1), size)!!
        assertEquals("b", swapped.at(home(1, 1, page = 1))?.key)
        assertEquals("a", swapped.at(home(1, 0))?.key)
    }

    @Test
    fun `dropping past the last page creates a new page`() {
        val out = ws.drop("a", home(0, 0), home(0, 0, page = 1), size)!!
        assertEquals(2, out.pageCount)
        assertEquals("a", out.at(home(0, 0, page = 1))?.key)
    }

    @Test
    fun `positions on the same cell of different pages are distinct`() {
        val out = ws.drop("n", null, home(0, 0, page = 1), size)!!
        assertEquals("a", out.at(home(0, 0))?.key)
        assertEquals("n", out.at(home(0, 0, page = 1))?.key)
    }

    @Test
    fun `dock positions are not on a page`() {
        assertNull(ws.drop("n", null, ItemPos(Container.Dock, 1, page = 1), size))
        assertNull(ws.drop("n", null, home(0, 0, page = -1), size))
    }

    @Test
    fun `add fills pages in order and starts a new page when all are full`() {
        assertEquals(home(2, 1, page = 1), paged.add("n", Container.Home, size)!!.items.last().pos)
        val full = paged.add("n", Container.Home, size)!!
        assertEquals(home(0, 0, page = 2), full.add("m", Container.Home, size)!!.items.last().pos)
    }

    @Test
    fun `removeEmptyPages closes gaps but always keeps page 0`() {
        val gappy = Workspace(
            listOf(
                PlacedItem("one", home(1, 1, page = 1)),
                PlacedItem("three", home(0, 0, page = 3)),
                PlacedItem("d", dock(0)),
            ),
        )
        assertEquals(1, gappy.pageAfterRemovingEmpty(1))
        assertEquals(2, gappy.pageAfterRemovingEmpty(3))

        val out = gappy.removeEmptyPages()

        // Page 0 is empty but stays; page 2 goes, and page 3 becomes page 2.
        assertEquals(
            mapOf(home(1, 1, page = 1) to "one", home(0, 0, page = 2) to "three", dock(0) to "d"),
            out.layout(),
        )
        assertSame(out, out.removeEmptyPages())
        assertEquals(1, Workspace<String>().removeEmptyPages().pageCount)
    }

    @Test
    fun `removeEmptyPages copes with a huge stored page index`() {
        val corrupt = Workspace(listOf(PlacedItem("far", home(0, 0, page = Int.MAX_VALUE))))
        assertEquals(mapOf(home(0, 0, page = 1) to "far"), corrupt.removeEmptyPages().layout())
    }

    @Test
    fun `moving the last item off a page then cleaning up removes that page`() {
        val twoPages = Workspace(listOf(PlacedItem("a", home(0, 0)), PlacedItem("b", home(0, 0, page = 1))))
        val out = twoPages.drop("b", home(0, 0, page = 1), home(1, 0), size)!!.removeEmptyPages()
        assertEquals(1, out.pageCount)
        assertEquals(mapOf(home(0, 0) to "a", home(1, 0) to "b"), out.layout())
    }

    @Test
    fun `fitTo stays on the item's page and overflows to the first free cell`() {
        val layout = Workspace(
            listOf(
                PlacedItem("right", home(4, 0, page = 1)),
                PlacedItem("kept", home(0, 0, page = 1)),
            ),
        )
        assertEquals(home(2, 0, page = 1), layout.fitTo(size).items.first { it.key == "right" }.pos)

        // A full page 0 with an out-of-bounds straggler: it goes to a new page, not lost.
        val crowded = Workspace(
            size.positions(Container.Home).map { PlacedItem(it.toString(), it) } + PlacedItem("extra", home(5, 5)),
        )
        assertEquals(home(0, 0, page = 1), crowded.fitTo(size).items.first { it.key == "extra" }.pos)
    }

    // Stored format

    @Test
    fun `version 1 layouts migrate to page 0`() {
        val v1 = "Home\t1\t2\tapp-a\nDock\t3\t0\tapp-d\nbroken line\nHome\tx\t0\tapp-z"
        val out = WorkspaceFormat.decode(v1, version = 1) { it }
        assertEquals(mapOf(home(1, 2) to "app-a", dock(3) to "app-d"), out.layout())
    }

    @Test
    fun `current format round-trips pages`() {
        val layout = Workspace(
            listOf(PlacedItem("a", home(1, 0)), PlacedItem("b", home(2, 1, page = 3)), PlacedItem("d", dock(1))),
        )
        val text = WorkspaceFormat.encode(layout) { it }
        assertEquals(layout, WorkspaceFormat.decode(text, WorkspaceFormat.CURRENT) { it })
    }

    @Test
    fun `decoding skips unknown keys and bad pages`() {
        val text = "Home\t0\t0\t0\tkeep\nHome\t-1\t0\t0\tnegative\nHome\t0\t1\t0\tunknown\nDock\t2\t1\t0\tdock"
        val out = WorkspaceFormat.decode(text, WorkspaceFormat.CURRENT) { it.takeUnless { k -> k == "unknown" } }
        // Dock items are always on page 0, whatever was stored.
        assertEquals(mapOf(home(0, 0) to "keep", dock(1) to "dock"), out.layout())
    }
}
