package art.calebstew.launcher.search

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutSearchTest {
    private data class S(val short: String, val long: String? = null)

    private fun match(items: List<S>, query: String, limit: Int = ShortcutSearch.MAX_RESULTS) =
        ShortcutSearch.match(items, query, { listOfNotNull(it.short, it.long).map(::normalizeForSearch) }, limit)
            .map { it.short }

    @Test
    fun `label prefixes rank before word prefixes, keeping order within a rank`() {
        val items = listOf(S("Navigate home"), S("New tab"), S("Start new chat"), S("New incognito tab"))
        assertEquals(listOf("New tab", "New incognito tab", "Start new chat"), match(items, "new"))
    }

    @Test
    fun `long labels count, case and accents are ignored`() {
        val items = listOf(S("Scan", "Scan a document"), S("Café menu"))
        assertEquals(listOf("Scan"), match(items, "DOCU"))
        assertEquals(listOf("Café menu"), match(items, "cafe"))
    }

    @Test
    fun `mid-word matches, short queries and no match give nothing`() {
        val items = listOf(S("Incognito tab"), S("Home"))
        assertEquals(emptyList<String>(), match(items, "cog"))
        assertEquals(emptyList<String>(), match(items, "h"))
        assertEquals(emptyList<String>(), match(items, " h "))
        assertEquals(emptyList<String>(), match(items, "weather"))
    }

    @Test
    fun `results are limited`() {
        val items = (1..10).map { S("Tab $it") }
        assertEquals(3, match(items, "tab", limit = 3).size)
        assertEquals(ShortcutSearch.MAX_RESULTS, match(items, "tab").size)
    }
}
