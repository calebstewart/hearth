package art.calebstew.launcher.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** No drop ever puts a widget (or a widget placeholder) in the dock (#100). */
class DockWidgetTest {
    private val size = GridSize(homeColumns = 4, homeRows = 4, dockSlots = 3)
    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)
    private fun app(name: String) = StoredItem.App("com.example.$name/.Main", 0)

    private val rules = object : FolderRules<StoredItem> {
        override fun childrenOf(key: StoredItem) = (key as? StoredItem.Folder)?.children
        override fun withChildren(folder: StoredItem, children: List<StoredItem>) = (folder as StoredItem.Folder).copy(children = children)
        override fun newFolder(id: Long, children: List<StoredItem>) = StoredItem.Folder(id, "", children)
        override fun folderId(key: StoredItem) = (key as? StoredItem.Folder)?.id
        override fun mayGoInFolder(key: StoredItem) = key is StoredItem.App || key is StoredItem.Shortcut
        override fun isSame(a: StoredItem, b: StoredItem) = a.isSameItem(b)
    }

    private val widget = StoredItem.Widget(7, "com.example.w/.Small", 0)
    private val pending = StoredItem.PendingWidget("com.example.w/.Small", 0)
    private val opaqueWidget = StoredItem.Opaque(
        JSONObject().put("container", "Home").put("page", 0).put("x", 1).put("y", 2)
            .put("item", JSONObject().put("kind", "widget").put("provider", "com.example.w/.Future").put("user", 0)).toString(),
    )
    private val wideUnknown = StoredItem.Opaque("""{"item":{"kind":"newer"}}""", spanX = 2, spanY = 1)
    private val dockApp = app("dock0")

    /** Page 0 full, with 1×1 widgets and placeholders among apps; page 1 with room; a full dock. */
    private val layout: Workspace<StoredItem> = run {
        val special = mapOf(home(1, 1) to widget, home(2, 1) to pending, home(1, 2) to opaqueWidget)
        val items = ArrayList<PlacedItem<StoredItem>>()
        for (y in 0 until 4) for (x in 0 until 4) {
            val pos = home(x, y)
            when {
                pos in special -> items += PlacedItem(special.getValue(pos), pos, Span.ONE)
                pos == home(2, 2) -> items += PlacedItem(wideUnknown, pos, Span(2, 1))
                pos == home(3, 2) -> Unit
                else -> items += PlacedItem(app("h$x$y"), pos)
            }
        }
        items += PlacedItem(widget.copy(appWidgetId = 8), home(0, 0, page = 1), Span.ONE)
        items += PlacedItem(pending.copy(provider = "com.example.w/.Other"), home(1, 0, page = 1), Span.ONE)
        items += PlacedItem(app("p1"), home(2, 0, page = 1))
        items += PlacedItem(dockApp, dock(0))
        items += PlacedItem(app("dock1"), dock(1))
        items += PlacedItem(StoredItem.Folder(1, "", listOf(app("f1"), app("f2"))), dock(2))
        Workspace(items)
    }

    private fun Workspace<StoredItem>.drop(key: StoredItem, origin: ItemOrigin, to: ItemPos, intoFolder: Boolean = false, reflow: Boolean = false, span: Span = Span.ONE) =
        checkedDrop(key, origin, to, size, rules, intoFolder, span, reflow) { it.mayDock }

    private fun Workspace<StoredItem>.assertNoWidgetInDock(what: String) {
        val bad = inContainer(Container.Dock).filterNot { it.key.mayDock }
        assertTrue("$what put ${bad.map { it.key }} in the dock", bad.isEmpty())
    }

    @Test
    fun `only icons may be in the dock`() {
        assertFalse(widget.mayDock)
        assertFalse(pending.mayDock)
        assertFalse(opaqueWidget.mayDock)
        assertFalse(wideUnknown.mayDock)
        assertTrue(app("a").mayDock)
        assertTrue(StoredItem.Shortcut("p", "s", 0).mayDock)
        assertTrue(StoredItem.Folder(1, "", listOf(app("a"), app("b"))).mayDock)
        assertTrue(StoredItem.Opaque("""{"item":{"kind":"newer"}}""").mayDock)
        assertTrue(StoredItem.Opaque("not json").mayDock)
    }

    @Test
    fun `a dock app dropped on a 1x1 widget on a full page doesn't swap it into the dock`() {
        for (pos in listOf(home(1, 1), home(2, 1), home(1, 2))) {
            for (reflow in listOf(false, true)) {
                assertNull("onto $pos (reflow $reflow)", layout.drop(dockApp, ItemOrigin.Placed(dock(0)), pos, reflow = reflow))
            }
        }
    }

    @Test
    fun `with room on the page, it goes to the nearest free cell and the widget stays`() {
        val out = layout.drop(dockApp, ItemOrigin.Placed(dock(0)), home(0, 0, page = 1))!!
        assertEquals(widget.copy(appWidgetId = 8), out.at(home(0, 0, page = 1))?.key)
        assertEquals(home(0, 1, page = 1), out.items.single { it.key == dockApp }.pos)
        assertNull(out.at(dock(0)))
    }

    @Test
    fun `apps still swap between the dock and home`() {
        val out = layout.drop(dockApp, ItemOrigin.Placed(dock(0)), home(0, 1))!!
        assertEquals(app("h01"), out.at(dock(0))?.key)
        assertEquals(dockApp, out.at(home(0, 1))?.key)
    }

    @Test
    fun `a widget already stored in the dock can still be moved out of it`() {
        val stored = Workspace(listOf(PlacedItem<StoredItem>(widget, dock(1)), PlacedItem(app("a"), dock(0))))
        assertFalse(Workspace<StoredItem>().putsUndockableInDock(Workspace(listOf(PlacedItem(app("a"), dock(0)))), { it.mayDock }))
        assertTrue(Workspace<StoredItem>().putsUndockableInDock(stored, { it.mayDock }))
        assertFalse(stored.putsUndockableInDock(stored, { it.mayDock }))
        val out = stored.drop(widget, ItemOrigin.Placed(dock(1)), home(0, 0))!!
        assertEquals(widget, out.at(home(0, 0))?.key)
    }

    @Test
    fun `no drop, swap or reflow ends with a widget in the dock`() {
        val sources = layout.items.map { it.key to ItemOrigin.Placed(it.pos) as ItemOrigin } +
            listOf(app("f1") to ItemOrigin.InFolder(dock(2), 0), app("new") to ItemOrigin.New, widget.copy(appWidgetId = 9) to ItemOrigin.New)
        val targets = (0..2).flatMap { size.positions(Container.Home, it) } + size.positions(Container.Dock)
        var accepted = 0
        for ((key, origin) in sources) for (to in targets) for (intoFolder in listOf(false, true)) for (reflow in listOf(false, true)) {
            // The drop rules themselves keep widgets out, not only checkedDrop's outcome check.
            layout.dropItem(key, origin, to, size, rules, intoFolder, Span.ONE, reflow) { it.mayDock }
                ?.assertNoWidgetInDock("unchecked: $key from $origin to $to (folder $intoFolder, reflow $reflow)")
            val out = layout.drop(key, origin, to, intoFolder, reflow) ?: continue
            accepted++
            out.assertNoWidgetInDock("$key from $origin to $to (folder $intoFolder, reflow $reflow)")
        }
        assertTrue(accepted > 0)
    }
}
