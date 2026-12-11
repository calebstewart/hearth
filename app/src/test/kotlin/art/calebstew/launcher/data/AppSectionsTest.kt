package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** The drawer's fast scroller sections ([drawerIndex], [sectionAt], [fallbackLetter]). Letters by locale: [SectionLettersTest]. */
class AppSectionsTest {
    private val first: (String) -> String = { fallbackLetter(it, Locale.ENGLISH) }

    @Test
    fun `runs of the same letter are one section`() {
        val page = DrawerPage(DrawerTab.Personal, listOf(DrawerSection.Apps(listOf("1Password", "Amazon", "Asana", "Bank", "Calendar", "Camera"))))
        assertEquals(
            listOf(IndexSection("#", "1Password", 0), IndexSection("A", "Amazon", 1), IndexSection("B", "Bank", 3), IndexSection("C", "Calendar", 4)),
            drawerIndex(page, first),
        )
    }

    @Test
    fun `private space is one section after the apps, locked or not`() {
        val locked = DrawerPage(DrawerTab.Personal, listOf(DrawerSection.Apps(listOf("Bank", "Maps")), DrawerSection.PrivateLocked))
        assertEquals(listOf("B", "M", null), drawerIndex(locked, first).map { it.label })
        assertEquals(2, drawerIndex(locked, first).last().offset)

        val unlocked = DrawerPage(DrawerTab.Personal, listOf(DrawerSection.Apps(listOf("Bank")), DrawerSection.PrivateApps(listOf("Signal", "Wallet"))))
        val sections = drawerIndex(unlocked, first)
        assertEquals(listOf(IndexSection("B", "Bank", 0), IndexSection<String>(null, null, 1)), sections)
    }

    @Test
    fun `a paused work tab has no sections`() {
        assertEquals(emptyList<IndexSection<String>>(), drawerIndex(DrawerPage<String>(DrawerTab.Work, listOf(DrawerSection.WorkPaused)), first))
    }

    @Test
    fun `the scroller points at sections in proportion to their items`() {
        // Sections at 0 (#: 1 item), 1 (A: 9 items), 10 (B: 10 items); 20 items.
        val starts = listOf(0, 1, 10)
        assertEquals(0, sectionAt(starts, 0f, 20))
        assertEquals(1, sectionAt(starts, 0.1f, 20))
        assertEquals(1, sectionAt(starts, 0.45f, 20))
        assertEquals(2, sectionAt(starts, 0.5f, 20))
        assertEquals(2, sectionAt(starts, 1f, 20))
        // Out of range: clamped.
        assertEquals(0, sectionAt(starts, -1f, 20))
        assertEquals(2, sectionAt(starts, 2f, 20))
        assertEquals(-1, sectionAt(emptyList(), 0.5f, 20))
    }

    @Test
    fun `sections after a lead (suggestions) still span the track`() {
        // Five suggestion items, then sections at 5 and 15, to 25.
        val starts = listOf(5, 15)
        assertEquals(0, sectionAt(starts, 0f, 25))
        assertEquals(0, sectionAt(starts, 0.49f, 25))
        assertEquals(1, sectionAt(starts, 0.5f, 25))
    }

    @Test
    fun `first letters drop accents, keep their script, and file the rest under #`() {
        assertEquals("E", fallbackLetter("éclair", Locale.ENGLISH))
        assertEquals("A", fallbackLetter("  Ångström", Locale.ENGLISH))
        assertEquals("Ж", fallbackLetter("журнал", Locale.ENGLISH))
        assertEquals("地", fallbackLetter("地图", Locale.ENGLISH))
        assertEquals("한", fallbackLetter("한글", Locale.ENGLISH))
        assertEquals("#", fallbackLetter("7-Eleven", Locale.ENGLISH))
        assertEquals("#", fallbackLetter("😀 Emoji", Locale.ENGLISH))
        assertEquals("#", fallbackLetter("(Beta) App", Locale.ENGLISH))
        assertEquals("#", fallbackLetter("   ", Locale.ENGLISH))
    }
}
