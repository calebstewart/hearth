package art.calebstew.launcher.search

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class SettingsSearchTest {
    private class Screen(title: String, vararg keywords: String) {
        val title = normalizeForSearch(title)
        val keywords = keywords.map { normalizeForSearch(it) }
        override fun toString() = title
    }

    private val wifi = Screen("Wi-Fi", "wifi", "wireless", "internet", "network")
    private val network = Screen("Network & internet", "ethernet", "private DNS")
    private val display = Screen("Display", "brightness", "dark theme", "screen timeout")
    private val battery = Screen("Battery", "power", "charging")
    private val saver = Screen("Battery Saver", "power saving", "low power")
    private val accessibility = Screen("Accessibility", "TalkBack", "screen reader")
    private val dateTime = Screen("Date & time", "clock", "time zone")
    private val all = listOf(wifi, network, display, battery, saver, accessibility, dateTime)

    private fun match(query: String, limit: Int = 10) = SettingsSearch.match(all, query, { it.title }, { it.keywords }, limit)

    @Test
    fun `titles starting with the query come first, then title words, then keywords`() {
        // "net": Network's title, then Wi-Fi's keyword.
        assertEquals(listOf(network, wifi), match("net"))
        // "time": Date & time's title word, before Display's "screen timeout" keyword.
        assertEquals(listOf(dateTime, display), match("time"))
        // "pow": only keywords; ties keep the list's order.
        assertEquals(listOf(battery, saver), match("pow"))
    }

    @Test
    fun `keywords match from the start of any of their words`() {
        assertEquals(listOf(display), match("dark"))
        assertEquals(listOf(display), match("theme"))
        assertEquals(listOf(display), match("dark theme"))
        assertEquals(listOf(accessibility), match("reader"))
        // Not from the middle of a word.
        assertEquals(emptyList<Screen>(), match("ightness"))
        assertEquals(emptyList<Screen>(), match("alkback"))
    }

    @Test
    fun `case, accents and spacing don't matter`() {
        assertEquals(listOf(wifi), match("WI-FI"))
        assertEquals(listOf(wifi), match("  wifi "))
        assertEquals(listOf(accessibility), match("tálkbäck"))
        assertEquals(listOf(battery, saver), match("BATTERY"))
    }

    @Test
    fun `matching doesn't depend on the default locale`() {
        val default = Locale.getDefault()
        try {
            // Turkish lower-cases I to dotless ı; search must not.
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(listOf(wifi), match("WIFI"))
            assertEquals(listOf(network, wifi), match("INTERNET"))
        } finally {
            Locale.setDefault(default)
        }
    }

    @Test
    fun `short queries find nothing, and results are limited`() {
        assertEquals(emptyList<Screen>(), match(""))
        assertEquals(emptyList<Screen>(), match(" b "))
        assertEquals(listOf(battery, saver), match("ba"))
        assertEquals(SettingsSearch.MAX_RESULTS, SettingsSearch.match(List(10) { battery }, "batt", { it.title }, { it.keywords }).size)
    }
}
