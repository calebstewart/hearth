package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Apps hidden from the drawer (#120): what they're left out of, and how they're stored. */
class HiddenAppsTest {
    private data class App(val name: String, val kind: ProfileKind, val pkg: String = "com.example.${name.lowercase()}")

    private val amazon = App("Amazon", ProfileKind.Personal)
    private val asana = App("Asana", ProfileKind.Personal)
    private val bank = App("Bank", ProfileKind.Personal)
    private val chrome = App("Chrome", ProfileKind.Work)
    private val slack = App("Slack", ProfileKind.Work)
    private val signal = App("Signal", ProfileKind.Private)
    private val apps = listOf(amazon, asana, bank, chrome, slack, signal)

    private fun hiding(vararg hidden: App): (App) -> Boolean = { it in hidden }

    private fun listed(pages: List<DrawerPage<App>>): List<App> = pages.flatMap { page ->
        page.sections.flatMap { section ->
            when (section) {
                is DrawerSection.Apps -> section.apps
                is DrawerSection.PrivateApps -> section.apps
                else -> emptyList()
            }
        }
    }

    // Stored form

    @Test
    fun `entries are stored as package and profile serial`() {
        val app = HiddenApp("com.example.maps", 10)
        assertEquals("com.example.maps#10", app.key)
        assertEquals(app, HiddenApp.parse(app.key))
        assertNull(HiddenApp.parse("com.example.maps"))
        assertNull(HiddenApp.parse("#0"))
        assertNull(HiddenApp.parse("com.example.maps#work"))
    }

    @Test
    fun `an import maps the main profile and keeps other profiles' serials`() {
        val keys = setOf("com.example.maps#0", "com.example.slack#10", "com.example.notes#7", "garbage")
        // Written where the main profile was 0; here it is 7: what was 7 there can't be ours.
        assertEquals(setOf("com.example.maps#7", "com.example.slack#10"), HiddenApp.adopt(keys, from = 0, to = 7))
        // The same device: nothing changes (but unreadable entries go).
        assertEquals(setOf("com.example.maps#0", "com.example.slack#10", "com.example.notes#7"), HiddenApp.adopt(keys, from = 0, to = 0))
        // Unknown origin: the main profile is taken to have been 0.
        assertEquals(setOf("com.example.maps#7", "com.example.slack#10"), HiddenApp.adopt(keys, from = null, to = 7))
    }

    // The drawer

    @Test
    fun `hidden apps are absent from the drawer's pages and sections`() {
        val pages = drawerPages(apps, App::kind, WorkProfileState.Active, PrivateSpaceState.Unlocked, hiding(asana, chrome))
        assertEquals(listOf(amazon, bank, signal, slack), listed(pages).sortedBy { it.name })
        assertEquals(DrawerSection.Apps(listOf(amazon, bank)), pages[0].sections[0])
        assertEquals(DrawerSection.Apps(listOf(slack)), pages[1].sections[0])

        // Hiding both A apps takes the A section off the fast scroller.
        val letter: (App) -> String = { fallbackLetter(it.name, Locale.ENGLISH) }
        val personal = drawerPages(apps, App::kind, WorkProfileState.Active, PrivateSpaceState.Locked, hiding(amazon, asana))[0]
        assertEquals(listOf(IndexSection("B", bank, 0), IndexSection<App>(null, null, 1)), drawerIndex(personal, letter))
    }

    @Test
    fun `unhiding puts an app back where it was`() {
        val before = drawerPages(apps, App::kind, WorkProfileState.Active, PrivateSpaceState.Unlocked)
        assertEquals(before, drawerPages(apps, App::kind, WorkProfileState.Active, PrivateSpaceState.Unlocked) { false })
        assertTrue(asana in listed(before))
    }

    @Test
    fun `hiding never changes private space`() {
        // Even if an entry matched a private app, it stays in its section (and only while unlocked).
        val unlocked = drawerPages(apps, App::kind, WorkProfileState.Absent, PrivateSpaceState.Unlocked, hiding(signal))
        assertEquals(DrawerSection.PrivateApps(listOf(signal)), unlocked.single().sections.last())
        val locked = drawerPages(apps, App::kind, WorkProfileState.Absent, PrivateSpaceState.Locked, hiding(signal))
        assertEquals(DrawerSection.PrivateLocked, locked.single().sections.last())
        assertTrue(isHiddenApp(ProfileKind.Personal, isStored = true))
        assertTrue(isHiddenApp(ProfileKind.Work, isStored = true))
        assertFalse(isHiddenApp(ProfileKind.Private, isStored = true))
        assertFalse(isHiddenApp(ProfileKind.Personal, isStored = false))
        // Only personal and work apps (of known kind) may be hidden.
        assertFalse(mayHide(null))
        assertTrue(mayHide(null, isMainProfile = true))
    }

    // Search

    @Test
    fun `search finds hidden apps only if the setting says so`() {
        val hidden = hiding(asana, chrome)
        assertEquals(apps - signal, searchable(apps, App::kind, PrivateSpaceState.Locked, hidden, showHidden = true))
        assertEquals(listOf(amazon, bank, slack), searchable(apps, App::kind, PrivateSpaceState.Locked, hidden, showHidden = false))
        // Private space follows its lock alone.
        assertEquals(listOf(amazon, bank, slack, signal), searchable(apps, App::kind, PrivateSpaceState.Unlocked, hiding(asana, chrome, signal), showHidden = false))
        // Without hidden apps nothing changes.
        assertEquals(apps - signal, searchable(apps, App::kind, PrivateSpaceState.Locked))
    }

    // Suggestions and new installs

    @Test
    fun `hidden apps are never suggested`() {
        val ranked = listOf(bank.pkg, asana.pkg, chrome.pkg, amazon.pkg)
        val personal: (App) -> Boolean = { it.kind == ProfileKind.Personal }
        assertEquals(listOf(bank, amazon), rankedSuggestions(ranked, apps, App::pkg, personal, blocked = emptySet(), isHidden = hiding(asana)))
        assertEquals(listOf(amazon), rankedSuggestions(ranked, apps, App::pkg, personal, blocked = setOf(bank.pkg), isHidden = hiding(asana)))
        // Nor ranked by the predictor at all.
        assertEquals(setOf(amazon.pkg, bank.pkg), suggestionCandidates(apps, App::pkg, personal, hiding(asana)))
        // Unhidden: suggested again.
        assertEquals(listOf(bank, asana, amazon), rankedSuggestions(ranked, apps, App::pkg, personal, blocked = emptySet()) { false })
    }

    @Test
    fun `hidden apps aren't added to home as new installs`() {
        val listed = listOf(amazon, asana, bank)
        val hidden = setOf(HiddenApp(asana.pkg, 0).key)
        val added = appsToAdd(listOf(asana.pkg, bank.pkg), listed, App::pkg, isHidden = { HiddenApp(it, 0).key in hidden }) { false }
        assertEquals(listOf(bank), added)
        // An entry of another profile doesn't count here.
        val otherProfile = appsToAdd(listOf(asana.pkg), listed, App::pkg, isHidden = { HiddenApp(it, 10).key in hidden }) { false }
        assertEquals(listOf(asana), otherProfile)
    }
}
