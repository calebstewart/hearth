package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Placing a widget dragged out of the picker, once it is bound ([Workspace.addNear]). */
class AddNearTest {
    private val size = GridSize(homeColumns = 4, homeRows = 4, dockSlots = 4)
    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)

    private fun Workspace<String>.placed(key: String) = items.single { it.key == key }

    @Test
    fun `a free drop position is used as is`() {
        val ws = Workspace(listOf(PlacedItem("a", home(0, 0))))
        val out = ws.addNear("w", home(1, 2), size, Span(2, 2))!!
        assertEquals(PlacedItem("w", home(1, 2), Span(2, 2)), out.placed("w"))
        assertEquals(2, out.items.size)
    }

    @Test
    fun `taken meanwhile, it goes to the nearest free area on that page`() {
        val ws = Workspace(listOf(PlacedItem("a", home(0, 0))))
        val out = ws.addNear("w", home(0, 0), size, Span(2, 1))!!
        assertEquals(home(1, 0), out.placed("w").pos)
    }

    @Test
    fun `a full page sends it to the next page with room`() {
        val full = (0 until 4).flatMap { y -> (0 until 4).map { x -> PlacedItem("$x$y", home(x, y)) } }
        val out = Workspace(full).addNear("w", home(1, 1), size, Span(2, 2))!!
        assertEquals(home(0, 0, page = 1), out.placed("w").pos)
    }

    @Test
    fun `a position past the grid is pulled back inside it`() {
        // The grid shrank while the widget was being set up.
        val out = Workspace<String>().addNear("w", home(5, 6), size, Span(2, 2))!!
        assertEquals(home(2, 2), out.placed("w").pos)
    }

    @Test
    fun `a span bigger than the grid is clamped`() {
        val out = Workspace<String>().addNear("w", home(0, 0), size, Span(6, 2))!!
        assertEquals(Span(4, 2), out.placed("w").span)
    }

    @Test
    fun `the spare page after the last can be dropped on, but no further`() {
        val ws = Workspace(listOf(PlacedItem("a", home(0, 0))))
        assertEquals(home(0, 0, page = 1), ws.addNear("w", home(0, 0, page = 1), size, Span.ONE)!!.placed("w").pos)
        // Pages removed meanwhile: lands on the page after the last, not leaving a gap.
        assertEquals(home(3, 3, page = 1), ws.addNear("w", home(3, 3, page = 7), size, Span.ONE)!!.placed("w").pos)
    }

    @Test
    fun `negative positions are kept on the grid`() {
        val out = Workspace<String>().addNear("w", home(-2, -1, page = -3), size, Span.ONE)!!
        assertEquals(home(0, 0, page = 0), out.placed("w").pos)
    }

    @Test
    fun `an empty grid can't take anything`() {
        assertNull(Workspace<String>().addNear("w", home(0, 0), GridSize(0, 0, 0), Span.ONE))
    }
}
