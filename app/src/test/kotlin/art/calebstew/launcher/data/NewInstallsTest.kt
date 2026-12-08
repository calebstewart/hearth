package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewInstallsTest {
    /** First install times; anything missing can't be read. */
    private fun times(vararg pairs: Pair<String, Long>): (String) -> Long? = pairs.toMap()::get

    private val before = SeenApps(setOf("maps", "chrome"), listedAt = 1_000)

    @Test
    fun `a profile seen for the first time adds nothing and remembers what is there`() {
        val result = findNewInstalls(null, setOf("maps", "chrome"), now = 500, times("maps" to 400, "chrome" to 450))
        assertEquals(emptyList<String>(), result.installed)
        assertEquals(SeenApps(setOf("maps", "chrome"), 500), result.seen)
    }

    @Test
    fun `an app installed since the last listing is new`() {
        val result = findNewInstalls(before, setOf("maps", "chrome", "slack"), now = 2_000, times("slack" to 1_500))
        assertEquals(listOf("slack"), result.installed)
        assertEquals(SeenApps(setOf("maps", "chrome", "slack"), 2_000), result.seen)
    }

    @Test
    fun `an install made while Hearth wasn't running is found at the next listing`() {
        // Last listed long ago; installed in between; first listed again much later.
        val result = findNewInstalls(before, setOf("maps", "chrome", "slack"), now = 90_000, times("slack" to 5_000))
        assertEquals(listOf("slack"), result.installed)
    }

    @Test
    fun `updates and apps already listed are not new`() {
        // An update keeps the package listed (and its first install time).
        val result = findNewInstalls(before, setOf("maps", "chrome"), now = 2_000, times("maps" to 1_500, "chrome" to 1_600))
        assertEquals(emptyList<String>(), result.installed)
    }

    @Test
    fun `an app listed again after being disabled, mid-update or unavailable is not new`() {
        // It dropped out of one listing...
        val gone = findNewInstalls(before, setOf("chrome"), now = 2_000, times()).seen
        assertEquals(setOf("chrome"), gone.packages)
        // ...and is back, installed long before.
        val back = findNewInstalls(gone, setOf("maps", "chrome"), now = 3_000, times("maps" to 100))
        assertEquals(emptyList<String>(), back.installed)
    }

    @Test
    fun `apps of a listing that came out empty are not new once listed again`() {
        val failed = findNewInstalls(before, emptySet(), now = 2_000, times()).seen
        val result = findNewInstalls(failed, setOf("maps", "chrome"), now = 3_000, times("maps" to 100, "chrome" to 200))
        assertEquals(emptyList<String>(), result.installed)
    }

    @Test
    fun `an app that gains a launcher icon in an update is not new`() {
        val result = findNewInstalls(before, setOf("maps", "chrome", "tool"), now = 2_000, times("tool" to 10))
        assertEquals(emptyList<String>(), result.installed)
    }

    @Test
    fun `a reinstall after uninstalling is new`() {
        val uninstalled = findNewInstalls(before, setOf("chrome"), now = 2_000, times()).seen
        val result = findNewInstalls(uninstalled, setOf("maps", "chrome"), now = 3_000, times("maps" to 2_500))
        assertEquals(listOf("maps"), result.installed)
    }

    @Test
    fun `an app installed just before a listing that missed it is still new`() {
        // Listed at 2_000 without it, though it was installed at exactly that time.
        val seen = findNewInstalls(before, setOf("maps", "chrome"), now = 2_000, times()).seen
        val result = findNewInstalls(seen, setOf("maps", "chrome", "slack"), now = 3_000, times("slack" to 2_000))
        assertEquals(listOf("slack"), result.installed)
    }

    @Test
    fun `an app whose install time can't be read is not added, and not offered again`() {
        val result = findNewInstalls(before, setOf("maps", "chrome", "slack"), now = 2_000, times())
        assertEquals(emptyList<String>(), result.installed)
        assertTrue("slack" in result.seen.packages)
        val again = findNewInstalls(result.seen, setOf("maps", "chrome", "slack"), now = 3_000, times("slack" to 1_500))
        assertEquals(emptyList<String>(), again.installed)
    }

    @Test
    fun `several new apps come oldest install first, then by name`() {
        val result = findNewInstalls(
            before,
            setOf("maps", "chrome", "zoom", "slack", "docs"),
            now = 5_000,
            times("zoom" to 1_200, "slack" to 3_000, "docs" to 1_200),
        )
        assertEquals(listOf("docs", "zoom", "slack"), result.installed)
    }

    @Test
    fun `install time is only read for packages not listed before`() {
        val asked = mutableListOf<String>()
        findNewInstalls(before, setOf("maps", "chrome", "slack"), now = 2_000) { asked += it; 1_500 }
        assertEquals(listOf("slack"), asked)
    }

    @Test
    fun `only personal and work profiles that are running are tracked`() {
        assertTrue(tracksNewInstalls(ProfileKind.Personal, paused = false))
        assertTrue(tracksNewInstalls(ProfileKind.Work, paused = false))
        assertFalse(tracksNewInstalls(ProfileKind.Work, paused = true))
        assertFalse(tracksNewInstalls(ProfileKind.Private, paused = false))
        assertFalse(tracksNewInstalls(ProfileKind.Private, paused = true))
    }

    private data class Activity(val pkg: String, val name: String)

    @Test
    fun `each new package adds its first activity, in install order`() {
        val apps = listOf(Activity("maps", "Maps"), Activity("slack", "Slack"), Activity("docs", "Docs"), Activity("docs", "Sheets"))
        val added = appsToAdd(listOf("slack", "docs"), apps, Activity::pkg) { false }
        assertEquals(listOf(Activity("slack", "Slack"), Activity("docs", "Docs")), added)
    }

    @Test
    fun `a package with any activity already placed adds nothing`() {
        val apps = listOf(Activity("docs", "Docs"), Activity("docs", "Sheets"), Activity("slack", "Slack"))
        val added = appsToAdd(listOf("docs", "slack"), apps, Activity::pkg) { it.name == "Sheets" }
        assertEquals(listOf(Activity("slack", "Slack")), added)
    }

    @Test
    fun `a package with nothing listed adds nothing`() {
        assertEquals(emptyList<Activity>(), appsToAdd(listOf("gone"), listOf(Activity("maps", "Maps")), Activity::pkg) { false })
    }
}
