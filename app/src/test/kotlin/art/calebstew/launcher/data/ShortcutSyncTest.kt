package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutSyncTest {
    /** Stand-ins for ShortcutKey and PackageUser (which need Android's UserHandle). */
    private data class Key(val pkg: String, val id: String, val user: Int = 0)
    private data class Owner(val pkg: String, val user: Int)
    private data class Info(val id: String, val enabled: Boolean = true)

    private val owner: (Key) -> Owner = { Owner(it.pkg, it.user) }
    private val id: (Key) -> String = { it.id }

    private val chromeA = Key("chrome", "a")
    private val chromeB = Key("chrome", "b")
    private val contact = Key("contacts", "c")
    private val workContact = Key("contacts", "c", user = 10)

    @Test
    fun `each owner is queried once with the ids placed for it`() {
        val queries = mutableListOf<Pair<Owner, Set<String>>>()
        lookupPinned(listOf(chromeA, chromeB, contact, workContact), owner, id) { o, ids ->
            queries += o to ids
            emptyMap<String, Info>()
        }
        assertEquals(
            setOf(Owner("chrome", 0) to setOf("a", "b"), Owner("contacts", 0) to setOf("c"), Owner("contacts", 10) to setOf("c")),
            queries.toSet(),
        )
        assertEquals(3, queries.size)
    }

    @Test
    fun `lookup finds pinned, disabled and gone shortcuts, and unknown when the query fails`() {
        val result = lookupPinned(listOf(chromeA, chromeB, contact, workContact), owner, id) { o, _ ->
            when (o) {
                Owner("chrome", 0) -> mapOf("a" to Info("a", enabled = false))
                Owner("contacts", 0) -> mapOf("c" to Info("c"))
                else -> null // e.g. the work profile is paused
            }
        }
        assertEquals(PinnedLookup.Found(Info("a", enabled = false)), result[chromeA])
        assertEquals(PinnedLookup.Gone, result[chromeB])
        assertEquals(PinnedLookup.Found(Info("c")), result[contact])
        assertEquals(PinnedLookup.Unknown, result[workContact])
    }

    @Test
    fun `merge updates found shortcuts, drops and reports gone ones, keeps unknown ones`() {
        val known = mapOf(chromeA to Info("a"), chromeB to Info("b"), workContact to Info("c"))
        val placed = setOf(chromeA, chromeB, workContact, contact)
        val lookups = mapOf(
            chromeA to PinnedLookup.Found(Info("a", enabled = false)),
            chromeB to PinnedLookup.Gone,
            workContact to PinnedLookup.Unknown,
            contact to PinnedLookup.Found(Info("c")),
        )
        val state = mergePinned(known, placed, lookups)
        assertEquals(mapOf(chromeA to Info("a", enabled = false), workContact to Info("c"), contact to Info("c")), state.known)
        assertEquals(setOf(chromeB), state.gone)
    }

    @Test
    fun `merge forgets shortcuts no longer placed and ignores lookups for them`() {
        val known = mapOf(chromeA to Info("a"), chromeB to Info("b"))
        val state = mergePinned(known, placed = setOf(chromeA), lookups = mapOf(chromeB to PinnedLookup.Gone))
        assertEquals(mapOf(chromeA to Info("a")), state.known)
        assertTrue(state.gone.isEmpty())
    }

    @Test
    fun `merge keeps what was known for keys that were not looked up`() {
        val known = mapOf(chromeA to Info("a"))
        val state = mergePinned(known, placed = setOf(chromeA, contact), lookups = mapOf(contact to PinnedLookup.Found(Info("c"))))
        assertEquals(mapOf(chromeA to Info("a"), contact to Info("c")), state.known)
    }

    @Test
    fun `removing a shortcut keeps the owner's other shortcuts pinned`() {
        val out = unpinAfterChange(listOf(chromeA, chromeB, contact), listOf(chromeB, contact), owner, id)
        assertEquals(mapOf(Owner("chrome", 0) to setOf("b")), out)
    }

    @Test
    fun `removing an owner's last shortcut unpins everything for it`() {
        val out = unpinAfterChange(listOf(chromeA, contact), listOf(chromeA), owner, id)
        assertEquals(mapOf(Owner("contacts", 0) to emptySet<String>()), out)
    }

    @Test
    fun `profiles are separate owners`() {
        val out = unpinAfterChange(listOf(contact, workContact), listOf(contact), owner, id)
        assertEquals(mapOf(Owner("contacts", 10) to emptySet<String>()), out)
    }

    @Test
    fun `a shortcut placed twice stays pinned until both copies are removed`() {
        assertTrue(unpinAfterChange(listOf(chromeA, chromeA), listOf(chromeA), owner, id).isEmpty())
        assertEquals(mapOf(Owner("chrome", 0) to emptySet<String>()), unpinAfterChange(listOf(chromeA), emptyList(), owner, id))
    }

    @Test
    fun `moves and additions unpin nothing`() {
        assertTrue(unpinAfterChange(listOf(chromeA), listOf(chromeA, chromeB, contact), owner, id).isEmpty())
        assertTrue(unpinAfterChange(listOf(chromeA, contact), listOf(contact, chromeA), owner, id).isEmpty())
    }

    @Test
    fun `pinning a shortcut from an app's menu keeps the app's other pins`() {
        assertEquals(setOf("a", "b", "new"), idsToPin(pinnedNow = setOf("a"), placed = setOf("b"), id = "new"))
        // Pinned in the system but not on the workspace: left as it is.
        assertEquals(setOf("a", "new"), idsToPin(pinnedNow = setOf("a"), placed = emptySet(), id = "new"))
    }

    @Test
    fun `pinning falls back to the placed ids when the pinned ones can't be read`() {
        assertEquals(setOf("a", "new"), idsToPin(pinnedNow = null, placed = setOf("a"), id = "new"))
        assertEquals(setOf("new"), idsToPin(pinnedNow = null, placed = emptySet(), id = "new"))
    }

    @Test
    fun `pinning a shortcut already placed elsewhere pins it once`() {
        assertEquals(setOf("a"), idsToPin(pinnedNow = setOf("a"), placed = setOf("a"), id = "a"))
    }

    @Test
    fun `shortcuts pinned for a refused undo are unpinned, keeping the app's other pins`() {
        assertEquals(setOf("a", "b"), idsAfterUnpin(pinnedNow = setOf("a", "b", "x", "y"), placed = setOf("b"), ids = setOf("x", "y")))
        // One of them still placed (another copy): it stays pinned.
        assertEquals(setOf("a", "x"), idsAfterUnpin(pinnedNow = setOf("a", "x", "y"), placed = setOf("x"), ids = setOf("x", "y")))
        // The pinned ones can't be read: the placed ones.
        assertEquals(setOf("b"), idsAfterUnpin(pinnedNow = null, placed = setOf("b"), ids = setOf("x")))
    }

    // A layout taken in from another install (#101)

    @Test
    fun `gone shortcuts are removed when no layout is settling`() {
        val gone = setOf(chromeA, contact)
        assertEquals(GoneShortcuts(gone, emptySet(), emptySet()), goneShortcuts(gone, settling = false, repinTried = emptySet()))
        // Even ones tried before.
        assertEquals(GoneShortcuts(gone, emptySet(), emptySet()), goneShortcuts(gone, settling = false, repinTried = gone))
    }

    @Test
    fun `while a taken-in layout settles, gone shortcuts stay as placeholders and are pinned again once`() {
        val gone = setOf(chromeA, contact)
        assertEquals(GoneShortcuts(emptySet(), gone, gone), goneShortcuts(gone, settling = true, repinTried = emptySet()))
        // Still gone after pinning them: kept, not pinned again (that would only loop).
        assertEquals(GoneShortcuts(emptySet(), gone, setOf(contact)), goneShortcuts(gone, settling = true, repinTried = setOf(chromeA)))
        assertEquals(GoneShortcuts(emptySet(), gone, emptySet()), goneShortcuts(gone, settling = true, repinTried = gone))
    }

    @Test
    fun `restored shortcuts are pinned per owner, keeping each owner's pins and placed ids`() {
        val chromeC = Key("chrome", "c")
        val pinned = mapOf(Owner("chrome", 0) to setOf("x"), Owner("contacts", 10) to setOf("w"))
        val placed = mapOf(Owner("chrome", 0) to setOf("a", "b", "c"), Owner("contacts", 0) to setOf("c"))
        assertEquals(
            mapOf(
                Owner("chrome", 0) to setOf("x", "a", "b", "c"),
                // Pins couldn't be read: the placed ids and the restored one.
                Owner("contacts", 0) to setOf("c"),
                // A profile is its own owner.
                Owner("contacts", 10) to setOf("w", "c"),
            ),
            repinIds(listOf(chromeA, chromeC, contact, workContact), owner, id, { pinned[it] ?: if (it.user == 0 && it.pkg == "contacts") null else emptySet() }, { placed[it].orEmpty() }),
        )
        assertEquals(setOf("a", "b"), idsToPin(pinnedNow = null, placed = setOf("a"), ids = setOf("a", "b")))
    }
}
