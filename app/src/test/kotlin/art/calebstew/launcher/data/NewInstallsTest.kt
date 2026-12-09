package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewInstallsTest {
    /** First install times; anything missing can't be read. */
    private fun times(vararg pairs: Pair<String, Long>): (String) -> Long? = pairs.toMap()::get

    private val before = SeenApps(setOf("maps", "chrome"), listedAt = 1_000)

    private companion object {
        /** Long after every install in these tests: no app waits for its install reason. */
        const val NOW = 10_000_000L

        /** Every install reported as the user's own. */
        val USER: (String) -> Boolean? = { true }
    }

    @Test
    fun `a profile seen for the first time adds nothing and remembers what is there`() {
        val result = findNewInstalls(null, setOf("maps", "chrome"), 500, NOW, times("maps" to 400, "chrome" to 450), USER)
        assertEquals(emptyList<String>(), result.installed)
        assertEquals(SeenApps(setOf("maps", "chrome"), 500), result.seen)
    }

    @Test
    fun `an app installed since the last listing is new`() {
        val result = findNewInstalls(before, setOf("maps", "chrome", "slack"), 2_000, NOW, times("slack" to 1_500), USER)
        assertEquals(listOf("slack"), result.installed)
        assertEquals(SeenApps(setOf("maps", "chrome", "slack"), 2_000), result.seen)
    }

    @Test
    fun `an install made while Hearth wasn't running is found at the next listing`() {
        // Last listed long ago; installed in between; first listed again much later.
        val result = findNewInstalls(before, setOf("maps", "chrome", "slack"), 90_000, NOW, times("slack" to 5_000), USER)
        assertEquals(listOf("slack"), result.installed)
    }

    @Test
    fun `updates and apps already listed are not new`() {
        // An update keeps the package listed (and its first install time).
        val result = findNewInstalls(before, setOf("maps", "chrome"), 2_000, NOW, times("maps" to 1_500, "chrome" to 1_600), USER)
        assertEquals(emptyList<String>(), result.installed)
    }

    @Test
    fun `an app listed again after being disabled, mid-update or unavailable is not new`() {
        // It dropped out of one listing...
        val gone = findNewInstalls(before, setOf("chrome"), 2_000, NOW, times(), USER).seen
        assertEquals(setOf("chrome"), gone.packages)
        // ...and is back, installed long before.
        val back = findNewInstalls(gone, setOf("maps", "chrome"), 3_000, NOW, times("maps" to 100), USER)
        assertEquals(emptyList<String>(), back.installed)
    }

    @Test
    fun `apps of a listing that came out empty are not new once listed again`() {
        val failed = findNewInstalls(before, emptySet(), 2_000, NOW, times(), USER).seen
        val result = findNewInstalls(failed, setOf("maps", "chrome"), 3_000, NOW, times("maps" to 100, "chrome" to 200), USER)
        assertEquals(emptyList<String>(), result.installed)
    }

    @Test
    fun `an app that gains a launcher icon in an update is not new`() {
        val result = findNewInstalls(before, setOf("maps", "chrome", "tool"), 2_000, NOW, times("tool" to 10), USER)
        assertEquals(emptyList<String>(), result.installed)
    }

    @Test
    fun `a reinstall after uninstalling is new`() {
        val uninstalled = findNewInstalls(before, setOf("chrome"), 2_000, NOW, times(), USER).seen
        val result = findNewInstalls(uninstalled, setOf("maps", "chrome"), 3_000, NOW, times("maps" to 2_500), USER)
        assertEquals(listOf("maps"), result.installed)
    }

    @Test
    fun `an app installed just before a listing that missed it is still new`() {
        // Listed at 2_000 without it, though it was installed at exactly that time.
        val seen = findNewInstalls(before, setOf("maps", "chrome"), 2_000, NOW, times(), USER).seen
        val result = findNewInstalls(seen, setOf("maps", "chrome", "slack"), 3_000, NOW, times("slack" to 2_000), USER)
        assertEquals(listOf("slack"), result.installed)
    }

    @Test
    fun `an app whose install time can't be read is not added, and not offered again`() {
        val result = findNewInstalls(before, setOf("maps", "chrome", "slack"), 2_000, NOW, times(), USER)
        assertEquals(emptyList<String>(), result.installed)
        assertTrue("slack" in result.seen.packages)
        val again = findNewInstalls(result.seen, setOf("maps", "chrome", "slack"), 3_000, NOW, times("slack" to 1_500), USER)
        assertEquals(emptyList<String>(), again.installed)
    }

    @Test
    fun `several new apps come oldest install first, then by name`() {
        val result = findNewInstalls(
            before,
            setOf("maps", "chrome", "zoom", "slack", "docs"),
            5_000,
            NOW,
            times("zoom" to 1_200, "slack" to 3_000, "docs" to 1_200),
            USER,
        )
        assertEquals(listOf("docs", "zoom", "slack"), result.installed)
    }

    @Test
    fun `install time is only read for packages not listed before`() {
        val asked = mutableListOf<String>()
        findNewInstalls(before, setOf("maps", "chrome", "slack"), 2_000, NOW, { asked += it; 1_500 }, USER)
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

    @Test
    fun `a profile whose kind couldn't be read is never tracked`() {
        // Listed as work, but it might be private space.
        assertFalse(tracksNewInstalls(ProfileKind.Work, paused = false, kindKnown = false))
        assertFalse(tracksNewInstalls(ProfileKind.Personal, paused = false, kindKnown = false))
    }

    // Install reasons

    private fun reasons(vararg pairs: Pair<String, Boolean>): (String) -> Boolean? = pairs.toMap()::get

    private val listed = setOf("maps", "chrome", "slack", "docs", "carrier", "mdm")

    @Test
    fun `restored, set-up, admin and adb installs are not added, the user's own are`() {
        // Setting up a new phone (restore, device setup), a work profile's admin (policy),
        // adb (unknown): all reported as not the user's.
        val result = findNewInstalls(
            before, listed, 2_000, NOW,
            times("slack" to 1_100, "docs" to 1_200, "carrier" to 1_300, "mdm" to 1_400),
            reasons("slack" to true, "docs" to false, "carrier" to false, "mdm" to false),
        )
        assertEquals(listOf("slack"), result.installed)
        assertEquals(emptySet<String>(), result.seen.pending)
    }

    @Test
    fun `a flood of restored apps after the first listing adds nothing`() {
        val first = findNewInstalls(null, setOf("maps"), 1_000, 1_000, times(), reasons()).seen
        val restored = (1..50).associate { "app$it" to (1_000L + it) }
        val result = findNewInstalls(
            first, setOf("maps") + restored.keys, 5_000, NOW, restored::get, { false },
        )
        assertEquals(emptyList<String>(), result.installed)
    }

    @Test
    fun `a new app without an install reason waits for one`() {
        val now = 1_500L + SESSION_WAIT_MS - 1
        val result = findNewInstalls(before, setOf("maps", "chrome", "slack"), 1_400, now, times("slack" to 1_500), reasons())
        assertEquals(emptyList<String>(), result.installed)
        assertEquals(setOf("slack"), result.seen.pending)
        assertTrue("slack" in result.seen.packages)
    }

    @Test
    fun `a waiting app is added once its reason says the user installed it`() {
        val waiting = SeenApps(setOf("maps", "chrome", "slack"), 1_400, pending = setOf("slack"))
        // Same listing, looked at again when the reason comes in.
        val result = findNewInstalls(waiting, waiting.packages, 1_400, 1_600, times("slack" to 1_500), reasons("slack" to true))
        assertEquals(listOf("slack"), result.installed)
        assertEquals(emptySet<String>(), result.seen.pending)
    }

    @Test
    fun `a waiting app is dropped if its reason says someone else installed it`() {
        val waiting = SeenApps(setOf("maps", "chrome", "slack"), 1_400, pending = setOf("slack"))
        val result = findNewInstalls(waiting, waiting.packages, 1_400, 1_600, times("slack" to 1_500), reasons("slack" to false))
        assertEquals(emptyList<String>(), result.installed)
        assertEquals(emptySet<String>(), result.seen.pending)
    }

    @Test
    fun `a waiting app without a reason after the wait is taken as Hearth not being home then`() {
        val waiting = SeenApps(setOf("maps", "chrome", "slack"), 1_400, pending = setOf("slack"))
        val result = findNewInstalls(waiting, waiting.packages, 1_400, 1_500 + SESSION_WAIT_MS, times("slack" to 1_500), reasons())
        assertEquals(listOf("slack"), result.installed)
        assertEquals(emptySet<String>(), result.seen.pending)
    }

    @Test
    fun `a waiting app that is uninstalled stops waiting`() {
        val waiting = SeenApps(setOf("maps", "chrome", "slack"), 1_400, pending = setOf("slack"))
        val result = findNewInstalls(waiting, setOf("maps", "chrome"), 2_000, 2_000, times("slack" to 1_500), reasons("slack" to true))
        assertEquals(emptyList<String>(), result.installed)
        assertEquals(emptySet<String>(), result.seen.pending)
    }

    @Test
    fun `an install found long after it happened, with no reason, is added`() {
        // Installed while Hearth wasn't the default home app (no broadcast).
        val result = findNewInstalls(before, setOf("maps", "chrome", "slack"), 90_000, NOW, times("slack" to 5_000), reasons())
        assertEquals(listOf("slack"), result.installed)
    }

    /** [count] apps `app0`, `app1`, ... first installed at 5_000, 5_001, ... */
    private fun batch(count: Int): Map<String, Long> = (0 until count).associate { "app$it" to 5_000L + it }

    @Test
    fun `up to the batch limit, apps without a reason are all added`() {
        val apps = batch(MAX_FALLBACK_BATCH)
        val result = findNewInstalls(before, before.packages + apps.keys, 90_000, NOW, apps::get, reasons())
        assertEquals(apps.keys.toList(), result.installed)
        assertEquals(emptyList<String>(), result.skippedBatch)
    }

    @Test
    fun `more apps without a reason than the batch limit at once adds none of them, and they aren't retried`() {
        val apps = batch(MAX_FALLBACK_BATCH + 1)
        val result = findNewInstalls(before, before.packages + apps.keys, 90_000, NOW, apps::get, reasons())
        assertEquals(emptyList<String>(), result.installed)
        assertEquals(apps.keys.sorted(), result.skippedBatch)
        // Remembered as seen, not waiting: the next check doesn't add them either.
        assertTrue(result.seen.packages.containsAll(apps.keys))
        assertEquals(emptySet<String>(), result.seen.pending)
        val again = findNewInstalls(result.seen, result.seen.packages, 91_000, NOW + 1_000, apps::get, reasons())
        assertEquals(emptyList<String>(), again.installed)
        assertEquals(emptyList<String>(), again.skippedBatch)
    }

    @Test
    fun `a batch of apps without a reason doesn't stop the user's own installs`() {
        val apps = batch(20) + ("slack" to 6_000L)
        val result = findNewInstalls(before, before.packages + apps.keys, 90_000, NOW, apps::get, reasons("slack" to true))
        assertEquals(listOf("slack"), result.installed)
        assertEquals(20, result.skippedBatch.size)
    }

    @Test
    fun `waiting apps decided together count towards the batch limit`() {
        val apps = batch(MAX_FALLBACK_BATCH + 2)
        val waiting = SeenApps(before.packages + apps.keys, 4_900, pending = apps.keys)
        val result = findNewInstalls(waiting, waiting.packages, 4_900, 5_010 + SESSION_WAIT_MS, apps::get, reasons())
        assertEquals(emptyList<String>(), result.installed)
        assertEquals(apps.keys.sorted(), result.skippedBatch)
        assertEquals(emptySet<String>(), result.seen.pending)
    }

    @Test
    fun `apps still waiting for a reason don't count towards the batch limit`() {
        // Two have waited long enough; the rest were installed just now and keep waiting.
        val old = mapOf("a" to 5_000L, "b" to 5_001L)
        val recent = (0 until 10).associate { "new$it" to 100_000L }
        val all = old + recent
        val result = findNewInstalls(before, before.packages + all.keys, 90_000, 100_010, all::get, reasons())
        assertEquals(listOf("a", "b"), result.installed)
        assertEquals(recent.keys, result.seen.pending)
        assertEquals(emptyList<String>(), result.skippedBatch)
    }

    @Test
    fun `while settling, a batch is neither added nor reported as skipped`() {
        val apps = batch(10)
        val result = findNewInstalls(before, before.packages + apps.keys, 90_000, NOW, apps::get, reasons(), addWithoutReason = false)
        assertEquals(emptyList<String>(), result.installed)
        assertEquals(emptyList<String>(), result.skippedBatch)
    }

    @Test
    fun `only profiles known to be removed are forgotten`() {
        val gone = mapOf(10L to false, 11L to true, 12L to null)
        // 0 is live; 10 has no user any more; 11 still exists (e.g. hidden from the lists); 12 can't be told.
        assertEquals(setOf(10L), removedProfileSerials(setOf(0L, 10L, 11L, 12L), setOf(0L), gone::get))
        // A live serial is kept even if the user lookup says otherwise.
        assertEquals(emptySet<Long>(), removedProfileSerials(setOf(0L), setOf(0L)) { false })
        // The profile list couldn't be read: nothing is forgotten.
        assertEquals(emptySet<Long>(), removedProfileSerials(setOf(0L, 10L), null) { false })
    }

    @Test
    fun `while a restored layout settles, only the user's own installs are added`() {
        val result = findNewInstalls(
            before, setOf("maps", "chrome", "slack", "docs", "restored"), 90_000, NOW,
            times("slack" to 5_000, "docs" to 6_000, "restored" to 7_000),
            reasons("slack" to true, "docs" to false),
            addWithoutReason = false,
        )
        assertEquals(listOf("slack"), result.installed)
        assertEquals(emptySet<String>(), result.seen.pending)
    }

    @Test
    fun `while settling, a recent app without a reason still waits for one`() {
        val now = 1_500L + 10
        val result = findNewInstalls(
            before, setOf("maps", "chrome", "slack"), 1_400, now, times("slack" to 1_500), reasons(),
            addWithoutReason = false,
        )
        assertEquals(setOf("slack"), result.seen.pending)
        val later = findNewInstalls(
            result.seen, result.seen.packages, 1_400, now + 1_000, times("slack" to 1_500), reasons("slack" to true),
            addWithoutReason = false,
        )
        assertEquals(listOf("slack"), later.installed)
    }

    @Test
    fun `a reason doesn't make an old app new`() {
        val result = findNewInstalls(before, setOf("maps", "chrome", "tool"), 2_000, NOW, times("tool" to 10), reasons("tool" to true))
        assertEquals(emptyList<String>(), result.installed)
    }

    @Test
    fun `install reasons survive encoding, bad ones are dropped`() {
        val session = InstallSession("com.example.app", byUser = true, at = 1234)
        assertEquals(session, InstallSession.decode(session.encode()))
        assertEquals(InstallSession("a", false, 5), InstallSession.decode(InstallSession("a", false, 5).encode()))
        listOf("", "1|1", "x|1|a", "1|2|a", "1|1|").forEach { assertEquals(null, InstallSession.decode(it)) }
    }

    @Test
    fun `the latest reason per package is kept, old ones are forgotten`() {
        val old = InstallSession("old", true, 0)
        val first = InstallSession("app", false, InstallSession.KEEP_MS)
        val now = InstallSession.KEEP_MS + 10
        val kept = keepSessions(listOf(old, first), InstallSession("app", true, now), now)
        assertEquals(listOf(InstallSession("app", true, now)), kept)
    }

    @Test
    fun `a record restored from another install is not trusted`() {
        assertTrue(isOwnRecord("1700000000000", "1700000000000"))
        assertFalse(isOwnRecord("1600000000000", "1700000000000"))
        assertFalse(isOwnRecord(null, "1700000000000"))
        // Can't tell: trust nothing.
        assertFalse(isOwnRecord(null, null))
    }

    @Test
    fun `only the user's own install reason counts`() {
        assertTrue(NewInstallStore.isUserReason(android.content.pm.PackageManager.INSTALL_REASON_USER))
        listOf(
            android.content.pm.PackageManager.INSTALL_REASON_UNKNOWN,
            android.content.pm.PackageManager.INSTALL_REASON_POLICY,
            android.content.pm.PackageManager.INSTALL_REASON_DEVICE_RESTORE,
            android.content.pm.PackageManager.INSTALL_REASON_DEVICE_SETUP,
        ).forEach { assertFalse(NewInstallStore.isUserReason(it)) }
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
