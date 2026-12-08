package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class WorkspaceTest {
    private val size = GridSize(homeColumns = 3, homeRows = 2, dockSlots = 2)
    private fun home(x: Int, y: Int) = ItemPos(Container.Home, x, y)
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
    fun `removeAll drops every placement of a key`() {
        val twice = ws.drop("a", null, home(2, 1), size)!!
        assertEquals(listOf("b", "d"), twice.removeAll { it == "a" }.items.map { it.key })
    }
}
