package art.calebstew.launcher.data.glance

import art.calebstew.launcher.data.glance.EventLineText.Parts
import art.calebstew.launcher.data.glance.EventLineText.TITLE_MARKER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EventLineTextTest {
    private val m = TITLE_MARKER

    @Test
    fun `title first, as in English`() {
        assertEquals(Parts("", " in 5 min"), EventLineText.split("$m in 5 min", "Standup"))
        assertEquals(Parts("", " now"), EventLineText.split(String.format("%1\$s now", m), "Standup"))
    }

    @Test
    fun `a translation can put the time first or wrap the title`() {
        assertEquals(Parts("15:00 ", ""), EventLineText.split(String.format("%2\$s %1\$s", m, "15:00"), "Standup"))
        assertEquals(Parts("« ", " » dans 5 min"), EventLineText.split("« $m » dans 5 min", "Standup"))
    }

    @Test
    fun `a missing title gives null, a repeated one is filled in`() {
        assertNull(EventLineText.split("in 5 min", "Standup"))
        assertEquals(Parts("", ": Standup now"), EventLineText.split("$m: $m now", "Standup"))
    }

    /** Every event line string, in every language, has the title placeholder once. */
    @Test
    fun `event line strings each have the title once`() {
        val res = File("src/main/res")
        assertTrue("run from the app module: ${res.absolutePath} missing", res.isDirectory)
        val files = res.listFiles { f -> f.isDirectory && f.name.startsWith("values") }!!
            .map { File(it, "strings.xml") }
            .filter { it.isFile }
        val names = Regex("""<(string|plurals) name="(event_now|event_at|event_in_minutes)"[^>]*>(.*?)</\1>""", RegexOption.DOT_MATCHES_ALL)
        val items = Regex("""<item\b[^>]*>(.*?)</item>""", RegexOption.DOT_MATCHES_ALL)
        var checked = 0
        for (file in files) {
            for (match in names.findAll(file.readText())) {
                val (kind, name, body) = match.destructured
                val texts = if (kind == "plurals") items.findAll(body).map { it.groupValues[1] }.toList() else listOf(body)
                assertTrue("${file.parentFile?.name}/$name: no items found", texts.isNotEmpty())
                for (text in texts) {
                    assertEquals("${file.parentFile?.name}/$name: \"$text\"", 1, text.split("%1\$s").size - 1)
                    checked++
                }
            }
        }
        assertTrue("found no event line strings", checked >= 4)
    }
}
