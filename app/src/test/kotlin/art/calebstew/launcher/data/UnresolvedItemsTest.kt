package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Entries that can't be read or resolved (#30): they keep their cells, survive saves, and go
 * only once their profile is known to be removed.
 */
class UnresolvedItemsTest {
    private val size = GridSize(homeColumns = 4, homeRows = 4, dockSlots = 3)
    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)

    private fun opaque(spanX: Int = 1, spanY: Int = 1) = StoredItem.Opaque("""{"kind":"widget"}""", spanX, spanY)
    private fun app(name: String, user: Long = 0) = StoredItem.App("com.example.$name/.Main", user)
    private fun <K> Workspace<K>.layout() = items.associate { it.pos to it.key }

    // Occupancy

    @Test
    fun `a multi-cell item occupies its whole block, on its own page only`() {
        val widget = PlacedItem<StoredItem>(opaque(spanX = 2, spanY = 2), home(1, 1))
        val ws = Workspace(listOf(widget))
        for (cell in listOf(home(1, 1), home(2, 1), home(1, 2), home(2, 2))) assertSame(widget, ws.at(cell))
        for (cell in listOf(home(0, 1), home(3, 1), home(1, 0), home(1, 3), home(1, 1, page = 1), dock(1))) assertNull(ws.at(cell))
    }

    @Test
    fun `spans don't apply in the dock`() {
        val ws = Workspace(listOf(PlacedItem<StoredItem>(opaque(spanX = 3), dock(0))))
        assertTrue(ws.at(dock(0)) != null)
        assertNull(ws.at(dock(1)))
    }

    @Test
    fun `nothing is added on top of an unreadable item`() {
        val ws = Workspace(listOf(PlacedItem<StoredItem>(opaque(spanX = 2), home(0, 0)), PlacedItem(opaque(), home(2, 0))))
        val out = ws.add(app("new"), Container.Home, size)!!
        assertEquals(home(3, 0), out.items.last().pos)
    }

    @Test
    fun `a new item dropped on an unreadable item goes to the nearest free cell`() {
        val ws = Workspace(listOf(PlacedItem<StoredItem>(opaque(spanX = 2, spanY = 2), home(0, 0))))
        val out = ws.drop(app("new"), from = null, to = home(1, 1), size)!!
        val landed = out.items.last().pos
        assertFalse(landed in listOf(home(0, 0), home(1, 0), home(0, 1), home(1, 1)))
        assertEquals(2, out.items.size)
    }

    @Test
    fun `an item moved onto a multi-cell item goes beside it, onto a one-cell one it swaps`() {
        val big = PlacedItem<StoredItem>(opaque(spanX = 2, spanY = 2), home(0, 0))
        val small = PlacedItem<StoredItem>(opaque(), home(3, 3))
        val a = PlacedItem<StoredItem>(app("a"), home(3, 0))
        val ws = Workspace(listOf(big, small, a))
        // The nearest free cell to (1,1): (2,1) and (1,2) are one away; the upper row wins.
        assertEquals(
            mapOf(home(0, 0) to big.key, home(3, 3) to small.key, home(2, 1) to a.key),
            ws.drop(a.key, from = a.pos, to = home(1, 1), size)!!.layout(),
        )
        assertEquals(
            mapOf(home(0, 0) to big.key, home(3, 0) to small.key, home(3, 3) to a.key),
            ws.drop(a.key, from = a.pos, to = home(3, 3), size)!!.layout(),
        )
    }

    @Test
    fun `an unreadable item keeps its page from being removed`() {
        val ws = Workspace(listOf(PlacedItem<StoredItem>(app("a"), home(0, 0)), PlacedItem(opaque(), home(1, 1, page = 2))))
        assertEquals(mapOf(home(0, 0) to app("a"), home(1, 1, page = 1) to opaque()), ws.removeEmptyPages().layout())
    }

    @Test
    fun `removing by position removes an unreadable item`() {
        val ws = Workspace(listOf(PlacedItem<StoredItem>(opaque(spanX = 2), home(0, 0))))
        assertTrue(ws.remove(home(0, 0)).items.isEmpty())
    }

    // Reconciling with the user's profiles

    /** Test key: a resolved item (name, user) or an unresolved stored entry. */
    private sealed interface Key {
        data class Resolved(val name: String, val user: Long) : Key
        // Like WorkspaceItem.Unresolved: an unreadable entry's span is its footprint.
        data class Unresolved(val stored: StoredItem) : Key, Spanned {
            override val spanX: Int get() = (stored as? Spanned)?.spanX ?: 1
            override val spanY: Int get() = (stored as? Spanned)?.spanY ?: 1
        }
    }

    private fun Workspace<Key>.reconcile(live: Set<Long>, resolvable: Set<Long> = live, removed: Set<String> = emptySet()) =
        reconcileProfiles(
            liveSerials = live,
            unresolved = { (it as? Key.Unresolved)?.stored },
            resolve = { stored ->
                when (stored) {
                    is StoredItem.App -> if (stored.userSerial in resolvable) Key.Resolved(stored.component, stored.userSerial) else null
                    else -> null
                }
            },
            isRemoved = { it is Key.Resolved && it.name in removed },
        )

    @Test
    fun `entries of a profile that is back resolve again`() {
        val ws = Workspace<Key>(listOf(PlacedItem(Key.Unresolved(app("w", user = 10)), home(0, 0))))
        assertEquals(mapOf(home(0, 0) to Key.Resolved("com.example.w/.Main", 10)), ws.reconcile(live = setOf(0, 10)).layout())
    }

    @Test
    fun `entries that resolve are kept even if their profile isn't listed`() {
        // E.g. private space left out of the profile lists while Hearth isn't the default home app.
        val ws = Workspace<Key>(listOf(PlacedItem(Key.Unresolved(app("p", user = 11)), home(0, 0))))
        assertEquals(
            mapOf(home(0, 0) to Key.Resolved("com.example.p/.Main", 11)),
            ws.reconcile(live = setOf(0), resolvable = setOf(0, 11)).layout(),
        )
    }

    @Test
    fun `entries of a live profile that still don't resolve are kept as they are`() {
        val ws = Workspace<Key>(listOf(PlacedItem(Key.Unresolved(app("w", user = 10)), dock(1))))
        assertEquals(ws, ws.reconcile(live = setOf(0, 10), resolvable = setOf(0)))
    }

    @Test
    fun `entries of a removed profile are dropped, unreadable ones are kept`() {
        val ws = Workspace<Key>(
            listOf(
                PlacedItem(Key.Unresolved(app("w", user = 10)), home(0, 0)),
                PlacedItem(Key.Unresolved(StoredItem.Shortcut("p", "s", 10)), dock(0)),
                PlacedItem(Key.Unresolved(opaque(spanX = 2)), home(1, 0)),
                PlacedItem(Key.Resolved("a", 0), home(3, 0)),
            ),
        )
        assertEquals(
            mapOf(home(1, 0) to Key.Unresolved(opaque(spanX = 2)), home(3, 0) to Key.Resolved("a", 0)),
            ws.reconcile(live = setOf(0)).layout(),
        )
    }

    @Test
    fun `resolved items are only dropped when their profile is gone`() {
        val ws = Workspace<Key>(listOf(PlacedItem(Key.Resolved("a", 0), home(0, 0)), PlacedItem(Key.Resolved("w", 10), home(1, 0))))
        assertEquals(ws, ws.reconcile(live = setOf(0)))
        assertEquals(mapOf(home(0, 0) to Key.Resolved("a", 0)), ws.reconcile(live = setOf(0), removed = setOf("w")).layout())
    }

    // The whole cycle, as LauncherPrefs does it: load, save while a profile is missing, reload.

    @Test
    fun `a layout saved while a profile was unavailable loses nothing`() {
        val widget = """{"container":"Home","page":0,"x":2,"y":0,"spanX":2,"item":{"kind":"widget","id":1}}"""
        val stored = listOf(
            """{"container":"Home","page":0,"x":0,"y":0,"item":{"kind":"app","component":"com.example.a/.Main","user":0}}""",
            """{"container":"Home","page":0,"x":1,"y":0,"item":{"kind":"app","component":"com.example.w/.Main","user":10}}""",
            widget,
            "garbage from the future",
        ).joinToString("\n")

        // Profile 10 doesn't resolve at startup.
        val decoded = WorkspaceFormat.decode(stored, WorkspaceFormat.CURRENT)
        val loaded = decoded.workspace.mapKeysNotNull { s ->
            if (s is StoredItem.App && s.userSerial == 0L) Key.Resolved(s.component, 0) else Key.Unresolved(s)
        }
        // The user adds an app: it doesn't go on top of the unresolved app or the widget.
        val edited = loaded.add(Key.Resolved("com.example.b/.Main", 0), Container.Home, size)!!
        assertEquals(home(0, 1), edited.items.last().pos)

        // Saved and loaded again, the unresolved entries are all still there.
        val toStored = { k: Key ->
            when (k) {
                is Key.Resolved -> StoredItem.App(k.name, k.user)
                is Key.Unresolved -> k.stored
            }
        }
        val saved = WorkspaceFormat.encode(edited.mapKeysNotNull(toStored), decoded.unplaced)
        val reloaded = WorkspaceFormat.decode(saved, WorkspaceFormat.CURRENT)
        assertEquals(edited.mapKeysNotNull(toStored), reloaded.workspace)
        assertEquals(listOf("garbage from the future"), reloaded.unplaced)
        assertTrue(widget in saved.lines())
    }

    // Already placed (#34): an unresolved entry counts as the item it will resolve to.

    private fun Workspace<Key>.holds(key: Key.Resolved, container: Container? = null) =
        holds(key, StoredItem.App(key.name, key.user), container) { (it as? Key.Unresolved)?.stored }

    @Test
    fun `an app whose entry is unresolved counts as placed`() {
        val ws = Workspace<Key>(listOf(PlacedItem(Key.Unresolved(app("w", user = 10)), dock(1))))
        assertTrue(ws.holds(Key.Resolved("com.example.w/.Main", 10)))
        assertTrue(ws.holds(Key.Resolved("com.example.w/.Main", 10), Container.Dock))
        // Written in full rather than short form: the same activity.
        assertTrue(ws.holds(Key.Resolved("com.example.w/com.example.w.Main", 10), Container.Dock))
        assertFalse(ws.holds(Key.Resolved("com.example.w/.Main", 10), Container.Home))
        // Another profile's copy, or another app, is not the same item.
        assertFalse(ws.holds(Key.Resolved("com.example.w/.Main", 0)))
        assertFalse(ws.holds(Key.Resolved("com.example.x/.Main", 10)))
    }

    @Test
    fun `a resolved item counts as placed, an unreadable entry never matches`() {
        val ws = Workspace<Key>(listOf(PlacedItem(Key.Resolved("a", 0), dock(0)), PlacedItem(Key.Unresolved(opaque()), dock(1))))
        assertTrue(ws.holds(Key.Resolved("a", 0), Container.Dock))
        assertFalse(ws.holds(Key.Resolved("b", 0)))
    }

    @Test
    fun `shortcuts are the same item by package, id and profile`() {
        val stored = StoredItem.Shortcut("p", "s", 10)
        assertTrue(stored.isSameItem(StoredItem.Shortcut("p", "s", 10)))
        assertFalse(stored.isSameItem(StoredItem.Shortcut("p", "s", 0)))
        assertFalse(stored.isSameItem(StoredItem.Shortcut("p", "t", 10)))
        assertFalse(stored.isSameItem(app("p", user = 10)))
        assertFalse(opaque().isSameItem(opaque()))
    }

    // A smaller dock (#34): nothing is dropped.

    @Test
    fun `dock entries past a smaller dock move home, unresolved and unreadable ones included`() {
        val ws = Workspace<Key>(
            listOf(
                PlacedItem(Key.Resolved("d0", 0), dock(0)),
                PlacedItem(Key.Resolved("d1", 0), dock(1)),
                PlacedItem(Key.Unresolved(app("w", user = 10)), dock(2)),
                PlacedItem(Key.Unresolved(opaque()), dock(3)),
                PlacedItem(Key.Resolved("h", 0), home(0, 0)),
            ),
        )
        val out = ws.fitTo(size.copy(dockSlots = 2))
        assertEquals(ws.items.map { it.key }.toSet(), out.items.map { it.key }.toSet())
        assertEquals(
            mapOf(
                dock(0) to Key.Resolved("d0", 0),
                dock(1) to Key.Resolved("d1", 0),
                home(0, 0) to Key.Resolved("h", 0),
                home(1, 0) to Key.Unresolved(app("w", user = 10)),
                home(2, 0) to Key.Unresolved(opaque()),
            ),
            out.layout(),
        )
    }

    @Test
    fun `a dock entry with a span keeps it at home, within the grid, on a new page if need be`() {
        // A malformed wide line in the dock (a widget line, say), with the home page full.
        val full = size.positions(Container.Home).map { PlacedItem<StoredItem>(app("a${it.x}${it.y}"), it) }
        val docked = PlacedItem<StoredItem>(app("d"), dock(0))
        val wide = PlacedItem<StoredItem>(opaque(spanX = 9), dock(2))
        val out = Workspace(full + docked + wide).fitTo(size.copy(dockSlots = 1))
        val moved = out.items.single { it.key == wide.key }
        assertEquals(home(0, 0, page = 1), moved.pos)
        assertEquals(Span(4, 1), moved.span)
        assertEquals(full.size + 2, out.items.size)
    }

    // Dropping an app from the drawer into the dock (#42)

    /** No folders; the same item as LauncherPrefs has it: equal, or the same once resolved. */
    private val sameness = object : FolderRules<Key> by noFolders() {
        override fun isSame(a: Key, b: Key) = a == b || a.stored().isSameItem(b.stored())
    }

    /** Whether LauncherViewModel.drop refuses this drop for a second dock copy ([addsDockDuplicate]). */
    private fun Workspace<Key>.duplicates(key: Key.Resolved, from: ItemPos?, to: ItemPos) =
        drop(key, from, to, size)?.let { addsDockDuplicate(it, sameness) } ?: false

    @Test
    fun `an app from the drawer isn't pinned to the dock twice, resolved or not`() {
        val a = Key.Resolved("com.example.a/.Main", 0)
        val w = Key.Resolved("com.example.w/.Main", 10)
        val ws = Workspace<Key>(
            listOf(
                PlacedItem(a, dock(0)),
                PlacedItem(Key.Unresolved(app("w", user = 10)), dock(1)),
            ),
        )
        assertTrue(ws.duplicates(a, from = null, to = dock(2)))
        // Onto its own slot too: that would still be a second copy.
        assertTrue(ws.duplicates(a, from = null, to = dock(0)))
        // Its entry is unresolved (its profile wasn't available at start-up, say).
        assertTrue(ws.duplicates(w, from = null, to = dock(2)))
        // Another app, or the same app in another profile, may be pinned.
        assertFalse(ws.duplicates(Key.Resolved("com.example.b/.Main", 0), from = null, to = dock(2)))
        assertFalse(ws.duplicates(Key.Resolved("com.example.a/.Main", 10), from = null, to = dock(2)))
        // Onto home it's fine: home may hold copies of a docked app.
        assertFalse(ws.duplicates(a, from = null, to = home(0, 0)))
    }

    @Test
    fun `moves within the dock and from home to the dock are still allowed`() {
        val a = Key.Resolved("com.example.a/.Main", 0)
        val b = Key.Resolved("com.example.b/.Main", 0)
        val ws = Workspace<Key>(listOf(PlacedItem(a, dock(0)), PlacedItem(b, home(1, 1))))
        assertFalse(ws.duplicates(a, from = dock(0), to = dock(2)))
        assertFalse(ws.duplicates(b, from = home(1, 1), to = dock(1)))
        // And the moves themselves go through.
        assertEquals(a, ws.drop(a, dock(0), dock(2), size)!!.layout()[dock(2)])
        assertEquals(b, ws.drop(b, home(1, 1), dock(1), size)!!.layout()[dock(1)])
    }

    // Moving an app's home copy into the dock (#45)

    private val a = Key.Resolved("com.example.a/.Main", 0)
    private val b = Key.Resolved("com.example.b/.Main", 0)

    private fun Key.stored(): StoredItem = when (this) {
        is Key.Resolved -> StoredItem.App(name, user)
        is Key.Unresolved -> stored
    }

    /** Dock entries that are [key], resolved or not. */
    private fun Workspace<Key>.dockCopies(key: Key.Resolved) =
        inContainer(Container.Dock).count { it.key.stored().isSameItem(key.stored()) }

    /** What LauncherViewModel.drop does: refuse a duplicate, otherwise drop. */
    private fun Workspace<Key>.checkedDrop(key: Key.Resolved, from: ItemPos?, to: ItemPos) =
        if (duplicates(key, from, to)) null else drop(key, from, to, size)

    @Test
    fun `a home copy isn't moved into the dock beside the dock's own copy`() {
        val ws = Workspace<Key>(listOf(PlacedItem(a, dock(0)), PlacedItem(a, home(1, 1))))
        // Onto a free slot.
        assertTrue(ws.duplicates(a, from = home(1, 1), to = dock(2)))
        assertNull(ws.checkedDrop(a, home(1, 1), dock(2)))
        // Onto another app's slot: that would swap, but still give two copies.
        val withB = Workspace(ws.items + PlacedItem(b, dock(1)))
        assertTrue(withB.duplicates(a, from = home(1, 1), to = dock(1)))
        // Unchecked, both would indeed give two dock copies.
        assertEquals(2, ws.drop(a, home(1, 1), dock(2), size)!!.dockCopies(a))
        assertEquals(2, withB.drop(a, home(1, 1), dock(1), size)!!.dockCopies(a))
    }

    @Test
    fun `a home copy isn't moved into the dock while an unresolved copy is there`() {
        val w = Key.Resolved("com.example.w/.Main", 10)
        // Stored in the long form: still the same app.
        val stored = Key.Unresolved(StoredItem.App("com.example.w/com.example.w.Main", 10))
        val ws = Workspace<Key>(listOf(PlacedItem(stored, dock(0)), PlacedItem(w, home(0, 0))))
        assertTrue(ws.duplicates(w, from = home(0, 0), to = dock(1)))
        // Onto the unresolved copy it swaps: one copy each in the dock and at home.
        assertFalse(ws.duplicates(w, from = home(0, 0), to = dock(0)))
        val out = ws.checkedDrop(w, home(0, 0), dock(0))!!
        assertEquals(mapOf(dock(0) to w, home(0, 0) to stored), out.layout())
    }

    @Test
    fun `a home copy dropped on the dock's own copy swaps with it`() {
        val ws = Workspace<Key>(listOf(PlacedItem(a, dock(1)), PlacedItem(b, dock(0)), PlacedItem(a, home(2, 3))))
        assertFalse(ws.duplicates(a, from = home(2, 3), to = dock(1)))
        val out = ws.checkedDrop(a, home(2, 3), dock(1))!!
        assertEquals(mapOf(dock(0) to b, dock(1) to a, home(2, 3) to a), out.layout())
        assertEquals(1, out.dockCopies(a))
    }

    @Test
    fun `a home copy dropped on a dock copy it can't swap with is refused`() {
        // A malformed dock entry with a span: drop wouldn't swap, but put the home copy beside it.
        val ws = Workspace<Key>(listOf(PlacedItem(a, dock(0), Span(2, 1)), PlacedItem(a, home(0, 0))))
        assertEquals(2, ws.drop(a, home(0, 0), dock(0), size)!!.dockCopies(a))
        assertTrue(ws.duplicates(a, from = home(0, 0), to = dock(0)))
    }

    @Test
    fun `a stale drag origin counts as a new item`() {
        // The home copy was removed (or moved) while it was being dragged: drop adds a new copy.
        val ws = Workspace<Key>(listOf(PlacedItem(a, dock(0)), PlacedItem(b, home(1, 1))))
        assertTrue(ws.duplicates(a, from = home(1, 1), to = dock(2)))
        assertTrue(ws.duplicates(a, from = home(3, 3), to = dock(0)))
        assertFalse(ws.duplicates(b, from = home(3, 3), to = dock(2)))
    }

    @Test
    fun `dock moves, other apps and drops at home still go through when the dock has a copy`() {
        val other = Key.Resolved("com.example.a/.Main", 10)
        val ws = Workspace<Key>(
            listOf(
                PlacedItem(a, dock(0)),
                PlacedItem(b, dock(1)),
                PlacedItem(a, home(0, 0)),
                PlacedItem(other, home(1, 0)),
                PlacedItem(Key.Resolved("com.example.c/.Main", 0), home(2, 0)),
            ),
        )
        // Within the dock: to a free slot, and swapping with another app.
        assertEquals(mapOf(dock(2) to a, dock(1) to b), ws.checkedDrop(a, dock(0), dock(2))!!.inContainer(Container.Dock).associate { it.pos to it.key })
        assertEquals(mapOf(dock(1) to a, dock(0) to b), ws.checkedDrop(a, dock(0), dock(1))!!.inContainer(Container.Dock).associate { it.pos to it.key })
        assertEquals(b, ws.checkedDrop(b, dock(1), dock(2))!!.layout()[dock(2)])
        // From home: the same app in another profile, and an app not in the dock (swapping too).
        assertEquals(other, ws.checkedDrop(other, home(1, 0), dock(2))!!.layout()[dock(2)])
        val swapped = ws.checkedDrop(Key.Resolved("com.example.c/.Main", 0), home(2, 0), dock(1))!!
        assertEquals(Key.Resolved("com.example.c/.Main", 0), swapped.layout()[dock(1)])
        assertEquals(b, swapped.layout()[home(2, 0)])
        // Within home, and a dock copy moved home.
        assertEquals(a, ws.checkedDrop(a, home(0, 0), home(3, 3))!!.layout()[home(3, 3)])
        assertEquals(a, ws.checkedDrop(a, dock(0), home(3, 3))!!.layout()[home(3, 3)])
    }

    @Test
    fun `no drop adds a dock copy, and only drops that would are refused`() {
        val c = Key.Resolved("com.example.c/.Main", 0)
        val layouts = listOf<List<PlacedItem<Key>>>(
            listOf(PlacedItem(a, dock(0)), PlacedItem(a, home(0, 0)), PlacedItem(b, home(1, 0))),
            listOf(PlacedItem(a, dock(0)), PlacedItem(b, dock(1)), PlacedItem(a, home(0, 0)), PlacedItem(c, home(1, 0))),
            listOf(PlacedItem(a, dock(2)), PlacedItem(b, dock(1)), PlacedItem(c, dock(0)), PlacedItem(a, home(3, 3)), PlacedItem(b, home(0, 0))),
            listOf(PlacedItem(Key.Unresolved(app("a")), dock(1)), PlacedItem(a, home(2, 2)), PlacedItem(b, dock(0))),
            listOf(PlacedItem(b, home(1, 1)), PlacedItem(c, dock(2)), PlacedItem(a, home(0, 0))),
        ).map { Workspace<Key>(it) }
        val targets = size.positions(Container.Dock) + size.positions(Container.Home)
        val apps = listOf(a, b, c)
        for (ws in layouts) {
            val drags = ws.items.mapNotNull { placed -> (placed.key as? Key.Resolved)?.let { it to placed.pos } } +
                apps.map { it to null }
            for ((key, from) in drags) for (to in targets) {
                val unchecked = ws.drop(key, from, to, size)
                val refused = ws.duplicates(key, from, to)
                val what = "$key from $from to $to in ${ws.layout()}"
                // Any app, not only the dragged one: a swap can bring the other one into the dock.
                val added = unchecked != null && apps.any { it -> unchecked.dockCopies(it) > maxOf(ws.dockCopies(it), 1) }
                assertEquals(what, added, refused)
            }
        }
    }

    @Test
    fun `a dock app isn't swapped with a home copy of another docked app`() {
        // The swap would put the home copy of a in the dock beside the dock's own a.
        val ws = Workspace<Key>(listOf(PlacedItem(a, dock(0)), PlacedItem(b, dock(1)), PlacedItem(a, home(0, 0))))
        assertEquals(2, ws.drop(b, dock(1), home(0, 0), size)!!.dockCopies(a))
        assertNull(ws.checkedDrop(b, dock(1), home(0, 0)))
        // To any other home cell it goes.
        assertEquals(b, ws.checkedDrop(b, dock(1), home(1, 0))!!.layout()[home(1, 0)])
    }
}
