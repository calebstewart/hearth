package art.calebstew.launcher.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ContactSearchTest {
    private var nextId = 1L
    private fun c(name: String, starred: Boolean = false, work: Boolean = false, key: String? = null) =
        ContactCandidate(id = nextId++, lookupKey = key ?: name, name = name, starred = starred, work = work)

    private fun rank(items: List<ContactCandidate>, query: String, limit: Int = 10) =
        ContactSearch.rank(items, query, limit).map { it.name }

    @Test
    fun `name prefix, then word prefix, then contains, then other provider matches`() {
        val items = listOf(c("Joanna Lee"), c("Bob"), c("Anna Smith"), c("Mary Ann"), c("Hannah"))
        assertEquals(listOf("Anna Smith", "Mary Ann", "Joanna Lee", "Hannah", "Bob"), rank(items, "ann"))
    }

    @Test
    fun `starred first within a rank, then personal before work, else provider order`() {
        val items = listOf(c("Sam Work", work = true), c("Sam B"), c("Sam Star", starred = true), c("Sam A"))
        assertEquals(listOf("Sam Star", "Sam B", "Sam A", "Sam Work"), rank(items, "sam"))
    }

    @Test
    fun `case and accents are ignored and word breaks include hyphens`() {
        val items = listOf(c("Zoë Brontë"), c("Mary-Ann Hope"))
        assertEquals(listOf("Zoë Brontë"), rank(items, "BRONTE").take(1))
        assertEquals("Mary-Ann Hope", rank(items, "ann").first())
    }

    @Test
    fun `at most three by default, duplicates and blank names dropped`() {
        val items = listOf(c("Al", key = "k"), c("Al again", key = "k"), c(" "), c("Alan"), c("Alex"), c("Ali"))
        assertEquals(listOf("Al", "Alan", "Alex"), ContactSearch.rank(items, "al").map { it.name })
    }

    @Test
    fun `the same lookup key in personal and work is two contacts`() {
        val items = listOf(c("Pat", key = "k"), c("Pat", key = "k", work = true))
        assertEquals(2, ContactSearch.rank(items, "pat").size)
    }

    @Test
    fun `only queries of two to a hundred characters are searched`() {
        assertFalse(ContactSearch.maySearch(""))
        assertFalse(ContactSearch.maySearch(" a "))
        assertTrue(ContactSearch.maySearch("al"))
        assertFalse(ContactSearch.maySearch("x".repeat(101)))
        assertEquals(emptyList<String>(), rank(listOf(c("Al")), "  "))
    }

    @Test
    fun `monogram is the first letter or digit, upper-cased`() {
        assertEquals("A", ContactSearch.monogram("anna", Locale.ROOT))
        assertEquals("É", ContactSearch.monogram("  émile", Locale.ROOT))
        assertEquals("J", ContactSearch.monogram("(Jo)", Locale.ROOT))
        assertEquals("4", ContactSearch.monogram("+44 20 7946", Locale.ROOT))
        assertEquals("İ", ContactSearch.monogram("i", Locale.forLanguageTag("tr")))
        assertEquals("李", ContactSearch.monogram("李雷", Locale.ROOT))
        // A letter outside the BMP stays whole.
        assertEquals("𠀀", ContactSearch.monogram("𠀀x", Locale.ROOT))
    }

    @Test
    fun `no monogram without a letter or digit`() {
        assertNull(ContactSearch.monogram("", Locale.ROOT))
        assertNull(ContactSearch.monogram("☺ ♥ !", Locale.ROOT))
    }

    @Test
    fun `colour index is stable and in range`() {
        val keys = listOf("a", "0r1-ABC", "", "a long lookup key with spaces")
        for (key in keys) {
            val i = ContactSearch.colorIndex(key, 3)
            assertTrue(i in 0..2)
            assertEquals(i, ContactSearch.colorIndex(key, 3))
        }
    }

    @Test
    fun `best number prefers default, then primary, then first, skipping blanks`() {
        val rows = listOf(
            PhoneRow(1, "111", superPrimary = false, primary = false),
            PhoneRow(1, "112", superPrimary = false, primary = true),
            PhoneRow(2, " ", superPrimary = true, primary = true),
            PhoneRow(2, "221", superPrimary = false, primary = false),
            PhoneRow(3, "331", superPrimary = false, primary = true),
            PhoneRow(3, " 332 ", superPrimary = true, primary = false),
        )
        assertEquals(mapOf(1L to "112", 2L to "221", 3L to "332"), ContactSearch.bestNumbers(rows))
        assertEquals(emptyMap<Long, String>(), ContactSearch.bestNumbers(emptyList()))
    }
}
