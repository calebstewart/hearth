package art.calebstew.launcher.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchTest {
    @Test
    fun `parses an autocomplete response`() {
        // As returned by suggestqueries.google.com with client=firefox.
        val json = """["weather in",["weather in pittsburgh","weather in ct","weather in chicago"],[],{"google:suggestsubtypes":[[512,650],[512],[512]]}]"""
        assertEquals(
            listOf("weather in pittsburgh", "weather in ct", "weather in chicago"),
            WebSearch.parseSuggestions(json, "weather in"),
        )
    }

    @Test
    fun `drops the query itself, blanks, duplicates and non-strings, and limits the count`() {
        val json = """["München",["münchen","München Flughafen","  ","münchen flughafen",42,null,"a","b","c","d"],[],{}]"""
        assertEquals(
            listOf("München Flughafen", "a", "b", "c"),
            WebSearch.parseSuggestions(json, " München ", limit = 4),
        )
    }

    @Test
    fun `malformed responses give no suggestions`() {
        listOf(
            "",
            "not json",
            "{}",
            "[]",
            "[\"q\"]",
            "[\"q\", \"not a list\"]",
            "[\"q\", {\"a\": 1}]",
            "[\"q\", [\"truncated",
            ")]}'\n[\"q\",[\"x\"]]",
        ).forEach { assertEquals("for <$it>", emptyList<String>(), WebSearch.parseSuggestions(it, "q")) }
    }

    @Test
    fun `urls encode the query and language`() {
        assertEquals(
            "https://suggestqueries.google.com/complete/search?client=firefox&ie=UTF-8&oe=UTF-8&hl=de-DE&q=m%C3%BCnchen+%26+co%3F%23",
            WebSearch.suggestUrl(" münchen & co?# ", "de-DE"),
        )
        assertEquals("https://www.google.com/search?q=a%2Bb+%3D+c", WebSearch.searchUrl("a+b = c"))
    }

    @Test
    fun `play store urls encode the query`() {
        assertEquals("market://search?q=m%C3%BCnchen+%26+co%3F%23&c=apps", WebSearch.playStoreUri(" münchen & co?# "))
        assertEquals("https://play.google.com/store/search?q=a%2Bb&c=apps", WebSearch.playStoreWebUrl("a+b"))
    }

    @Test
    fun `only queries of a sensible length are sent`() {
        assertFalse(WebSearch.maySuggest(""))
        assertFalse(WebSearch.maySuggest(" a "))
        assertTrue(WebSearch.maySuggest("ab"))
        assertTrue(WebSearch.maySuggest("x".repeat(WebSearch.MAX_QUERY_LENGTH)))
        assertFalse(WebSearch.maySuggest("x".repeat(WebSearch.MAX_QUERY_LENGTH + 1)))
    }

    private fun submit(labels: List<String>, query: String) = submitAction(labels, query, label = { it })

    @Test
    fun `search key launches the only app starting with the query`() {
        assertEquals(SubmitAction.LaunchApp("Chrome"), submit(listOf("Chrome"), "chr"))
        assertEquals(SubmitAction.LaunchApp("Café"), submit(listOf("Café", "Google Cast"), "CAFE"))
    }

    @Test
    fun `search key prefers an exact label over longer prefixes`() {
        assertEquals(SubmitAction.LaunchApp("Maps"), submit(listOf("Maps", "Maps.me"), "maps "))
    }

    @Test
    fun `search key falls back to the only word-prefix match`() {
        assertEquals(SubmitAction.LaunchApp("Google Maps"), submit(listOf("Google Maps", "Snapchat"), "maps"))
        // A label prefix beats word prefixes elsewhere.
        assertEquals(SubmitAction.LaunchApp("Maps.me"), submit(listOf("Google Maps", "Maps.me"), "maps"))
    }

    @Test
    fun `search key searches the web without a clear match`() {
        // Several prefix matches.
        assertEquals(SubmitAction.SearchWeb, submit(listOf("Calendar", "Camera", "Clock"), "c"))
        // Only a mid-word match.
        assertEquals(SubmitAction.SearchWeb, submit(listOf("Snapchat"), "ap"))
        // Several word-prefix matches.
        assertEquals(SubmitAction.SearchWeb, submit(listOf("Google Maps", "Offline Maps"), "maps"))
        // No apps at all.
        assertEquals(SubmitAction.SearchWeb, submit(emptyList(), "weather tomorrow"))
        // The same app in two profiles.
        assertEquals(SubmitAction.SearchWeb, submit(listOf("Chrome", "Chrome"), "chrome"))
    }

    private data class App(val label: String, val component: String, val personal: Boolean)

    private fun submitApps(apps: List<App>, query: String) =
        submitAction(apps, query, App::label) { tied -> personalCopyOfSameApp(tied, App::component, App::personal) }

    @Test
    fun `search key opens the personal copy when the only tie is one app in two profiles`() {
        val personal = App("Chrome", "com.android.chrome/Main", personal = true)
        val work = App("Chrome", "com.android.chrome/Main", personal = false)
        assertEquals(SubmitAction.LaunchApp(personal), submitApps(listOf(work, personal), "chrome"))
        assertEquals(SubmitAction.LaunchApp(personal), submitApps(listOf(personal, work), "chr"))
    }

    @Test
    fun `search key still searches the web for any other tie`() {
        val personal = App("Chrome", "com.android.chrome/Main", personal = true)
        val work = App("Chrome", "com.android.chrome/Main", personal = false)
        // A different app with the same label.
        val beta = App("Chrome", "com.chrome.beta/Main", personal = true)
        assertEquals(SubmitAction.SearchWeb, submitApps(listOf(personal, work, beta), "chrome"))
        // The same app twice but neither copy personal (e.g. two work profiles).
        assertEquals(SubmitAction.SearchWeb, submitApps(listOf(work, work.copy()), "chrome"))
        // Two personal copies (e.g. a clone profile) aren't a clear choice either.
        assertEquals(SubmitAction.SearchWeb, submitApps(listOf(personal, personal.copy()), "chrome"))
        // Different apps sharing a prefix.
        val calendar = App("Calendar", "cal/Main", personal = true)
        val camera = App("Camera", "cam/Main", personal = true)
        assertEquals(SubmitAction.SearchWeb, submitApps(listOf(calendar, camera), "ca"))
    }

    @Test
    fun `search key tie-break only applies within the best tier`() {
        val maps = App("Maps", "maps/Main", personal = true)
        val workMaps = App("Maps", "maps/Main", personal = false)
        val mapsMe = App("Maps.me", "mapsme/Main", personal = true)
        // The exact matches tie (one app in two profiles), so the personal copy opens despite Maps.me.
        assertEquals(SubmitAction.LaunchApp(maps), submitApps(listOf(mapsMe, workMaps, maps), "maps"))
    }

    @Test
    fun `search key does nothing without a query`() {
        assertEquals(SubmitAction.None, submit(listOf("Chrome"), "  "))
    }
}
