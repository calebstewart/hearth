package art.calebstew.launcher

import android.os.UserHandle
import android.os.UserManager
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import art.calebstew.launcher.FakeDevice.Companion.placed
import art.calebstew.launcher.data.Container.Dock
import art.calebstew.launcher.data.Container.Home
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.PlacedItem
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.notifications.NotificationDotsService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Starts [MainActivity] (the real view model, repository and home screen) on a phone with a
 * realistic layout, and goes through home's main states: several pages of apps, pinned
 * shortcuts, widgets and unavailable placeholders; the dock full or partly empty; a widget
 * selected and not; the drawer opened and closed; home stopped and started again.
 *
 * Each case runs that with a different set of grants and profiles: calendar access,
 * notification access, usage access, a work profile (running or paused) and private space
 * (locked or unlocked). It checks that nothing throws, on the main thread or elsewhere, and
 * that the basics are on screen.
 *
 * The cases cover every value of each setting, and most pairs, rather than every
 * combination: each one starts an activity, and they should stay fast.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class HomeSmokeTest(private val env: Env) {
    enum class Work { None, Running, Paused }
    enum class Private { None, Locked, Unlocked }

    data class Env(
        val calendar: Boolean,
        val notifications: Boolean,
        val usage: Boolean,
        val work: Work,
        val private: Private,
        val dockFull: Boolean,
    ) {
        override fun toString() = buildList {
            add(if (calendar) "calendar" else "no calendar")
            add(if (notifications) "notifications" else "no notifications")
            add(if (usage) "usage" else "no usage")
            add("work ${work.name.lowercase()}")
            add("private ${private.name.lowercase()}")
            add(if (dockFull) "dock full" else "dock part empty")
        }.joinToString(", ")
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun cases() = listOf(
            // A new phone: nothing granted, no profiles.
            Env(calendar = false, notifications = false, usage = false, Work.None, Private.None, dockFull = false),
            // Everything granted and running.
            Env(calendar = true, notifications = true, usage = true, Work.Running, Private.Unlocked, dockFull = true),
            Env(calendar = true, notifications = false, usage = false, Work.Paused, Private.Locked, dockFull = true),
            Env(calendar = false, notifications = true, usage = true, Work.Paused, Private.None, dockFull = false),
            Env(calendar = false, notifications = false, usage = true, Work.Running, Private.Locked, dockFull = false),
            Env(calendar = true, notifications = true, usage = false, Work.None, Private.Unlocked, dockFull = true),
        ).map { arrayOf<Any>(it) }

        const val EVENT = "Dentist appointment"
    }

    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun string(id: Int) = app.getString(id)

    /** Exceptions thrown on other threads (Dispatchers.IO, Default), which wouldn't fail the test by themselves. */
    private val background = Collections.synchronizedList(ArrayList<Throwable>())
    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    private var dots: ServiceController<NotificationDotsService>? = null

    @Before
    fun setUp() {
        // A composition that throws leaves Compose busy: fail after this long, rather than the
        // default minute per case.
        setIdleTimeout(IDLE_TIMEOUT_S)
        FakeDevice.resetSingletons()
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> background += e }
    }

    @After
    fun tearDown() {
        // The dots live in a static flow: clear them for the next test.
        dots?.get()?.onListenerDisconnected()
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        setIdleTimeout(DEFAULT_IDLE_TIMEOUT_S)
        background.firstOrNull()?.let { throw AssertionError("thrown off the main thread", it) }
    }

    @Test
    fun home() {
        val device = FakeDevice(app)
        val layout = setUpPhone(device)

        // Closed (destroyed) even if a step fails, so the next case starts clean.
        ActivityScenario.launch(MainActivity::class.java).use { walkThrough(it, layout) }
    }

    private fun walkThrough(scenario: ActivityScenario<MainActivity>, layout: Layout) {
        lateinit var vm: LauncherViewModel
        scenario.onActivity { vm = ViewModelProvider(it)[LauncherViewModel::class.java] }

        // Loaded: the apps and profiles are known, and pinned shortcuts have been looked up.
        compose.waitUntil(LOAD_TIMEOUT_MS) {
            vm.homeItems.value.size == layout.home && vm.homeItems.value.any { it.tile is Tile.Shortcut }
        }
        if (env.notifications) compose.waitUntil(LOAD_TIMEOUT_MS) { vm.notificationDots.value.isNotEmpty() }
        compose.waitForIdle()

        // Home, drawer closed.
        compose.onNodeWithContentDescription(string(R.string.search_apps)).assertExists()
        assertEquals(3, vm.homePageCount.value)
        // Every page is composed: something from each. (Under Robolectric, LauncherActivityInfo
        // labels come out as the package name.)
        listOf("com.example.camera", "com.example.messages", "com.example.notes").forEach { assertShown(it, compose.onAllNodesWithText(it)) }
        listOf("Clock widget", "Agenda").forEach { assertShown(it, compose.onAllNodesWithContentDescription(it)) }
        assertShown("News shortcut", compose.onAllNodesWithText("News"))
        // Placeholders: the app being updated, the newer Hearth's entry, a paused work app, and
        // private space's app (never shown on home).
        val placeholders = 2 + (if (env.work == Work.Paused) 1 else 0) + (if (env.private != Private.None) 1 else 0)
        assertEquals(placeholders, vm.homeItems.value.count { it.tile is Tile.Unavailable })
        assertEquals(5, vm.dock.value.size)
        // Empty slots show suggestions, which need usage history (from Usage access here).
        if (!env.dockFull && env.usage) compose.waitUntil(LOAD_TIMEOUT_MS) { vm.dock.value.count { !it.pinned && it.tile != null } == 3 }
        if (!env.dockFull && !env.usage) assertTrue(vm.dock.value.none { !it.pinned && it.tile != null })
        assertEquals(if (env.dockFull) 5 else 2, vm.dock.value.count { it.pinned })
        assertGone("Drawer tabs", compose.onAllNodesWithText(string(R.string.tab_personal)))
        if (env.calendar) {
            compose.waitUntil(LOAD_TIMEOUT_MS) { compose.onAllNodesWithText(EVENT, substring = true).fetchSemanticsNodes().isNotEmpty() }
        } else {
            assertGone("Calendar event", compose.onAllNodesWithText(EVENT, substring = true))
        }

        // A widget selected: long-pressed, then let go without moving.
        compose.onNodeWithContentDescription("Clock widget").performTouchInput { longClick() }
        compose.waitForIdle()
        assertShown("Widget settings", compose.onAllNodesWithText(string(R.string.widget_settings)))
        back(scenario)
        assertGone("Widget settings", compose.onAllNodesWithText(string(R.string.widget_settings)))

        // The drawer, opened from the pill, then closed with back.
        compose.onNodeWithContentDescription(string(R.string.search_apps)).performClick()
        compose.waitForIdle()
        val tabs = compose.onAllNodesWithText(string(R.string.tab_personal))
        if (env.work == Work.None) assertGone("Drawer tabs", tabs) else assertShown("Drawer tabs", tabs)
        val private = compose.onAllNodesWithText(string(R.string.private_space))
        if (env.private == Private.None) assertGone("Private space", private) else assertShown("Private space", private)
        val hint = compose.onAllNodesWithText(string(R.string.improve_suggestions))
        if (env.usage) assertGone("Usage access hint", hint) else assertShown("Usage access hint", hint)
        back(scenario)
        compose.waitForIdle()
        assertGone("Drawer tabs", compose.onAllNodesWithText(string(R.string.tab_personal)))

        // Home stopped (another app opened) and started again, then recreated.
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        scenario.recreate()
        compose.waitForIdle()
        compose.onNodeWithContentDescription(string(R.string.search_apps)).assertExists()
        assertShown("camera", compose.onAllNodesWithText("com.example.camera"))
    }

    private fun back(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun count(nodes: SemanticsNodeInteractionCollection) = nodes.fetchSemanticsNodes(atLeastOneRootRequired = false).size
    private fun assertShown(what: String, nodes: SemanticsNodeInteractionCollection) = assertTrue("$what isn't shown", count(nodes) > 0)
    private fun assertGone(what: String, nodes: SemanticsNodeInteractionCollection) = assertTrue("$what is shown", count(nodes) == 0)

    private class Layout(val home: Int)

    /**
     * Apps, profiles, grants and a stored layout of three pages and the dock:
     *  - page 0: a 4×2 widget with settings; apps; an enabled and a disabled pinned shortcut;
     *    placeholders for an entry from a newer Hearth and an app that isn't available.
     *  - page 1: a 2×2 widget, and one the system has no provider info for; apps; a work app
     *    and a private space app (placeholders when paused, or always for private space).
     *  - page 2: one app.
     *  - the dock: five slots pinned, or two (the rest suggestions, or empty).
     */
    private fun setUpPhone(device: FakeDevice): Layout {
        val me = device.me
        val apps = listOf("calendar", "camera", "chrome", "clock", "maps", "photos", "messages", "music", "notes", "files")
            .map { "com.example.$it" }
        apps.forEach { device.install(it) }
        device.install("com.example.updating", listed = false)
        device.pinShortcut("com.example.chrome", "news", "News")
        device.pinShortcut("com.example.maps", "home", "Directions home", enabled = false)
        val clockWidget = device.bindWidget(1, "com.example.clock", "Clock widget", reconfigurable = true)
        val agenda = device.bindWidget(2, "com.example.calendar", "Agenda", reconfigurable = false)

        val work: UserHandle? = if (env.work == Work.None) null else device.addProfile(10, UserManager.USER_TYPE_PROFILE_MANAGED, paused = env.work == Work.Paused)
        work?.let { device.install("com.example.mail", it); device.install("com.example.chrome", it) }
        val private: UserHandle? = if (env.private == Private.None) null else device.addProfile(11, UserManager.USER_TYPE_PROFILE_PRIVATE, paused = env.private == Private.Locked)
        private?.let { device.install("com.example.bank", it) }

        if (env.calendar) device.grantCalendar()
        device.addCalendarEvent(EVENT)
        device.setUsageAccess(env.usage, listOf("com.example.music", "com.example.photos", "com.example.maps"))
        if (env.notifications) dots = device.grantNotificationAccess(listOf("com.example.messages", "com.example.camera"))

        val s = device.serial(me)
        fun app(name: String, serial: Long = s) = StoredItem.App("com.example.$name/com.example.$name.Main", serial)
        val items = mutableListOf<PlacedItem<StoredItem>>(
            placed(StoredItem.Widget(1, clockWidget.flattenToString(), s), Home, 0, 0, span = Span(4, 2)),
            placed(app("camera"), Home, 0, 2),
            placed(app("chrome"), Home, 1, 2),
            placed(app("maps"), Home, 2, 2),
            placed(app("photos"), Home, 3, 2),
            placed(StoredItem.Shortcut("com.example.chrome", "news", s), Home, 0, 3),
            placed(StoredItem.Shortcut("com.example.maps", "home", s), Home, 1, 3),
            placed(app("updating"), Home, 3, 3),
            placed(StoredItem.Widget(2, agenda.flattenToString(), s), Home, 0, 0, page = 1, span = Span(2, 2)),
            placed(StoredItem.Widget(3, "com.example.photos/com.example.photos.Widget", s), Home, 2, 0, page = 1, span = Span(2, 2)),
            placed(app("messages"), Home, 0, 2, page = 1),
            placed(app("music"), Home, 1, 2, page = 1),
            placed(app("notes"), Home, 0, 0, page = 2),
            placed(app("files"), Dock, 0),
            placed(app("clock"), Dock, 3),
        )
        work?.let { items += placed(app("mail", device.serial(it)), Home, 2, 2, page = 1) }
        private?.let { items += placed(app("bank", device.serial(it)), Home, 3, 2, page = 1) }
        if (env.dockFull) {
            items += placed(app("calendar"), Dock, 1)
            items += placed(StoredItem.Shortcut("com.example.chrome", "news", s), Dock, 2)
            items += placed(work?.let { app("chrome", device.serial(it)) } ?: app("updating"), Dock, 4)
        }
        val unreadable = listOf(ItemPos(Home, 2, 3, 0) to "folder")
        device.storeLayout(items, unreadable)
        return Layout(home = items.count { it.pos.container == Home } + unreadable.size)
    }
}

private const val LOAD_TIMEOUT_MS = 5_000L
private const val IDLE_TIMEOUT_S = 10L
private const val DEFAULT_IDLE_TIMEOUT_S = 60L

/** Espresso's idling timeout, which Compose's waitForIdle uses (Espresso is only on the runtime classpath). */
private fun setIdleTimeout(seconds: Long) {
    Class.forName("androidx.test.espresso.IdlingPolicies")
        .getMethod("setMasterPolicyTimeout", Long::class.javaPrimitiveType, TimeUnit::class.java)
        .invoke(null, seconds, TimeUnit.SECONDS)
}
