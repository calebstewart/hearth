package art.calebstew.launcher.ui

import art.calebstew.launcher.ui.WidgetSelection.Held
import art.calebstew.launcher.ui.WidgetSelection.None
import art.calebstew.launcher.ui.WidgetSelection.Selected
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetSelectionTest {
    @Test
    fun `long-press then lift without moving selects with the menu`() {
        val held = None.onLongPress(7)
        assertEquals(Held(7), held)
        assertEquals(Selected(7, menu = true), held.onRelease(7, cancelled = false))
    }

    @Test
    fun `long-press then move is a drag, and nothing stays selected`() {
        val dragging = None.onLongPress(7).onDragStart()
        assertEquals(None, dragging)
        // The drag's gesture ends normally after the drop.
        assertEquals(None, dragging.onRelease(7, cancelled = false))
    }

    @Test
    fun `a cancelled long-press selects nothing`() {
        assertEquals(None, None.onLongPress(7).onRelease(7, cancelled = true))
    }

    @Test
    fun `pressing a handle hides the menu but keeps the handles`() {
        assertEquals(Selected(7, menu = false), Selected(7).onHandlePressed())
        assertEquals(Selected(7, menu = false), Selected(7, menu = false).onHandlePressed())
        assertEquals(None, None.onHandlePressed())
    }

    @Test
    fun `long-pressing another widget moves the selection to it`() {
        val held = Selected(7).onLongPress(8)
        assertEquals(Held(8), held)
        // A stale release for the first widget changes nothing.
        assertEquals(Held(8), held.onRelease(7, cancelled = false))
        assertEquals(Selected(8), held.onRelease(8, cancelled = false))
    }

    @Test
    fun `long-pressing the selected widget again picks it up`() {
        assertEquals(None, Selected(7, menu = false).onLongPress(7).onDragStart())
    }

    @Test
    fun `a release when nothing is held changes nothing`() {
        assertEquals(Selected(7), Selected(7).onRelease(7, cancelled = false))
        assertEquals(None, None.onRelease(7, cancelled = true))
    }

    @Test
    fun `a widget that is no longer shown is deselected`() {
        assertEquals(None, Selected(7).retain(setOf(8)))
        assertEquals(None, Held(7).retain(emptySet()))
        assertEquals(Selected(7), Selected(7).retain(setOf(7, 8)))
        assertEquals(None, None.retain(emptySet()))
    }
}
