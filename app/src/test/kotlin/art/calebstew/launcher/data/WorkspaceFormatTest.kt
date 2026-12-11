package art.calebstew.launcher.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceFormatTest {
    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)
    private fun app(name: String, user: Long = 0) = StoredItem.App("com.example.$name/.Main", user)
    private fun Workspace<StoredItem>.layout() = items.associate { it.pos to it.key }

    private fun decode(text: String) = WorkspaceFormat.decode(text, WorkspaceFormat.CURRENT).workspace

    // Version 3

    @Test
    fun `apps and shortcuts round-trip on every page and the dock`() {
        val layout = Workspace(
            listOf(
                PlacedItem(app("a"), home(1, 0)),
                PlacedItem(StoredItem.Shortcut("com.android.chrome", "https://example.com/", 0), home(2, 1, page = 3)),
                PlacedItem(StoredItem.Shortcut("com.example.contacts", "contact-7", 10), dock(1)),
                PlacedItem(app("work", user = 10), dock(0)),
            ),
        )
        assertEquals(layout, decode(WorkspaceFormat.encode(layout)))
    }

    @Test
    fun `free text in shortcut ids survives, one item per line`() {
        val awkward = listOf(
            "tab\tand\nnewline",
            "quote \" backslash \\ slash /",
            "{\"looks\":\"like json\"}",
            "#hash/slash#0",
            "unicode é中😀 and \u0000 nul",
            " leading and trailing spaces ",
        )
        val layout = Workspace<StoredItem>(awkward.mapIndexed { i, id -> PlacedItem(StoredItem.Shortcut("p", id, 0), home(i % 3, i / 3)) })
        val text = WorkspaceFormat.encode(layout)
        assertEquals(awkward.size, text.lines().size)
        assertEquals(layout, decode(text))
    }

    @Test
    fun `each line is a self-describing JSON object`() {
        val text = WorkspaceFormat.encode(Workspace(listOf(PlacedItem(StoredItem.Shortcut("p", "s", 5), home(1, 2, page = 1)))))
        val obj = JSONObject(text)
        assertEquals("Home", obj.getString("container"))
        assertEquals(1, obj.getInt("page"))
        assertEquals(1, obj.getInt("x"))
        assertEquals(2, obj.getInt("y"))
        val item = obj.getJSONObject("item")
        assertEquals("shortcut", item.getString("kind"))
        assertEquals("p", item.getString("package"))
        assertEquals("s", item.getString("id"))
        assertEquals(5L, item.getLong("user"))
    }

    // Lines this build can't read are kept (#30)

    @Test
    fun `items it can't read keep their position, lines without one are kept unplaced`() {
        val good = """{"container":"Home","page":0,"x":0,"y":0,"item":{"kind":"app","component":"a/.A","user":0}}"""
        // A valid position, but an item that can't be read: kept as opaque items in place.
        val opaque = listOf(
            """{"container":"Home","page":0,"x":1,"y":0}""",
            """{"container":"Home","page":0,"x":2,"y":0,"item":"app"}""",
            """{"container":"Home","page":0,"x":3,"y":0,"item":{"kind":"app","component":"no-slash","user":0}}""",
            """{"container":"Home","page":0,"x":0,"y":1,"item":{"kind":"app","component":"a/.A","user":"0"}}""",
            """{"container":"Home","page":0,"x":1,"y":1,"item":{"kind":"app","component":"a/.A"}}""",
            """{"container":"Home","page":0,"x":2,"y":1,"item":{"kind":"shortcut","package":"p","user":0}}""",
            """{"container":"Home","page":0,"x":3,"y":1,"item":{"kind":"shortcut","package":"","id":"s","user":0}}""",
            """{"container":"Dock","page":0,"x":0,"y":0,"item":{"kind":"shortcut","package":"p","id":7,"user":0}}""",
        )
        // No usable position: kept as lines.
        val unplaced = listOf(
            "not json at all",
            "{",
            "[1, 2]",
            "Home\t0\t1\t0\tcom.example/.Main#0", // an old v2 line in a v3 entry
            """{"container":"Attic","page":0,"x":1,"y":0,"item":{"kind":"app","component":"a/.A","user":0}}""",
            """{"container":"Home","page":-1,"x":1,"y":0,"item":{"kind":"app","component":"a/.A","user":0}}""",
            """{"container":"Home","page":0,"x":"1","y":0,"item":{"kind":"app","component":"a/.A","user":0}}""",
            """{"container":"Home","page":0,"x":1.5,"y":0,"item":{"kind":"app","component":"a/.A","user":0}}""",
            """{"container":"Home","page":99999999999,"x":1,"y":0,"item":{"kind":"app","component":"a/.A","user":0}}""",
        )
        val text = (listOf(good) + opaque + unplaced + "   ").joinToString("\n")
        val layout = WorkspaceFormat.decode(text, WorkspaceFormat.CURRENT)

        val expected = mapOf(home(0, 0) to StoredItem.App("a/.A", 0)) + opaque.associate { line ->
            val obj = JSONObject(line)
            ItemPos(Container.valueOf(obj.getString("container")), obj.getInt("x"), obj.getInt("y")) to StoredItem.Opaque(line)
        }
        assertEquals(expected, layout.workspace.layout())
        assertEquals(unplaced, layout.unplaced)
        // Saving writes back every line it couldn't read unchanged (blank lines aside).
        assertEquals(opaque + unplaced, WorkspaceFormat.encode(layout).lines().drop(1))
    }

    @Test
    fun `unknown kinds round-trip byte for byte, with their span`() {
        // A newer build may add kinds and fields. (This widget line has no provider, so this
        // build can't read it either.)
        val widget = """{"container":"Home","page":1,"x":0,"y":0,"spanX":2,"spanY":3,"item":{"kind":"widget","id":42,"user":0}}"""
        val text = listOf(
            widget,
            """{"container":"Home","page":0,"x":3,"y":0,"extra":true,"item":{"kind":"app","component":"a/.A","user":0,"note":"x"}}""",
        ).joinToString("\n")
        val layout = WorkspaceFormat.decode(text, WorkspaceFormat.CURRENT)
        assertEquals(
            mapOf(home(0, 0, page = 1) to StoredItem.Opaque(widget, spanX = 2, spanY = 3), home(3, 0) to StoredItem.App("a/.A", 0)),
            layout.workspace.layout(),
        )
        assertEquals(widget, WorkspaceFormat.encode(layout).lines().first())
    }

    @Test
    fun `missing or invalid spans count as one cell`() {
        val lines = listOf(
            """{"container":"Home","page":0,"x":0,"y":0,"item":{"kind":"widget"}}""",
            """{"container":"Home","page":0,"x":1,"y":0,"spanX":0,"spanY":-2,"item":{"kind":"widget"}}""",
            """{"container":"Home","page":0,"x":2,"y":0,"spanX":"2","spanY":1.5,"item":{"kind":"widget"}}""",
        )
        val items = decode(lines.joinToString("\n")).items.map { it.key as StoredItem.Opaque }
        assertEquals(listOf(1 to 1, 1 to 1, 1 to 1), items.map { it.spanX to it.spanY })
    }

    @Test
    fun `an unreadable item that moved keeps everything but its new position`() {
        val line = """{"container":"Home","page":4,"x":1,"y":2,"spanX":2,"future":{"a":[1,2]},"item":{"kind":"widget","id":42}}"""
        val layout = decode(line)
        val moved = layout.removeEmptyPages() // pages 1 to 3 are empty: page 4 becomes page 1
        val obj = JSONObject(WorkspaceFormat.encode(moved))
        assertEquals(1, obj.getInt("page"))
        assertEquals(1, obj.getInt("x"))
        assertEquals(2, obj.getInt("y"))
        assertEquals(2, obj.getInt("spanX"))
        assertEquals("""{"a":[1,2]}""", obj.getJSONObject("future").toString())
        assertEquals("widget", obj.getJSONObject("item").getString("kind"))
        // And it reads back as the same item, now on page 1.
        assertEquals(mapOf(home(1, 2, page = 1) to StoredItem.Opaque(WorkspaceFormat.encode(moved), spanX = 2)), decode(WorkspaceFormat.encode(moved)).layout())
    }

    @Test
    fun `an unreadable item shrunk to fit a smaller grid is written with its new span`() {
        val line = """{"container":"Home","page":0,"x":0,"y":0,"spanX":4,"spanY":3,"future":1,"item":{"kind":"gadget"}}"""
        val fitted = decode(line).fitTo(GridSize(homeColumns = 2, homeRows = 2, dockSlots = 2))
        assertEquals(Span(2, 2), fitted.items.single().span)
        val obj = JSONObject(WorkspaceFormat.encode(fitted))
        assertEquals(2, obj.getInt("spanX"))
        assertEquals(2, obj.getInt("spanY"))
        assertEquals(1, obj.getInt("future"))
        // Read back, it keeps the size it was given, not the one it was stored with.
        assertEquals(Span(2, 2), decode(WorkspaceFormat.encode(fitted)).items.single().span)

        // Shrunk to one cell: written without span fields, like any single-cell item.
        val one = decode(line).fitTo(GridSize(homeColumns = 1, homeRows = 1, dockSlots = 1))
        val oneObj = JSONObject(WorkspaceFormat.encode(one))
        assertTrue(!oneObj.has("spanX") && !oneObj.has("spanY"))
    }

    @Test
    fun `an unreadable dock item stored with a page stays as it was`() {
        // Dock positions read as page 0; that alone isn't a move.
        val line = """{"container":"Dock","page":3,"x":1,"y":0,"item":{"kind":"folder"}}"""
        assertEquals(line, WorkspaceFormat.encode(WorkspaceFormat.decode(line, WorkspaceFormat.CURRENT)))
    }

    @Test
    fun `items of any user serial round-trip, resolvable or not`() {
        // Whether a profile still exists is decided later (reconcileProfiles), not here.
        val layout = Workspace<StoredItem>(
            listOf(
                PlacedItem(app("gone", user = 9999), home(0, 0)),
                PlacedItem(StoredItem.Shortcut("p", "s", 4242), dock(0)),
            ),
        )
        assertEquals(layout, decode(WorkspaceFormat.encode(layout)))
    }

    // Widgets

    private fun widget(id: Int, user: Long = 0) = StoredItem.Widget(id, "com.example.clock/.ClockWidget", user)

    @Test
    fun `widgets round-trip with their spans`() {
        val layout = Workspace(
            listOf(
                PlacedItem(widget(7), home(0, 0), Span(4, 2)),
                PlacedItem(widget(8, user = 10), home(1, 2, page = 2), Span(2, 3)),
                PlacedItem(widget(9), home(3, 3), Span.ONE),
                PlacedItem(app("a"), home(0, 2)),
            ),
        )
        assertEquals(layout, decode(WorkspaceFormat.encode(layout)))
    }

    @Test
    fun `a widget line carries its span and the widget's own fields`() {
        val text = WorkspaceFormat.encode(Workspace(listOf(PlacedItem(widget(42, user = 3), home(1, 0), Span(3, 2)))))
        val obj = JSONObject(text)
        assertEquals(3, obj.getInt("spanX"))
        assertEquals(2, obj.getInt("spanY"))
        val item = obj.getJSONObject("item")
        assertEquals("widget", item.getString("kind"))
        assertEquals(42, item.getInt("id"))
        assertEquals("com.example.clock/.ClockWidget", item.getString("provider"))
        assertEquals(3L, item.getLong("user"))
    }

    @Test
    fun `single-cell items are written without span fields`() {
        // So lines for apps and shortcuts are exactly what builds before widgets wrote.
        val text = WorkspaceFormat.encode(Workspace(listOf(PlacedItem(app("a"), home(0, 0)), PlacedItem(widget(1), home(1, 0)))))
        text.lines().forEach { line ->
            val obj = JSONObject(line)
            assertTrue(!obj.has("spanX") && !obj.has("spanY"))
        }
    }

    @Test
    fun `lines without a span are one cell, as written before widgets`() {
        val text = """{"container":"Home","page":0,"x":1,"y":0,"item":{"kind":"app","component":"a/.A","user":0}}"""
        assertEquals(Span.ONE, decode(text).items.single().span)
    }

    @Test
    fun `malformed widget lines are kept as they are, not read`() {
        val good = """{"container":"Home","page":0,"x":0,"y":0,"spanX":2,"spanY":2,"item":{"kind":"widget","id":5,"provider":"p/.W","user":0}}"""
        val bad = listOf(
            // Bad spans.
            """{"container":"Home","page":0,"x":0,"y":2,"spanX":0,"spanY":2,"item":{"kind":"widget","id":6,"provider":"p/.W","user":0}}""",
            """{"container":"Home","page":0,"x":0,"y":2,"spanX":2,"spanY":-1,"item":{"kind":"widget","id":6,"provider":"p/.W","user":0}}""",
            """{"container":"Home","page":0,"x":0,"y":2,"spanX":"2","spanY":2,"item":{"kind":"widget","id":6,"provider":"p/.W","user":0}}""",
            """{"container":"Home","page":0,"x":0,"y":2,"spanX":2.5,"spanY":2,"item":{"kind":"widget","id":6,"provider":"p/.W","user":0}}""",
            // Bad widget fields.
            """{"container":"Home","page":0,"x":0,"y":2,"item":{"kind":"widget","id":0,"provider":"p/.W","user":0}}""",
            """{"container":"Home","page":0,"x":0,"y":2,"item":{"kind":"widget","id":-3,"provider":"p/.W","user":0}}""",
            """{"container":"Home","page":0,"x":0,"y":2,"item":{"kind":"widget","id":"6","provider":"p/.W","user":0}}""",
            // (No id at all is a widget to add again: LayoutRestoreTest.)
            """{"container":"Home","page":0,"x":0,"y":2,"item":{"kind":"widget","id":6,"provider":"no-slash","user":0}}""",
            """{"container":"Home","page":0,"x":0,"y":2,"item":{"kind":"widget","id":6,"user":0}}""",
            """{"container":"Home","page":0,"x":0,"y":2,"item":{"kind":"widget","id":6,"provider":"p/.W"}}""",
            // Widgets don't go in the dock.
            """{"container":"Dock","page":0,"x":0,"y":0,"item":{"kind":"widget","id":6,"provider":"p/.W","user":0}}""",
        )
        val layout = WorkspaceFormat.decode((listOf(good) + bad).joinToString("\n"), WorkspaceFormat.CURRENT)
        val items = layout.workspace.items
        assertEquals(PlacedItem<StoredItem>(StoredItem.Widget(5, "p/.W", 0), home(0, 0), Span(2, 2)), items.first())
        assertEquals(bad, items.drop(1).map { (it.key as StoredItem.Opaque).line })
        // Written back unchanged.
        assertEquals(bad, WorkspaceFormat.encode(layout).lines().drop(1))
    }

    @Test
    fun `widget ids are found in lines this build couldn't read`() {
        assertEquals(6, WorkspaceFormat.widgetIdIn("""{"container":"Dock","page":0,"x":0,"y":0,"item":{"kind":"widget","id":6,"provider":"p/.W","user":0}}"""))
        assertEquals(7, WorkspaceFormat.widgetIdIn("""{"container":"Attic","item":{"kind":"widget","id":7}}"""))
        assertNull(WorkspaceFormat.widgetIdIn("""{"item":{"kind":"app","id":7}}"""))
        assertNull(WorkspaceFormat.widgetIdIn("""{"item":{"kind":"widget","id":0}}"""))
        assertNull(WorkspaceFormat.widgetIdIn("not json"))
    }

    @Test
    fun `dock items are always on page 0`() {
        val text = """{"container":"Dock","page":4,"x":1,"y":0,"item":{"kind":"app","component":"a/.A","user":0}}"""
        assertEquals(mapOf(dock(1) to StoredItem.App("a/.A", 0)), decode(text).layout())
    }

    @Test
    fun `large user serials survive`() {
        val layout = Workspace<StoredItem>(listOf(PlacedItem(app("a", user = Long.MAX_VALUE), home(0, 0))))
        assertEquals(layout, decode(WorkspaceFormat.encode(layout)))
    }

    @Test
    fun `an empty layout encodes to nothing and back`() {
        assertEquals("", WorkspaceFormat.encode(Workspace()))
        assertTrue(decode("").items.isEmpty())
    }

    // Migration from older versions

    @Test
    fun `version 1 layouts migrate to page 0`() {
        val v1 = "Home\t1\t2\tcom.example.a/.Main#0\nDock\t3\t0\tcom.example.d/.Main#10\nbroken line\nHome\tx\t0\tcom.example.z/.Main#0"
        val out = WorkspaceFormat.decode(v1, version = 1).workspace
        assertEquals(mapOf(home(1, 2) to app("a"), dock(3) to app("d", user = 10)), out.layout())
    }

    @Test
    fun `version 2 layouts migrate with their pages`() {
        val v2 = listOf(
            "Home\t0\t0\t0\tcom.example.a/.Main#0",
            "Home\t2\t1\t1\tcom.example.b/.Main#10",
            "Home\t-1\t0\t0\tcom.example.neg/.Main#0",
            "Home\t0\t1\t0\tno-user",
            "Home\t0\t2\t0\tno-component#0",
            "Home\t0\t3\t0\tcom.example.c/.Main#notanumber",
            "Dock\t2\t1\t0\tcom.example.d/.Main#0",
        ).joinToString("\n")
        val out = WorkspaceFormat.decode(v2, version = 2).workspace
        assertEquals(
            mapOf(home(0, 0) to app("a"), home(1, 1, page = 2) to app("b", user = 10), dock(1) to app("d")),
            out.layout(),
        )
    }

    @Test
    fun `v1 and v2 layouts re-encode as v3 without loss`() {
        val v1 = "Home\t1\t2\tcom.example.a/.Main#0\nDock\t0\t0\tcom.example.d/.Main#0"
        val v2 = "Home\t3\t1\t2\tcom.example.a/.Main#0\nDock\t0\t0\t0\tcom.example.d/.Main#0"
        for ((version, text) in listOf(1 to v1, 2 to v2)) {
            val migrated = WorkspaceFormat.decode(text, version).workspace
            assertEquals(migrated, decode(WorkspaceFormat.encode(migrated)))
        }
    }

    @Test
    fun `component names with a hash keep everything before the last one`() {
        assertEquals(StoredItem.App("com.example/.Main#Inner", 3), WorkspaceFormat.decodeLegacyKey("com.example/.Main#Inner#3"))
        assertNull(WorkspaceFormat.decodeLegacyKey("com.example/.Main"))
    }

    @Test
    fun `unknown versions are rejected`() {
        assertThrows(IllegalArgumentException::class.java) { WorkspaceFormat.decode("", 0) }
        assertThrows(IllegalArgumentException::class.java) { WorkspaceFormat.decode("", WorkspaceFormat.CURRENT + 1) }
    }

    @Test
    fun `mapKeysNotNull converts keys and drops unconvertible items`() {
        val ws = Workspace(listOf(PlacedItem("1", home(0, 0)), PlacedItem("x", home(1, 0)), PlacedItem("3", dock(0))))
        assertEquals(mapOf(home(0, 0) to 1, dock(0) to 3), ws.mapKeysNotNull { it.toIntOrNull() }.items.associate { it.pos to it.key })
    }

    @Test
    fun `shortcuts are found anywhere in a line this build can't read`() {
        val line = """{"container":"Home","page":0,"x":1,"y":2,"item":{"kind":"stack","items":[""" +
            """{"kind":"shortcut","package":"com.example.chat","id":"alice","user":0},""" +
            """{"kind":"app","component":"com.example.a/.Main","user":0},""" +
            """{"kind":"group","items":[{"kind":"shortcut","package":"com.example.maps","id":"home","user":10}]},""" +
            """{"kind":"shortcut","package":"","id":"bad","user":0}]}}"""
        assertEquals(
            listOf(StoredItem.Shortcut("com.example.chat", "alice", 0), StoredItem.Shortcut("com.example.maps", "home", 10)),
            WorkspaceFormat.shortcutsIn(line),
        )
        assertEquals(emptyList<StoredItem.Shortcut>(), WorkspaceFormat.shortcutsIn("not json"))
        assertEquals(emptyList<StoredItem.Shortcut>(), WorkspaceFormat.shortcutsIn("""{"item":{"kind":"stack"}}"""))
    }

    @Test
    fun `widget ids are found anywhere in a line of a newer format`() {
        val line = """{"container":"Home","page":0,"x":0,"y":0,"item":{"kind":"stack","items":[""" +
            """{"kind":"widget","id":7,"provider":"a/.W","user":0},""" +
            """{"kind":"group","items":[{"kind":"widget","id":12}]},""" +
            """{"kind":"widget","id":0},{"kind":"widget","id":"9"},{"kind":"app","id":5}]}}"""
        assertEquals(listOf(7, 12), WorkspaceFormat.widgetIdsIn(line))
        assertEquals(emptyList<Int>(), WorkspaceFormat.widgetIdsIn("not json"))
    }
}
