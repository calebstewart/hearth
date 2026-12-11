package art.calebstew.launcher.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutRestoreTest {
    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)
    private fun app(name: String, user: Long) = StoredItem.App("com.example.$name/.Main", user)

    private fun adopt(vararg items: PlacedItem<StoredItem>, unplaced: List<String> = emptyList(), from: Long? = 0, to: Long = 0) =
        LayoutRestore.adopt(StoredLayout(Workspace(items.toList()), unplaced), from, to)

    @Test
    fun `widgets keep their id only where asked, and each id only once`() {
        val bound = StoredItem.Widget(7, "com.example.clock/.Clock", 0)
        val gone = StoredItem.Widget(8, "com.example.clock/.Clock", 0)
        val layout = StoredLayout(
            Workspace(
                listOf(
                    PlacedItem(bound, home(0, 0)),
                    PlacedItem(gone, home(2, 0)),
                    // The same id again: never two entries for one widget.
                    PlacedItem(bound, home(0, 2)),
                ),
            ),
        )
        val out = LayoutRestore.adopt(layout, from = 0, to = 0, keepWidget = { it.appWidgetId == 7 }).workspace
        assertEquals(
            listOf(bound, StoredItem.PendingWidget(gone.provider, 0), StoredItem.PendingWidget(bound.provider, 0)),
            out.items.map { it.key },
        )
        // By default (another install's layout) none is kept.
        assertTrue(LayoutRestore.adopt(layout, from = 0, to = 0).workspace.items.all { it.key is StoredItem.PendingWidget })
    }

    @Test
    fun `the main profile's entries move to this device's main profile`() {
        val out = adopt(
            PlacedItem(app("a", user = 5), home(0, 0)),
            PlacedItem(StoredItem.Shortcut("com.android.chrome", "s1", 5), dock(1)),
            from = 5,
            to = 0,
        ).workspace
        assertEquals(
            listOf(app("a", user = 0), StoredItem.Shortcut("com.android.chrome", "s1", 0)),
            out.items.map { it.key },
        )
        assertEquals(listOf(home(0, 0), dock(1)), out.items.map { it.pos })
    }

    @Test
    fun `other profiles keep their serial, for reconcile to resolve or drop`() {
        val out = adopt(PlacedItem(app("work", user = 10), home(0, 0)), from = 0, to = 0).workspace
        assertEquals(app("work", user = 10), out.items.single().key)
    }

    @Test
    fun `another profile whose serial is this device's main profile's never becomes a main profile item`() {
        // Old main 0, old work 10; here the main profile is 10.
        val out = adopt(
            PlacedItem(app("personal", user = 0), home(0, 0)),
            PlacedItem(app("work", user = 10), home(1, 0)),
            from = 0,
            to = 10,
        ).workspace
        assertEquals(listOf(app("personal", user = 10), app("work", user = LayoutRestore.NO_PROFILE)), out.items.map { it.key })
    }

    @Test
    fun `an unrecorded main profile is taken to be the system user's`() {
        val out = adopt(PlacedItem(app("a", user = 0), home(0, 0)), from = null, to = 7).workspace
        assertEquals(app("a", user = 7), out.items.single().key)
    }

    @Test
    fun `widgets become widgets to add again, keeping place, span, provider and profile`() {
        val widget = PlacedItem<StoredItem>(StoredItem.Widget(42, "com.example.clock/.Clock", 3), home(1, 2, page = 1), Span(3, 2))
        val out = adopt(widget, from = 3, to = 0).workspace.items.single()
        assertEquals(StoredItem.PendingWidget("com.example.clock/.Clock", 0), out.key)
        assertEquals(home(1, 2, page = 1), out.pos)
        assertEquals(Span(3, 2), out.span)
    }

    @Test
    fun `folder items are mapped too`() {
        val folder = StoredItem.Folder(9, "Games", listOf(app("a", user = 5), app("b", user = 11)))
        val out = adopt(PlacedItem(folder, home(0, 0)), from = 5, to = 0).workspace.items.single().key
        assertEquals(StoredItem.Folder(9, "Games", listOf(app("a", user = 0), app("b", user = 11))), out)
    }

    @Test
    fun `no widget id of the other install survives, readable or not`() {
        val unreadable = """{"container":"Home","page":0,"x":0,"y":3,"spanX":2,"spanY":1,"item":{"kind":"widget","id":77,"provider":"p/.W","user":0,"future":true}}"""
        val unplacedLine = """{"container":"Nowhere","page":0,"x":0,"y":0,"item":{"kind":"widget","id":88,"provider":"p/.W","user":0}}"""
        val out = adopt(
            PlacedItem(StoredItem.Widget(42, "p/.W", 0), home(0, 0), Span(2, 2)),
            PlacedItem(StoredItem.Opaque(unreadable, spanX = 2), home(0, 3), Span(2, 1)),
            unplaced = listOf(unplacedLine),
        )
        val text = WorkspaceFormat.encode(out)
        val decoded = WorkspaceFormat.decode(text, WorkspaceFormat.CURRENT)
        val ids = decoded.workspace.items.mapNotNull { (it.key as? StoredItem.Widget)?.appWidgetId } +
            decoded.workspace.items.mapNotNull { (it.key as? StoredItem.Opaque)?.line?.let(WorkspaceFormat::widgetIdIn) } +
            decoded.unplaced.mapNotNull(WorkspaceFormat::widgetIdIn)
        assertTrue("ids left: $ids", ids.isEmpty())
        // The unreadable line keeps everything else it had.
        val kept = JSONObject((out.workspace.items[1].key as StoredItem.Opaque).line).getJSONObject("item")
        assertEquals(true, kept.getBoolean("future"))
        assertEquals(2, out.workspace.items[1].span.x)
    }

    @Test
    fun `adopting twice changes nothing more`() {
        val layout = StoredLayout(
            Workspace(
                listOf(
                    PlacedItem(app("a", user = 0), home(0, 0)),
                    PlacedItem(StoredItem.Widget(1, "p/.W", 0), home(1, 0), Span(2, 2)),
                ),
            ),
        )
        val once = LayoutRestore.adopt(layout, 0, 0)
        assertEquals(once, LayoutRestore.adopt(once, 0, 0))
    }

    // Pruning apps that aren't installed, after a take-in

    private val takenIn = 1_000_000_000_000L
    private val hour = 60L * 60 * 1000
    private val maps = LayoutRestore.packageKey("com.google.android.apps.maps", 0)

    private fun mayPrune(installed: Boolean = false, installing: Boolean = false, settling: LayoutRestore.Settling?, now: Long) =
        LayoutRestore.mayPrune(maps, installed, installing, settling, now)

    @Test
    fun `without a take-in, an app that isn't installed goes`() {
        assertTrue(mayPrune(settling = null, now = takenIn))
        assertFalse(mayPrune(installed = true, settling = null, now = takenIn))
    }

    @Test
    fun `an app being installed stays, settling or not`() {
        assertFalse(mayPrune(installing = true, settling = null, now = takenIn))
        assertFalse(mayPrune(installing = true, settling = LayoutRestore.Settling(takenIn, setOf(maps)), now = takenIn + hour))
    }

    @Test
    fun `after a take-in, an app that hasn't arrived yet stays`() {
        val settling = LayoutRestore.Settling(takenIn)
        assertFalse(mayPrune(settling = settling, now = takenIn + hour))
        assertFalse(mayPrune(settling = settling, now = takenIn + LayoutRestore.SETTLE_MS))
    }

    @Test
    fun `an app installed since the take-in and then uninstalled goes`() {
        assertTrue(mayPrune(settling = LayoutRestore.Settling(takenIn, setOf(maps)), now = takenIn + hour))
    }

    @Test
    fun `once settled, apps that never arrived go`() {
        assertTrue(mayPrune(settling = LayoutRestore.Settling(takenIn), now = takenIn + LayoutRestore.SETTLE_MS + 1))
    }

    @Test
    fun `a clock set far back ends settling too`() {
        assertTrue(mayPrune(settling = LayoutRestore.Settling(takenIn), now = takenIn - LayoutRestore.SETTLE_MS - 1))
        assertFalse(mayPrune(settling = LayoutRestore.Settling(takenIn), now = takenIn - hour))
    }

    @Test
    fun `seen apps are told apart by profile`() {
        val work = LayoutRestore.packageKey("com.google.android.apps.maps", 10)
        assertFalse(LayoutRestore.mayPrune(work, installed = false, installing = false, LayoutRestore.Settling(takenIn, setOf(maps)), takenIn + hour))
    }

    // The stored form of a widget to add again

    @Test
    fun `a widget to add again round-trips, and has no id`() {
        val layout = Workspace(listOf(PlacedItem<StoredItem>(StoredItem.PendingWidget("com.example/.W", 10), home(0, 1, page = 2), Span(4, 2))))
        val text = WorkspaceFormat.encode(layout)
        assertEquals(layout, WorkspaceFormat.decode(text, WorkspaceFormat.CURRENT).workspace)
        assertNull(WorkspaceFormat.widgetIdIn(text))
    }

    @Test
    fun `a widget with a bad id is still unreadable, not a widget to add again`() {
        val line = """{"container":"Home","page":0,"x":0,"y":0,"item":{"kind":"widget","id":0,"provider":"p/.W","user":0}}"""
        val item = WorkspaceFormat.decode(line, WorkspaceFormat.CURRENT).workspace.items.single().key
        assertTrue(item is StoredItem.Opaque)
    }

    @Test
    fun `a widget to add again in the dock is kept as unreadable`() {
        val line = """{"container":"Dock","page":0,"x":0,"y":0,"item":{"kind":"widget","provider":"p/.W","user":0}}"""
        val item = WorkspaceFormat.decode(line, WorkspaceFormat.CURRENT).workspace.items.single().key
        assertTrue(item is StoredItem.Opaque)
    }

    @Test
    fun `widgets to add again are dropped with their profile, and kept while it exists`() {
        val ws = Workspace(listOf(PlacedItem<StoredItem>(StoredItem.PendingWidget("p/.W", 10), home(0, 0), Span(2, 2))))
        val keep = ws.reconcileProfiles(liveSerials = setOf(0, 10), unresolved = { it }, resolve = { null }, isRemoved = { false })
        assertEquals(ws, keep)
        val gone = ws.reconcileProfiles(liveSerials = setOf(0), unresolved = { it }, resolve = { null }, isRemoved = { false })
        assertTrue(gone.items.isEmpty())
    }
}
