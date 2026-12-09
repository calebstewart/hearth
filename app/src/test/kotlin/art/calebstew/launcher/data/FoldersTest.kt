package art.calebstew.launcher.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Folders on home and in the dock (#64): the layout rules and the stored format. */
class FoldersTest {
    private val size = GridSize(homeColumns = 4, homeRows = 4, dockSlots = 3)
    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)
    private fun app(name: String, user: Long = 0) = StoredItem.App("com.example.$name/.Main", user)
    private fun shortcut(id: String) = StoredItem.Shortcut("com.example.s", id, 0)
    private fun folder(id: Long, vararg children: StoredItem, name: String = "") = StoredItem.Folder(id, name, children.toList())
    private fun widget(id: Int) = StoredItem.Widget(id, "com.example.w/.Provider", 0)
    private fun opaqueChild(json: String) = StoredItem.Opaque(JSONObject().put("item", JSONObject(json)).toString())
    private fun ws(vararg items: Pair<ItemPos, StoredItem>) = Workspace(items.map { (pos, key) -> PlacedItem(key, pos) })
    private fun Workspace<StoredItem>.layout() = items.associate { it.pos to it.key }

    /** The folder rules for stored items, as LauncherPrefs has them for its own items. */
    private val rules = object : FolderRules<StoredItem> {
        override fun childrenOf(key: StoredItem) = (key as? StoredItem.Folder)?.children
        override fun withChildren(folder: StoredItem, children: List<StoredItem>) = (folder as StoredItem.Folder).copy(children = children)
        override fun newFolder(id: Long, children: List<StoredItem>) = StoredItem.Folder(id, "", children)
        override fun folderId(key: StoredItem) = (key as? StoredItem.Folder)?.id
        override fun mayGoInFolder(key: StoredItem) = key is StoredItem.App || key is StoredItem.Shortcut
        override fun isSame(a: StoredItem, b: StoredItem) = a.isSameItem(b)
    }

    private fun Workspace<StoredItem>.drop(key: StoredItem, origin: ItemOrigin, to: ItemPos, intoFolder: Boolean = false) =
        dropItem(key, origin, to, size, rules, intoFolder)

    /** What LauncherViewModel.drop does: the drop, unless it adds a second dock copy. */
    private fun Workspace<StoredItem>.checkedDrop(key: StoredItem, origin: ItemOrigin, to: ItemPos, intoFolder: Boolean = false) =
        drop(key, origin, to, intoFolder)?.takeUnless { addsDockDuplicate(it, rules) }

    private val a = app("a")
    private val b = app("b")
    private val c = app("c")
    private val d = app("d")

    // The invariant: a folder holds two items or more

    @Test
    fun `a folder with one item becomes that item in its place, an empty one goes`() {
        val layout = ws(home(1, 1) to folder(1, a), home(2, 2) to folder(2), dock(0) to folder(3, b, c), home(0, 0) to d)
        assertEquals(
            mapOf(home(1, 1) to a, dock(0) to folder(3, b, c), home(0, 0) to d),
            layout.collapseFolders(rules).layout(),
        )
        val tidy = ws(home(0, 0) to folder(1, a, b))
        assertSame(tidy, tidy.collapseFolders(rules))
    }

    @Test
    fun `items in folders are entries, in the folder's container and order`() {
        val layout = ws(home(0, 0) to a, dock(1) to folder(1, b, shortcut("s")), home(1, 0) to folder(2, c, d))
        assertEquals(
            listOf(
                LayoutEntry<StoredItem>(a, home(0, 0)),
                LayoutEntry<StoredItem>(b, dock(1), 0),
                LayoutEntry<StoredItem>(shortcut("s"), dock(1), 1),
                LayoutEntry<StoredItem>(c, home(1, 0), 0),
                LayoutEntry<StoredItem>(d, home(1, 0), 1),
            ),
            layout.entries(rules),
        )
        assertEquals(listOf(Container.Home, Container.Dock, Container.Dock, Container.Home, Container.Home), layout.entries(rules).map { it.container })
    }

    @Test
    fun `new folder ids are one past the largest`() {
        assertEquals(1L, ws(home(0, 0) to a).nextFolderId(rules))
        assertEquals(8L, ws(home(0, 0) to folder(7, a, b), dock(0) to folder(3, c, d)).nextFolderId(rules))
    }

    // Uninstalls, removed shortcuts, profiles (rules that go through every item)

    @Test
    fun `uninstalling an app takes it out of folders, which collapse if need be`() {
        val layout = ws(
            home(0, 0) to folder(1, a, b, c),
            home(1, 0) to folder(2, a, d),
            dock(0) to folder(3, a, shortcut("s")),
            home(2, 0) to a,
        )
        val out = layout.removeDeep(rules) { it is StoredItem.App && it.component.startsWith("com.example.a/") }
        assertEquals(
            mapOf(home(0, 0) to folder(1, b, c), home(1, 0) to d, dock(0) to shortcut("s")),
            out.layout(),
        )
    }

    @Test
    fun `a folder whose items all go is removed`() {
        val layout = ws(home(0, 0) to folder(1, shortcut("x"), shortcut("y")), home(1, 0) to a)
        assertEquals(mapOf(home(1, 0) to a), layout.removeDeep(rules) { it is StoredItem.Shortcut }.layout())
    }

    @Test
    fun `items in folders are resolved and dropped with their profile, unreadable ones kept`() {
        val unreadable = opaqueChild("""{"kind":"future"}""")
        val layout = ws(
            home(0, 0) to folder(1, app("w", user = 10), app("gone", user = 11), a),
            home(1, 0) to folder(2, app("gone2", user = 11), unreadable),
        )
        // "Resolving" marks an entry as resolved by moving it to user 100.
        val out = layout.reconcileProfiles(
            liveSerials = setOf(0L, 10L),
            unresolved = { it.takeIf { s -> s is StoredItem.App && s.userSerial != 0L && s.userSerial != 100L || s is StoredItem.Opaque } },
            resolve = { s -> (s as? StoredItem.App)?.takeIf { it.userSerial == 10L }?.copy(userSerial = 100) },
            isRemoved = { false },
            folders = rules,
        )
        assertEquals(
            mapOf(home(0, 0) to folder(1, app("w", user = 100), a), home(1, 0) to unreadable),
            out.layout(),
        )
    }

    @Test
    fun `an app in a folder counts as placed, in the folder's container`() {
        val layout = ws(dock(0) to folder(1, a, b), home(0, 0) to folder(2, c, d))
        fun holds(key: StoredItem, container: Container?) = layout.holds(key, key, container, rules) { null }
        assertTrue(holds(a, Container.Dock))
        assertTrue(holds(b, null))
        assertFalse(holds(c, Container.Dock))
        assertTrue(holds(c, Container.Home))
        assertFalse(holds(app("e"), null))
        // An unresolved entry in a folder counts as the item it will become.
        val unresolved = ws(dock(0) to folder(1, StoredItem.App("com.example.w/com.example.w.Main", 10), a))
        assertTrue(unresolved.holds(app("w", 10), app("w", 10), Container.Dock, rules) { it })
    }

    // Making and filling folders

    @Test
    fun `an app held over another makes a folder there, the target first`() {
        val layout = ws(home(0, 0) to a, home(2, 1) to b, dock(0) to folder(4, c, d))
        val out = layout.drop(b, ItemOrigin.Placed(home(2, 1)), home(0, 0), intoFolder = true)!!
        assertEquals(mapOf(home(0, 0) to folder(5, a, b), dock(0) to folder(4, c, d)), out.layout())
        // From the drawer, likewise (a new placement).
        val fromDrawer = layout.drop(app("e"), ItemOrigin.New, home(2, 1), intoFolder = true)!!
        assertEquals(folder(5, b, app("e")), fromDrawer.layout()[home(2, 1)])
        assertEquals(3, fromDrawer.items.size)
    }

    @Test
    fun `a shortcut and an app make a folder, in the dock too`() {
        val s = shortcut("s")
        val layout = ws(dock(1) to a, home(3, 3) to s)
        val out = layout.drop(s, ItemOrigin.Placed(home(3, 3)), dock(1), intoFolder = true)!!
        assertEquals(mapOf(dock(1) to folder(1, a, s)), out.layout())
    }

    @Test
    fun `an item dropped on a folder goes at its end`() {
        val layout = ws(home(0, 0) to folder(1, a, b), dock(2) to c)
        val out = layout.drop(c, ItemOrigin.Placed(dock(2)), home(0, 0), intoFolder = true)!!
        assertEquals(mapOf(home(0, 0) to folder(1, a, b, c)), out.layout())
    }

    @Test
    fun `nothing goes into a folder twice, or into a folder with itself`() {
        val layout = ws(home(0, 0) to folder(1, a, b), home(1, 0) to c, home(2, 0) to c)
        assertNull(layout.drop(a, ItemOrigin.New, home(0, 0), intoFolder = true))
        // Another copy of the same app: no folder of two copies.
        assertNull(layout.drop(c, ItemOrigin.Placed(home(2, 0)), home(1, 0), intoFolder = true))
        // Itself.
        assertNull(layout.drop(c, ItemOrigin.Placed(home(1, 0)), home(1, 0), intoFolder = true))
        // The same activity written in full is the same item.
        val full = StoredItem.App("com.example.a/com.example.a.Main", 0)
        assertNull(layout.drop(full, ItemOrigin.New, home(0, 0), intoFolder = true))
    }

    @Test
    fun `folders stay one level deep, and only apps and shortcuts go in`() {
        val f = folder(1, a, b)
        val layout = ws(home(0, 0) to f, home(1, 0) to folder(2, c, d), home(2, 0) to app("e"))
        // A folder held over an app or another folder doesn't go in.
        assertNull(layout.drop(f, ItemOrigin.Placed(home(0, 0)), home(2, 0), intoFolder = true))
        assertNull(layout.drop(f, ItemOrigin.Placed(home(0, 0)), home(1, 0), intoFolder = true))
        // A plain drop of a folder on a folder swaps them.
        assertEquals(
            mapOf(home(1, 0) to f, home(0, 0) to folder(2, c, d), home(2, 0) to app("e")),
            layout.drop(f, ItemOrigin.Placed(home(0, 0)), home(1, 0))!!.layout(),
        )
        // Widgets and unreadable entries neither go in nor take items.
        val withWidget = Workspace(listOf(PlacedItem<StoredItem>(widget(7), home(0, 1), Span(2, 2)), PlacedItem(widget(8), home(2, 1)), PlacedItem(a, home(3, 3))))
        assertNull(withWidget.drop(a, ItemOrigin.Placed(home(3, 3)), home(0, 1), intoFolder = true))
        assertNull(withWidget.drop(a, ItemOrigin.Placed(home(3, 3)), home(2, 1), intoFolder = true))
        assertNull(withWidget.drop(widget(8), ItemOrigin.Placed(home(2, 1)), home(3, 3), intoFolder = true))
        val opaque = ws(home(0, 0) to StoredItem.Opaque("""{"kind":"future"}"""), home(1, 0) to a)
        assertNull(opaque.drop(a, ItemOrigin.Placed(home(1, 0)), home(0, 0), intoFolder = true))
        // Nor does an empty cell.
        assertNull(layout.drop(c, ItemOrigin.New, home(3, 3), intoFolder = true))
    }

    @Test
    fun `a folder is never dropped as a new copy`() {
        val f = folder(1, a, b)
        val layout = ws(home(0, 0) to f)
        assertNull(layout.drop(f, ItemOrigin.New, home(1, 1)))
        // Its drag origin no longer holds it (it changed meanwhile).
        assertNull(layout.drop(f, ItemOrigin.Placed(home(2, 2)), home(1, 1)))
        assertNull(layout.drop(folder(1, a, b, c), ItemOrigin.Placed(home(0, 0)), home(1, 1)))
        assertEquals(mapOf(home(1, 1) to f), layout.drop(f, ItemOrigin.Placed(home(0, 0)), home(1, 1))!!.layout())
    }

    // Taking items out of folders

    @Test
    fun `an item dragged out of a folder lands where it's dropped`() {
        val layout = ws(home(0, 0) to folder(1, a, b, c))
        val out = layout.drop(b, ItemOrigin.InFolder(home(0, 0), 1), home(2, 2))!!
        assertEquals(mapOf(home(0, 0) to folder(1, a, c), home(2, 2) to b), out.layout())
    }

    @Test
    fun `a folder left with one item turns back into it`() {
        val layout = ws(dock(1) to folder(1, a, b))
        val out = layout.drop(a, ItemOrigin.InFolder(dock(1), 0), home(1, 1))!!
        assertEquals(mapOf(dock(1) to b, home(1, 1) to a), out.layout())
        // Dropped on its own folder's cell: the folder becomes the other item there, and the
        // dragged one goes to the nearest free cell (it has nowhere to swap to).
        val homeFolder = ws(home(1, 1) to folder(1, a, b))
        assertEquals(mapOf(home(1, 1) to b, home(1, 0) to a), homeFolder.drop(a, ItemOrigin.InFolder(home(1, 1), 0), home(1, 1))!!.layout())
    }

    @Test
    fun `an item dragged from one folder to another moves`() {
        val layout = ws(home(0, 0) to folder(1, a, b, c), dock(0) to folder(2, d, app("e")))
        val out = layout.drop(c, ItemOrigin.InFolder(home(0, 0), 2), dock(0), intoFolder = true)!!
        assertEquals(mapOf(home(0, 0) to folder(1, a, b), dock(0) to folder(2, d, app("e"), c)), out.layout())
        // Out of a folder of two into an app: one folder collapses, another is made.
        val two = ws(home(0, 0) to folder(1, a, b), home(1, 0) to c)
        assertEquals(
            mapOf(home(0, 0) to b, home(1, 0) to folder(2, c, a)),
            two.drop(a, ItemOrigin.InFolder(home(0, 0), 0), home(1, 0), intoFolder = true)!!.layout(),
        )
    }

    @Test
    fun `an item whose folder changed during the drag is dropped as new`() {
        val layout = ws(home(0, 0) to folder(1, a, b))
        // Index 1 is b, not a: the folder changed. The folder stays as it is.
        val out = layout.drop(a, ItemOrigin.InFolder(home(0, 0), 1), home(3, 3))!!
        assertEquals(mapOf(home(0, 0) to folder(1, a, b), home(3, 3) to a), out.layout())
    }

    @Test
    fun `removing an item from a folder, reordering it`() {
        val layout = ws(home(0, 0) to folder(1, a, b, c))
        assertEquals(mapOf(home(0, 0) to folder(1, a, c)), layout.removeFromFolder(ItemOrigin.InFolder(home(0, 0), 1), b, rules)!!.layout())
        val two = layout.removeFromFolder(ItemOrigin.InFolder(home(0, 0), 1), b, rules)!!
        assertEquals(mapOf(home(0, 0) to c), two.removeFromFolder(ItemOrigin.InFolder(home(0, 0), 0), a, rules)!!.layout())
        assertNull(layout.removeFromFolder(ItemOrigin.InFolder(home(0, 0), 1), a, rules))
        assertNull(layout.removeFromFolder(ItemOrigin.InFolder(home(1, 0), 0), a, rules))

        assertEquals(folder(1, b, c, a), layout.moveInFolder(home(0, 0), 0, 2, a, rules)!!.layout()[home(0, 0)])
        assertEquals(folder(1, c, a, b), layout.moveInFolder(home(0, 0), 2, 0, c, rules)!!.layout()[home(0, 0)])
        assertEquals(folder(1, b, c, a), layout.moveInFolder(home(0, 0), 0, 99, a, rules)!!.layout()[home(0, 0)])
        assertSame(layout, layout.moveInFolder(home(0, 0), 1, 1, b, rules))
        assertNull(layout.moveInFolder(home(0, 0), 1, 0, a, rules))
    }

    // No second copy in the dock (#42, #45), counting dock folders

    @Test
    fun `an app in a dock folder isn't pinned to the dock again`() {
        val layout = ws(dock(0) to folder(1, a, b), home(0, 0) to a, home(1, 0) to c)
        // From the drawer, or as its home copy.
        assertNull(layout.checkedDrop(a, ItemOrigin.New, dock(2)))
        assertNull(layout.checkedDrop(a, ItemOrigin.Placed(home(0, 0)), dock(2)))
        // Into a dock app's new folder, or into another dock folder.
        val withC = ws(dock(0) to folder(1, a, b), dock(1) to c, home(0, 0) to a)
        assertNull(withC.checkedDrop(a, ItemOrigin.Placed(home(0, 0)), dock(1), intoFolder = true))
        // Other apps go in fine.
        assertEquals(folder(1, a, b, c), layout.checkedDrop(c, ItemOrigin.Placed(home(1, 0)), dock(0), intoFolder = true)!!.layout()[dock(0)])
    }

    @Test
    fun `a home folder isn't moved into the dock if the dock already has one of its apps`() {
        val layout = ws(dock(0) to a, home(0, 0) to folder(1, a, b), home(1, 0) to folder(2, c, d))
        assertNull(layout.checkedDrop(folder(1, a, b), ItemOrigin.Placed(home(0, 0)), dock(1)))
        // Swapped with the dock's copy, a goes home: fine.
        assertEquals(
            mapOf(dock(0) to folder(1, a, b), home(0, 0) to a, home(1, 0) to folder(2, c, d)),
            layout.checkedDrop(folder(1, a, b), ItemOrigin.Placed(home(0, 0)), dock(0))!!.layout(),
        )
        assertEquals(folder(2, c, d), layout.checkedDrop(folder(2, c, d), ItemOrigin.Placed(home(1, 0)), dock(1))!!.layout()[dock(1)])
    }

    @Test
    fun `an item out of a home folder isn't put in the dock twice, one out of a dock folder moves freely`() {
        val layout = ws(dock(0) to a, home(0, 0) to folder(1, a, b), dock(1) to folder(2, c, d))
        assertNull(layout.checkedDrop(a, ItemOrigin.InFolder(home(0, 0), 0), dock(2)))
        // Within the dock: out of a dock folder, into a slot or another dock item's folder.
        assertEquals(mapOf(dock(0) to a, home(0, 0) to folder(1, a, b), dock(1) to d, dock(2) to c), layout.checkedDrop(c, ItemOrigin.InFolder(dock(1), 0), dock(2))!!.layout())
        assertEquals(folder(3, a, c), layout.checkedDrop(c, ItemOrigin.InFolder(dock(1), 0), dock(0), intoFolder = true)!!.layout()[dock(0)])
        // Two dock apps into one folder.
        val two = ws(dock(0) to a, dock(1) to b)
        assertEquals(mapOf(dock(1) to folder(1, b, a)), two.checkedDrop(a, ItemOrigin.Placed(dock(0)), dock(1), intoFolder = true)!!.layout())
    }

    @Test
    fun `an unresolved copy in a dock folder counts`() {
        val unresolved = StoredItem.App("com.example.w/com.example.w.Main", 10)
        val layout = ws(dock(0) to folder(1, unresolved, b), home(0, 0) to app("w", 10))
        assertNull(layout.checkedDrop(app("w", 10), ItemOrigin.Placed(home(0, 0)), dock(1)))
        assertTrue(layout.addsDockDuplicate(ws(dock(0) to folder(1, unresolved, b), dock(1) to app("w", 10)), rules))
        // A layout that already had two copies isn't refused for keeping them.
        val two = ws(dock(0) to a, dock(1) to folder(1, a, b), home(0, 0) to c)
        assertFalse(two.addsDockDuplicate(two.drop(c, ItemOrigin.Placed(home(0, 0)), dock(2))!!, rules))
    }

    /**
     * Every drag (placed items, items in folders, new items) onto every cell, plain or into a
     * folder: the result never breaks the folder invariants or loses an item, and a refused
     * drop is one that would have added a dock copy.
     */
    @Test
    fun `no drop leaves a folder of one, nests folders or loses an item`() {
        val layouts = listOf(
            ws(home(0, 0) to folder(1, a, b), home(1, 0) to c, dock(0) to d, dock(1) to folder(2, app("e"), shortcut("s"))),
            ws(home(0, 0) to folder(1, a, b, c), dock(0) to a, home(3, 3) to d),
            ws(dock(0) to folder(1, a, b), dock(1) to c, dock(2) to folder(2, d, app("e")), home(1, 1) to a),
        )
        val targets = size.positions(Container.Dock) + size.positions(Container.Home)
        fun Workspace<StoredItem>.contents() = entries(rules).map { it.key }.sortedBy { it.toString() }
        for (layout in layouts) {
            val drags = layout.items.map { it.key to ItemOrigin.Placed(it.pos) as ItemOrigin } +
                layout.items.flatMap { placed ->
                    rules.childrenOf(placed.key).orEmpty().mapIndexed { i, child -> child to ItemOrigin.InFolder(placed.pos, i) }
                } +
                listOf(app("new") to ItemOrigin.New)
            for ((key, origin) in drags) for (to in targets) for (into in listOf(false, true)) {
                val what = "$key from $origin to $to${if (into) " into a folder" else ""} in ${layout.layout()}"
                val out = layout.drop(key, origin, to, into) ?: continue
                for (placed in out.items) {
                    val children = rules.childrenOf(placed.key) ?: continue
                    assertTrue(what, children.size >= 2)
                    assertTrue(what, children.none { rules.childrenOf(it) != null })
                    assertEquals(what, Span.ONE, placed.span)
                }
                val expected = if (origin == ItemOrigin.New) (layout.contents() + key).sortedBy { it.toString() } else layout.contents()
                assertEquals(what, expected, out.contents())
                val checked = layout.checkedDrop(key, origin, to, into)
                if (checked == null) assertTrue(what, layout.addsDockDuplicate(out, rules))
            }
        }
    }

    // Stored format

    private fun decode(text: String) = WorkspaceFormat.decode(text, WorkspaceFormat.CURRENT)

    @Test
    fun `folders round-trip, with their names, items and order`() {
        val layout = ws(
            home(1, 2, page = 1) to folder(3, a, shortcut("tab\tand \"quotes\""), app("w", user = 10), name = "Travel ✈"),
            dock(0) to folder(4, b, c),
        )
        assertEquals(layout, decode(WorkspaceFormat.encode(layout)).workspace)
    }

    @Test
    fun `a folder line is one that older builds keep as it is`() {
        val line = WorkspaceFormat.encode(ws(home(0, 0) to folder(1, a, b)))
        val item = JSONObject(line).getJSONObject("item")
        assertEquals("folder", item.getString("kind"))
        // Every v3 build so far needs a "user" in an item it reads, and doesn't know this kind:
        // to them it's an unreadable entry, kept and written back.
        assertFalse(item.has("user"))
        assertFalse(JSONObject(line).has("spanX"))
    }

    @Test
    fun `items in a folder this build can't read are kept exactly`() {
        val future = """{"kind":"future","x":[1,2]}"""
        val nested = """{"kind":"folder","id":9,"name":"","items":[]}"""
        val widgetIn = """{"kind":"widget","id":5,"provider":"p/.W","user":0}"""
        val line = """{"container":"Home","page":0,"x":1,"y":1,"item":{"kind":"folder","id":2,"name":"n","items":[""" +
            """{"kind":"app","component":"com.example.a/.Main","user":0},$future,$nested,$widgetIn,"text",{"kind":"app"}]}}"""
        val decoded = decode(line).workspace.items.single().key as StoredItem.Folder
        assertEquals(a, decoded.children[0])
        assertTrue(decoded.children.drop(1).all { it is StoredItem.Opaque })
        val again = JSONObject(WorkspaceFormat.encode(decode(line).workspace)).getJSONObject("item").getJSONArray("items")
        val original = JSONObject(line).getJSONObject("item").getJSONArray("items")
        assertEquals(original.length(), again.length())
        for (i in 0 until original.length()) assertEquals(original.get(i).toString(), again.get(i).toString())
    }

    @Test
    fun `an unreadable item left alone when its folder collapses keeps its place as an unreadable line`() {
        val future = """{"kind":"future","id":1}"""
        val line = """{"container":"Home","page":2,"x":3,"y":1,"item":{"kind":"folder","id":2,"name":"","items":[$future,""" +
            """{"kind":"app","component":"com.example.a/.Main","user":0}]}}"""
        val collapsed = decode(line).workspace.removeDeep(rules) { it == a }
        val text = WorkspaceFormat.encode(collapsed)
        val back = decode(text).workspace.items.single()
        assertEquals(home(3, 1, page = 2), back.pos)
        assertTrue(back.key is StoredItem.Opaque)
        assertEquals(JSONObject(future).toString(), JSONObject(text).getJSONObject("item").toString())
    }

    @Test
    fun `malformed folders are kept as unreadable lines in their cells`() {
        val bad = listOf(
            """{"container":"Home","page":0,"x":1,"y":1,"item":{"kind":"folder","name":"n","items":[]}}""",
            """{"container":"Home","page":0,"x":1,"y":1,"item":{"kind":"folder","id":"1","items":[]}}""",
            """{"container":"Home","page":0,"x":1,"y":1,"item":{"kind":"folder","id":1,"name":5,"items":[]}}""",
            """{"container":"Home","page":0,"x":1,"y":1,"item":{"kind":"folder","id":1,"items":{}}}""",
            // A folder covering several cells isn't something this build writes.
            """{"container":"Home","page":0,"x":1,"y":1,"spanX":2,"spanY":1,"item":{"kind":"folder","id":1,"items":[]}}""",
        )
        for (line in bad) {
            val placed = decode(line).workspace.items.single()
            assertEquals(line, StoredItem.Opaque(line, placed.span.x, placed.span.y), placed.key)
            assertEquals(line, home(1, 1), placed.pos)
            assertEquals(line, WorkspaceFormat.encode(decode(line)))
        }
    }

    @Test
    fun `a folder without a name is unnamed`() {
        val line = """{"container":"Dock","page":0,"x":2,"y":0,"item":{"kind":"folder","id":1,"items":[]}}"""
        assertEquals(StoredItem.Folder(1, "", emptyList()), decode(line).workspace.items.single().key)
    }

    // Accessibility actions and names (#81)

    @Test
    fun `a new folder is named after a category most of its items share`() {
        assertEquals(7, suggestedCategory(listOf(7, 7)))
        assertEquals(7, suggestedCategory(listOf(7, 7, 3)))
        assertEquals(7, suggestedCategory(listOf(7, null, 7)))
        // Half isn't most.
        assertNull(suggestedCategory(listOf(7, 3)))
        assertNull(suggestedCategory(listOf(7, null)))
        assertNull(suggestedCategory(listOf(7, 7, 3, 3)))
        assertNull(suggestedCategory(listOf<Int?>(null, null)))
        assertNull(suggestedCategory(emptyList<Int>()))
    }

    @Test
    fun `neighbours are the cells around on the same page, or the dock slots either side`() {
        assertTrue(isNeighbour(home(1, 1), home(0, 0)))
        assertTrue(isNeighbour(home(1, 1), home(2, 1)))
        assertTrue(isNeighbour(home(1, 1), home(2, 2)))
        assertFalse(isNeighbour(home(1, 1), home(1, 1)))
        assertFalse(isNeighbour(home(1, 1), home(3, 1)))
        assertFalse(isNeighbour(home(1, 1), home(1, 1, page = 1)))
        assertFalse(isNeighbour(home(0, 3), dock(0)))
        assertTrue(isNeighbour(dock(1), dock(0)))
        assertTrue(isNeighbour(dock(1), dock(2)))
        assertFalse(isNeighbour(dock(0), dock(2)))
    }

    @Test
    fun `folders in reach are on the item's page or in the dock`() {
        assertTrue(isFolderInReach(home(0, 0), home(3, 3), homePage = 5))
        assertFalse(isFolderInReach(home(0, 0), home(3, 3, page = 1), homePage = 1))
        assertTrue(isFolderInReach(home(0, 0, page = 1), dock(2), homePage = 0))
        assertFalse(isFolderInReach(dock(1), dock(1), homePage = 0))
        // From the dock: the dock and the page showing.
        assertTrue(isFolderInReach(dock(1), dock(0), homePage = 0))
        assertTrue(isFolderInReach(dock(1), home(2, 2, page = 1), homePage = 1))
        assertFalse(isFolderInReach(dock(1), home(2, 2, page = 1), homePage = 0))
    }
}
