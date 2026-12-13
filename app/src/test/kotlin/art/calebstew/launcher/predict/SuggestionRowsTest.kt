package art.calebstew.launcher.predict

import art.calebstew.launcher.data.ProfileKind
import art.calebstew.launcher.data.rankedSuggestions
import org.junit.Assert.assertEquals
import org.junit.Test

/** Splitting one ranking between the dock's suggested slots and the drawer's row (#159). */
class SuggestionRowsTest {
    private val ranked = ('a'..'j').map { it.toString() }

    private fun split(
        suggestions: List<String> = ranked,
        pinned: Set<String> = emptySet(),
        freeSlots: Int = 3,
        dockSuggestions: Boolean = true,
        row: Int = 4,
    ) = splitSuggestions(suggestions, { it }, pinned, freeSlots, dockSuggestions, row)

    @Test
    fun `drawer shows the next-ranked apps after the dock's suggestions`() {
        val rows = split()
        assertEquals(listOf("a", "b", "c"), rows.dock)
        assertEquals(listOf("d", "e", "f", "g"), rows.drawer)
    }

    @Test
    fun `pinned dock apps aren't suggested in the dock but aren't skipped by the drawer`() {
        // "a" and "c" are pinned: the dock suggests the best others, the drawer skips only those.
        val rows = split(pinned = setOf("a", "c"), freeSlots = 2)
        assertEquals(listOf("b", "d"), rows.dock)
        assertEquals(listOf("a", "c", "e", "f"), rows.drawer)
    }

    @Test
    fun `with dock suggestions off the drawer shows the top-ranked apps`() {
        val rows = split(dockSuggestions = false)
        assertEquals(emptyList<String>(), rows.dock)
        assertEquals(listOf("a", "b", "c", "d"), rows.drawer)
    }

    @Test
    fun `with every dock slot pinned the drawer shows the top-ranked apps`() {
        val rows = split(pinned = setOf("x", "y", "z", "w", "v"), freeSlots = 0)
        assertEquals(emptyList<String>(), rows.dock)
        assertEquals(listOf("a", "b", "c", "d"), rows.drawer)
    }

    @Test
    fun `a short ranking fills the drawer row with the dock's suggestions, best first`() {
        // Five apps: three go to the dock, two are left for a row of four.
        val rows = split(suggestions = ranked.take(5))
        assertEquals(listOf("a", "b", "c"), rows.dock)
        assertEquals(listOf("d", "e", "a", "b"), rows.drawer)
        // Fewer apps than the dock has slots: all in the dock, and all in the drawer too.
        val few = split(suggestions = listOf("a", "b"), freeSlots = 4)
        assertEquals(listOf("a", "b"), few.dock)
        assertEquals(listOf("a", "b"), few.drawer)
    }

    @Test
    fun `no suggestions or no room gives empty rows`() {
        assertEquals(SuggestionRows(emptyList<String>(), emptyList()), split(suggestions = emptyList()))
        assertEquals(emptyList<String>(), split(row = 0).drawer)
        assertEquals(listOf("a", "b", "c"), split(row = 0).dock)
    }

    @Test
    fun `the drawer row never repeats an app`() {
        for (free in 0..5) for (row in 0..6) for (size in 0..10) {
            val drawer = split(suggestions = ranked.take(size), freeSlots = free, row = row, pinned = setOf("b")).drawer
            assertEquals(drawer.distinct(), drawer)
            assertEquals(minOf(row, size), drawer.size)
        }
    }

    @Test
    fun `hidden, blocked and private space apps stay out of both rows`() {
        data class App(val pkg: String, val kind: ProfileKind)
        val apps = ranked.map { App(it, if (it == "c") ProfileKind.Private else ProfileKind.Personal) }
        val suggestions = rankedSuggestions(
            ranked, apps, App::pkg,
            maySuggest = { it.kind == ProfileKind.Personal },
            blocked = setOf("b"),
            isHidden = { it.pkg == "e" },
        )
        val rows = splitSuggestions(suggestions, App::pkg, emptySet(), freeDockSlots = 2, dockSuggestions = true, rowLength = 4)
        assertEquals(listOf("a", "d"), rows.dock.map { it.pkg })
        assertEquals(listOf("f", "g", "h", "i"), rows.drawer.map { it.pkg })
        // Short of apps, the fill stays within the allowed ones too.
        val short = splitSuggestions(suggestions.take(4), App::pkg, emptySet(), freeDockSlots = 2, dockSuggestions = true, rowLength = 4)
        assertEquals(listOf("f", "g", "a", "d"), short.drawer.map { it.pkg })
    }
}
