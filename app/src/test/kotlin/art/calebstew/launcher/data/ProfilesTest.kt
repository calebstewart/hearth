package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesTest {
    private data class App(val name: String, val kind: ProfileKind)

    private val apps = listOf(
        App("Calendar", ProfileKind.Personal),
        App("Chrome", ProfileKind.Work),
        App("Maps", ProfileKind.Personal),
        App("Slack", ProfileKind.Work),
    )

    private fun pages(work: WorkProfileState) = drawerPages(apps, App::kind, work)

    @Test
    fun `unavailable items say why only when it gives nothing private away`() {
        assertEquals(UnavailableReason.WorkPaused, unavailableReason(ProfileKind.Work, paused = true))
        assertEquals(UnavailableReason.Missing, unavailableReason(ProfileKind.Work, paused = false))
        assertEquals(UnavailableReason.Missing, unavailableReason(ProfileKind.Personal, paused = false))
        // Private space, locked or not, looks the same as an unknown profile.
        assertEquals(UnavailableReason.Hidden, unavailableReason(ProfileKind.Private, paused = true))
        assertEquals(UnavailableReason.Hidden, unavailableReason(ProfileKind.Private, paused = false))
        assertEquals(UnavailableReason.Hidden, unavailableReason(null, paused = false))
    }

    @Test
    fun `last known icons and labels are only shown for personal and work items`() {
        assertTrue(mayShowLastKnown(UnavailableReason.WorkPaused))
        assertTrue(mayShowLastKnown(UnavailableReason.Missing))
        assertFalse(mayShowLastKnown(UnavailableReason.Hidden))
        assertFalse(mayShowLastKnown(UnavailableReason.Unreadable))
    }

    @Test
    fun `no work profile means a single personal page with every app`() {
        assertEquals(
            listOf(DrawerPage(DrawerTab.Personal, listOf(DrawerSection.Apps(apps)))),
            pages(WorkProfileState.Absent),
        )
    }

    @Test
    fun `an active work profile splits apps into personal and work tabs, keeping order`() {
        val (personal, work) = pages(WorkProfileState.Active)
        assertEquals(DrawerTab.Personal, personal.tab)
        assertEquals(listOf(DrawerSection.Apps(listOf(apps[0], apps[2]))), personal.sections)
        assertEquals(DrawerTab.Work, work.tab)
        assertEquals(listOf(DrawerSection.Apps(listOf(apps[1], apps[3]))), work.sections)
    }

    @Test
    fun `a paused work profile keeps the work tab, showing the paused state`() {
        val personalOnly = apps.filter { it.kind == ProfileKind.Personal }
        val (personal, work) = drawerPages(personalOnly, App::kind, WorkProfileState.Paused)
        assertEquals(listOf(DrawerSection.Apps(personalOnly)), personal.sections)
        assertEquals(DrawerPage<App>(DrawerTab.Work, listOf(DrawerSection.WorkPaused)), work)
    }

    @Test
    fun `an active work profile with no apps still gets its tab`() {
        val personalOnly = apps.filter { it.kind == ProfileKind.Personal }
        val pages = drawerPages(personalOnly, App::kind, WorkProfileState.Active)
        assertEquals(listOf(DrawerTab.Personal, DrawerTab.Work), pages.map { it.tab })
        assertEquals(listOf(DrawerSection.Apps(emptyList<App>())), pages[1].sections)
    }

    private val secret = App("Signal", ProfileKind.Private)
    private val withPrivate = listOf(apps[0], apps[1], secret, apps[2], apps[3])

    @Test
    fun `locked private space is a single tile at the bottom of the personal page`() {
        val pages = drawerPages(withPrivate, App::kind, WorkProfileState.Absent, PrivateSpaceState.Locked)
        val personal = pages.single()
        assertEquals(DrawerTab.Personal, personal.tab)
        assertEquals(
            listOf(DrawerSection.Apps(listOf(apps[0], apps[1], apps[2], apps[3])), DrawerSection.PrivateLocked),
            personal.sections,
        )
    }

    @Test
    fun `unlocked private space lists its apps in their own section, not with personal or work`() {
        val (personal, work) = drawerPages(withPrivate, App::kind, WorkProfileState.Active, PrivateSpaceState.Unlocked)
        assertEquals(
            listOf(DrawerSection.Apps(listOf(apps[0], apps[2])), DrawerSection.PrivateApps(listOf(secret))),
            personal.sections,
        )
        assertEquals(listOf(DrawerSection.Apps(listOf(apps[1], apps[3]))), work.sections)
    }

    @Test
    fun `private apps never leak into the drawer unless unlocked`() {
        for (state in listOf(PrivateSpaceState.Absent, PrivateSpaceState.Hidden, PrivateSpaceState.Locked)) {
            for (work in WorkProfileState.entries) {
                val listed = drawerPages(withPrivate, App::kind, work, state)
                    .flatMap { it.sections }
                    .flatMap { (it as? DrawerSection.Apps)?.apps ?: (it as? DrawerSection.PrivateApps)?.apps.orEmpty() }
                assertFalse("$state / $work", secret in listed)
            }
        }
    }

    @Test
    fun `hidden or absent private space adds nothing to the drawer`() {
        for (state in listOf(PrivateSpaceState.Absent, PrivateSpaceState.Hidden)) {
            assertEquals(pages(WorkProfileState.Active), drawerPages(apps, App::kind, WorkProfileState.Active, state))
        }
    }

    @Test
    fun `unlocked private space with no apps still shows its section`() {
        val personal = drawerPages(apps, App::kind, WorkProfileState.Active, PrivateSpaceState.Unlocked).first()
        assertEquals(DrawerSection.PrivateApps(emptyList<App>()), personal.sections.last())
    }

    @Test
    fun `search only covers private apps while unlocked`() {
        assertEquals(withPrivate, searchable(withPrivate, App::kind, PrivateSpaceState.Unlocked))
        for (state in listOf(PrivateSpaceState.Absent, PrivateSpaceState.Hidden, PrivateSpaceState.Locked)) {
            assertEquals(apps, searchable(withPrivate, App::kind, state))
        }
    }

    @Test
    fun `searching for private space finds the locked tile`() {
        val name = "private space"
        assertTrue(searchFindsPrivateSpace("Pri", PrivateSpaceState.Hidden, name))
        assertTrue(searchFindsPrivateSpace(" private sp", PrivateSpaceState.Locked, name))
        assertFalse(searchFindsPrivateSpace("pr", PrivateSpaceState.Hidden, name))
        assertFalse(searchFindsPrivateSpace("privacy", PrivateSpaceState.Hidden, name))
        assertFalse(searchFindsPrivateSpace("private", PrivateSpaceState.Unlocked, name))
        assertFalse(searchFindsPrivateSpace("private", PrivateSpaceState.Absent, name))
    }

    @Test
    fun `private space search uses the localised name, whatever its case`() {
        assertTrue(searchFindsPrivateSpace("priv", PrivateSpaceState.Locked, "Privater Bereich"))
        assertFalse(searchFindsPrivateSpace("private sp", PrivateSpaceState.Locked, "Privater Bereich"))
    }

    @Test
    fun `private apps are never suggested, logged or placed on home`() {
        assertTrue(maySuggest(ProfileKind.Personal, isMainProfile = true))
        assertFalse(maySuggest(ProfileKind.Private, isMainProfile = true))
        assertFalse(maySuggest(ProfileKind.Private, isMainProfile = false))
        assertFalse(maySuggest(ProfileKind.Work, isMainProfile = false))
        assertFalse(maySuggest(ProfileKind.Personal, isMainProfile = false)) // e.g. a clone profile
        assertTrue(mayRecordLaunch(ProfileKind.Personal))
        assertTrue(mayRecordLaunch(ProfileKind.Work))
        assertFalse(mayRecordLaunch(ProfileKind.Private))
        assertTrue(mayPlaceOnHome(ProfileKind.Work))
        assertFalse(mayPlaceOnHome(ProfileKind.Private))
    }

    @Test
    fun `private space state`() {
        assertEquals(PrivateSpaceState.Absent, privateSpaceState(null))
        assertEquals(PrivateSpaceState.Absent, privateSpaceState(null, hiddenWhenLocked = true))
        assertEquals(PrivateSpaceState.Unlocked, privateSpaceState(false))
        assertEquals(PrivateSpaceState.Unlocked, privateSpaceState(false, hiddenWhenLocked = true))
        assertEquals(PrivateSpaceState.Locked, privateSpaceState(true))
        assertEquals(PrivateSpaceState.Hidden, privateSpaceState(true, hiddenWhenLocked = true))
    }

    @Test
    fun `work profile state`() {
        assertEquals(WorkProfileState.Absent, workProfileState(emptyList()))
        assertEquals(WorkProfileState.Active, workProfileState(listOf(false)))
        assertEquals(WorkProfileState.Paused, workProfileState(listOf(true)))
        // Any running work profile counts as active.
        assertEquals(WorkProfileState.Active, workProfileState(listOf(true, false)))
    }
}
