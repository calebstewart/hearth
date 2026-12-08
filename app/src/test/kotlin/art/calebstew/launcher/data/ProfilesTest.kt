package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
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

    @Test
    fun `work profile state`() {
        assertEquals(WorkProfileState.Absent, workProfileState(emptyList()))
        assertEquals(WorkProfileState.Active, workProfileState(listOf(false)))
        assertEquals(WorkProfileState.Paused, workProfileState(listOf(true)))
        // Any running work profile counts as active.
        assertEquals(WorkProfileState.Active, workProfileState(listOf(true, false)))
    }
}
