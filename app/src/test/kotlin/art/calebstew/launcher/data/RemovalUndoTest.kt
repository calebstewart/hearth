package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Polish batch (#128) layout rules: undo after *Remove*, *Add to home screen* on the page
 * last shown, and *Move to page N*.
 */
class RemovalUndoTest {
    private val size = GridSize(homeColumns = 2, homeRows = 2, dockSlots = 3)
    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)
    private fun app(name: String) = StoredItem.App("com.example.$name/.Main", 0)
    private fun folder(id: Long, vararg children: StoredItem, name: String = "") = StoredItem.Folder(id, name, children.toList())
    private fun ws(vararg items: Pair<ItemPos, StoredItem>) = Workspace(items.map { (pos, key) -> PlacedItem(key, pos) })
    private fun Workspace<StoredItem>.layout() = items.associate { it.pos to it.key }

    /** As LauncherPrefs tidies every change. */
    private fun Workspace<StoredItem>.tidy() = collapseFolders(rules).removeEmptyPages()

    private val rules = object : FolderRules<StoredItem> {
        override fun childrenOf(key: StoredItem) = (key as? StoredItem.Folder)?.children
        override fun withChildren(folder: StoredItem, children: List<StoredItem>) = (folder as StoredItem.Folder).copy(children = children)
        override fun newFolder(id: Long, children: List<StoredItem>) = StoredItem.Folder(id, "", children)
        override fun folderId(key: StoredItem) = (key as? StoredItem.Folder)?.id
        override fun mayGoInFolder(key: StoredItem) = key is StoredItem.App || key is StoredItem.Shortcut
        override fun isSame(a: StoredItem, b: StoredItem) = a.isSameItem(b)
    }

    private val a = app("a")
    private val b = app("b")
    private val c = app("c")
    private val d = app("d")

    /** Remove at [pos] as the view model does, then undo: the layout before, after, and restored. */
    private fun Workspace<StoredItem>.removeAndUndo(pos: ItemPos, between: (Workspace<StoredItem>) -> Workspace<StoredItem> = { it }): Workspace<StoredItem>? {
        val removal = removalAt(pos)!!
        val after = between(remove(pos).tidy())
        return after.restoreRemoval(removal, size, rules)?.tidy()
    }

    // Undo after Remove

    @Test
    fun `a removed icon goes back to its own cell`() {
        val layout = ws(home(0, 0) to a, home(1, 1) to b, dock(2) to c)
        assertEquals(layout.layout(), layout.removeAndUndo(home(1, 1))!!.layout())
        assertEquals(layout.layout(), layout.removeAndUndo(dock(2))!!.layout())
    }

    @Test
    fun `a removed folder comes back whole, with its name`() {
        val f = folder(4, a, b, name = "Games")
        val layout = ws(home(1, 0) to f, home(0, 0) to c)
        assertEquals(layout.layout(), layout.removeAndUndo(home(1, 0))!!.layout())
        assertEquals(listOf(a, b), layout.removalAt(home(1, 0))!!.restoredKeys(rules))
    }

    @Test
    fun `removing the last icon of a page brings the page back, with the later pages after it`() {
        val layout = ws(home(0, 0) to a, home(1, 1, page = 1) to b, home(0, 0, page = 2) to c)
        val removal = layout.removalAt(home(1, 1, page = 1))!!
        assertTrue(removal.pageEmptied)
        // The page went: c moved down to page 1.
        val after = layout.remove(home(1, 1, page = 1)).tidy()
        assertEquals(home(0, 0, page = 1), after.items.single { it.key == c }.pos)
        assertEquals(layout.layout(), after.restoreRemoval(removal, size, rules)!!.tidy().layout())
    }

    @Test
    fun `the last page's only icon comes back on its own page`() {
        val layout = ws(home(0, 0) to a, home(1, 0, page = 1) to b)
        assertEquals(layout.layout(), layout.removeAndUndo(home(1, 0, page = 1))!!.layout())
        // Page 0 never goes, so its last icon doesn't empty a page.
        assertFalse(ws(home(0, 0) to a).removalAt(home(0, 0))!!.pageEmptied)
    }

    @Test
    fun `a cell taken since puts it in the nearest free one on that page, or the first free anywhere`() {
        val layout = ws(home(0, 0) to a, home(1, 0) to b)
        val near = layout.removeAndUndo(home(1, 0)) { it.add(c, Container.Home, size)!! }!!
        assertEquals(c, near.at(home(1, 0))!!.key)
        assertEquals(home(1, 1), near.items.single { it.key == b }.pos)

        val full = ws(home(0, 0) to a, home(1, 0) to b, home(0, 1) to c, home(1, 1) to d)
        val elsewhere = full.removeAndUndo(home(1, 1)) { it.add(app("e"), Container.Home, size)!! }!!
        assertEquals(home(0, 0, page = 1), elsewhere.items.single { it.key == d }.pos)
    }

    @Test
    fun `a dock slot taken since puts it in another free slot, and not at all when the dock is full`() {
        val layout = ws(dock(0) to a, dock(1) to b)
        val moved = layout.removeAndUndo(dock(1)) { it.add(c, Container.Dock, size)!! }!!
        assertEquals(dock(2), moved.items.single { it.key == b }.pos)
        val full = ws(dock(0) to a, dock(1) to b, dock(2) to c)
        assertNull(full.removeAndUndo(dock(2)) { it.add(d, Container.Dock, size)!! })
    }

    @Test
    fun `an icon taken out of a folder goes back in at its old index`() {
        val f = folder(3, a, b, c)
        val layout = ws(home(1, 1) to f)
        val origin = ItemOrigin.InFolder(home(1, 1), 1)
        val removal = layout.removalFromFolder(origin, b, rules)!!
        assertEquals(listOf(b), removal.restoredKeys(rules))
        val after = layout.removeFromFolder(origin, b, rules)!!.tidy()
        assertEquals(mapOf(home(1, 1) to folder(3, a, c)), after.layout())
        assertEquals(layout.layout(), after.restoreRemoval(removal, size, rules)!!.tidy().layout())
        // The folder moved meanwhile: found by its id.
        val moved = after.drop(folder(3, a, c), home(1, 1), home(0, 0), size)!!
        assertEquals(mapOf(home(0, 0) to f), moved.restoreRemoval(removal, size, rules)!!.layout())
    }

    @Test
    fun `a folder that turned back into its last icon comes back as it was`() {
        val f = folder(3, a, b, name = "Pair")
        val layout = ws(home(1, 1) to f, dock(0) to c)
        val origin = ItemOrigin.InFolder(home(1, 1), 0)
        val removal = layout.removalFromFolder(origin, a, rules)!!
        val after = layout.removeFromFolder(origin, a, rules)!!.tidy()
        assertEquals(mapOf(home(1, 1) to b, dock(0) to c), after.layout())
        assertEquals(layout.layout(), after.restoreRemoval(removal, size, rules)!!.tidy().layout())
        // That icon moved away since: nothing to put it back into.
        val moved = after.drop(b, home(1, 1), home(0, 0), size)!!
        assertNull(moved.restoreRemoval(removal, size, rules))
    }

    @Test
    fun `an icon isn't put back into a folder that has it again`() {
        val layout = ws(home(0, 0) to folder(3, a, b, c))
        val origin = ItemOrigin.InFolder(home(0, 0), 2)
        val removal = layout.removalFromFolder(origin, c, rules)!!
        val again = ws(home(0, 0) to folder(3, a, c, b))
        assertNull(again.restoreRemoval(removal, size, rules))
        // Nor is anything recorded for an item that isn't there.
        assertNull(layout.removalFromFolder(origin, a, rules))
        assertNull(layout.removalAt(home(1, 1)))
    }

    // Undo with shortcuts that can't be pinned again (#164)

    private fun shortcut(id: String) = StoredItem.Shortcut("com.example.s", id, 0)

    @Test
    fun `a shortcut that can't be pinned again isn't put back`() {
        val s = shortcut("s")
        val layout = ws(home(0, 0) to s, home(1, 0) to folder(3, a, s))
        assertNull(layout.removalAt(home(0, 0))!!.without(setOf(s), rules))
        // Nor one taken out of a folder.
        assertNull(layout.removalFromFolder(ItemOrigin.InFolder(home(1, 0), 1), s, rules)!!.without(setOf(s), rules))
        // Nothing dropped: as it was.
        val removal = layout.removalAt(home(0, 0))!!
        assertTrue(removal.without(emptySet(), rules) === removal)
        assertTrue(removal.without(setOf(a), rules) === removal)
    }

    @Test
    fun `a folder comes back without the shortcuts that can't be pinned again`() {
        val s = shortcut("s")
        val t = shortcut("t")
        val layout = ws(home(1, 0) to folder(4, a, s, b, name = "Mixed"), home(0, 0) to c)
        val after = layout.remove(home(1, 0)).tidy()
        val kept = layout.removalAt(home(1, 0))!!.without(setOf(s), rules)!!
        assertEquals(listOf(a, b), kept.restoredKeys(rules))
        assertEquals(mapOf(home(1, 0) to folder(4, a, b, name = "Mixed"), home(0, 0) to c), after.restoreRemoval(kept, size, rules)!!.tidy().layout())

        // One item left: the folder turns back into it.
        val pair = ws(home(1, 0) to folder(5, a, s))
        val one = pair.removalAt(home(1, 0))!!.without(setOf(s), rules)!!
        assertEquals(mapOf(home(1, 0) to a), pair.remove(home(1, 0)).tidy().restoreRemoval(one, size, rules)!!.tidy().layout())

        // None left: not put back.
        assertNull(ws(home(1, 0) to folder(6, s, t)).removalAt(home(1, 0))!!.without(setOf(s, t), rules))
    }

    // Add to home screen: the page last shown

    @Test
    fun `add to home goes on the page shown if it has room, otherwise the first free cell`() {
        val layout = ws(home(0, 0) to a, home(0, 0, page = 1) to b)
        assertEquals(home(1, 0, page = 1), layout.addOnPage(c, 1, size)!!.items.last().pos)
        assertEquals(home(1, 0, page = 0), layout.addOnPage(c, 0, size)!!.items.last().pos)
        // Page 1 full: the first free cell from the first page.
        val full = ws(home(0, 0, 1) to a, home(1, 0, 1) to b, home(0, 1, 1) to c, home(1, 1, 1) to d)
        assertEquals(home(0, 0, page = 0), full.addOnPage(app("e"), 1, size)!!.items.last().pos)
        // A page that doesn't exist (the spare page of a drag) isn't preferred.
        assertEquals(home(1, 0, page = 0), layout.addOnPage(c, 2, size)!!.items.last().pos)
        assertEquals(home(1, 0, page = 0), layout.addOnPage(c, -1, size)!!.items.last().pos)
    }

    // Move to page N

    @Test
    fun `move to page puts the icon in that page's first free cell, or on a new page`() {
        val layout = ws(home(1, 1) to a, home(0, 0, page = 1) to b)
        assertEquals(mapOf(home(1, 0, 1) to a, home(0, 0, 1) to b), layout.moveToPage(home(1, 1), 1, size)!!.layout())
        assertEquals(mapOf(home(0, 0, 2) to a, home(0, 0, 1) to b), layout.moveToPage(home(1, 1), 2, size)!!.layout())
        // Its own page, a page past the new one, nothing there, or the dock: refused.
        assertNull(layout.moveToPage(home(1, 1), 0, size))
        assertNull(layout.moveToPage(home(1, 1), 3, size))
        assertNull(layout.moveToPage(home(0, 1), 1, size))
        assertNull(ws(dock(0) to a).moveToPage(dock(0), 0, size))
        // A full page.
        val full = ws(home(0, 0) to a, home(0, 0, 1) to b, home(1, 0, 1) to c, home(0, 1, 1) to d, home(1, 1, 1) to app("e"))
        assertNull(full.moveToPage(home(0, 0), 1, size))
    }
}
