package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetCatalogTest {
    private data class Group(val pkg: String, val app: String, val widgets: List<String>, val work: Boolean = false)

    private val groups = listOf(
        Group("com.android.calendar", "Calendar", listOf("Month", "Schedule")),
        Group("com.google.android.deskclock", "Clock", listOf("Analog clock", "Digital clock", "World clock")),
        Group("com.example.cafe", "Café Finder", listOf("Nearby")),
        Group("com.example.notes", "Notes", listOf("Note list", "Quick note")),
        Group("com.example.notes", "Notes", listOf("Note list"), work = true),
        Group("com.example.weather", "Weather", listOf("Forecast", "Today in the Clock app")),
    )

    private fun filter(query: String) = WidgetCatalog.filter(
        groups,
        query,
        appLabel = { it.app },
        widgets = { it.widgets },
        widgetLabel = { it },
        withWidgets = { g, w -> g.copy(widgets = w) },
    )

    private fun forApp(pkg: String?, work: Boolean?) =
        WidgetCatalog.forApp(groups, pkg, work, packageName = { it.pkg }, user = { it.work })

    @Test
    fun `an app's widgets are only its own, in its own profile`() {
        assertEquals(listOf(groups[3]), forApp("com.example.notes", work = false))
        assertEquals(listOf(groups[4]), forApp("com.example.notes", work = true))
        assertEquals(emptyList<Group>(), forApp("com.example.missing", work = false))
        assertEquals(groups, forApp(null, work = null))
    }

    @Test
    fun `a blank query keeps everything`() {
        assertEquals(groups, filter(""))
        assertEquals(groups, filter("   "))
    }

    @Test
    fun `a matching app name keeps all its widgets`() {
        val out = filter("calendar")
        assertEquals(listOf(groups[0]), out)
    }

    @Test
    fun `otherwise only the matching widgets are kept`() {
        val out = filter("schedule")
        assertEquals(listOf(groups[0].copy(widgets = listOf("Schedule"))), out)
    }

    @Test
    fun `matching ignores case and accents`() {
        assertEquals(listOf("Café Finder"), filter("CAFE").map { it.app })
        assertEquals(listOf("Café Finder"), filter("café").map { it.app })
    }

    @Test
    fun `both profiles' copies match`() {
        val out = filter("note")
        assertEquals(listOf(false, true), out.map { it.work })
        assertEquals(listOf("Note list", "Quick note"), out[0].widgets)
    }

    @Test
    fun `prefix matches come before mid-word ones, otherwise order is kept`() {
        // "clock": Clock's app name (prefix) and Weather's widget (word prefix) both match.
        assertEquals(listOf("Clock", "Weather"), filter("clock").map { it.app })
        assertEquals(listOf("Today in the Clock app"), filter("clock")[1].widgets)
        // "lock" is only mid-word: still found.
        assertEquals(listOf("Clock", "Weather"), filter("lock").map { it.app })
        // Word prefix ("list" in "Note list") ranks before mid-word ("ist" nowhere else).
        assertEquals(listOf("Notes", "Notes"), filter("list").map { it.app })
    }

    @Test
    fun `nothing matching gives nothing`() {
        assertTrue(filter("zzz").isEmpty())
    }

    private fun suggest(ranked: List<String>, limit: Int = 4, curated: List<String> = WidgetCatalog.CURATED) =
        WidgetCatalog.suggest(groups, ranked, packageName = { it.pkg }, eligible = { !it.work }, widgets = { it.widgets }, limit = limit, curated = curated)
            .map { (g, w) -> g.pkg to w }

    @Test
    fun `predicted apps come first, one widget each, then curated ones`() {
        val out = suggest(listOf("com.example.notes", "com.example.cafe", "com.missing"))
        assertEquals(
            listOf(
                "com.example.notes" to "Note list",
                "com.example.cafe" to "Nearby",
                "com.google.android.deskclock" to "Analog clock",
                "com.android.calendar" to "Month",
            ),
            out,
        )
    }

    @Test
    fun `an app ranked and curated appears once`() {
        val out = suggest(listOf("com.google.android.deskclock"), curated = listOf("com.google.android.deskclock", "com.example.weather"))
        assertEquals(listOf("com.google.android.deskclock" to "Analog clock", "com.example.weather" to "Forecast"), out)
    }

    @Test
    fun `work profile copies aren't suggested`() {
        val workOnly = listOf(Group("com.work", "Work app", listOf("W"), work = true))
        val out = WidgetCatalog.suggest(workOnly, listOf("com.work"), { it.pkg }, { !it.work }, { it.widgets })
        assertTrue(out.isEmpty())
    }

    @Test
    fun `suggestions stop at the limit`() {
        assertEquals(2, suggest(listOf("com.example.notes", "com.example.cafe", "com.example.weather"), limit = 2).size)
        assertTrue(suggest(listOf("com.example.notes"), limit = 0).isEmpty())
        assertTrue(suggest(emptyList(), curated = emptyList()).isEmpty())
    }

    @Test
    fun `a saved add's target is read back only when complete`() {
        assertEquals(ItemPos(Container.Home, 2, 3, 1), SavedWidgetAdd.of(4, "p/.W", 0, 2, 1, targetPage = 1, targetX = 2, targetY = 3)?.target)
        assertNull(SavedWidgetAdd.of(4, "p/.W", 0, 2, 1)?.target)
        assertNull(SavedWidgetAdd.of(4, "p/.W", 0, 2, 1, targetPage = 0, targetX = -1, targetY = 0)?.target)
        assertNull(SavedWidgetAdd.of(4, "p/.W", 0, 2, 1, targetPage = -1, targetX = 0, targetY = 0)?.target)
    }
}
