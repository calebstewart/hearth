package art.calebstew.launcher

import android.content.Intent
import android.os.UserHandle
import android.provider.CalendarContract
import android.os.UserManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import art.calebstew.launcher.FakeDevice.Companion.placed
import art.calebstew.launcher.data.Container.Dock
import art.calebstew.launcher.data.Container.Home
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.PlacedItem
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.data.glance.GlanceSettings
import art.calebstew.launcher.notifications.MAX_SHOWN
import art.calebstew.launcher.notifications.NotificationDotsService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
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
 * (locked or unlocked); and At a Glance's extras (a running timer, the next alarm, Do Not
 * Disturb) on or off. A folder sits on the first page and another in the dock, and drawer
 * search finds an app's shortcut. It checks that nothing throws, on the main thread or elsewhere, and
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
        /** A running timer (seen only with notification access), an alarm soon, and Do Not Disturb on. */
        val extras: Boolean,
    ) {
        override fun toString() = buildList {
            add(if (calendar) "calendar" else "no calendar")
            add(if (notifications) "notifications" else "no notifications")
            add(if (usage) "usage" else "no usage")
            add("work ${work.name.lowercase()}")
            add("private ${private.name.lowercase()}")
            add(if (dockFull) "dock full" else "dock part empty")
            add(if (extras) "glance extras" else "no glance extras")
        }.joinToString(", ")
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun cases() = listOf(
            // A new phone: nothing granted, no profiles.
            Env(calendar = false, notifications = false, usage = false, Work.None, Private.None, dockFull = false, extras = false),
            // Everything granted and running.
            Env(calendar = true, notifications = true, usage = true, Work.Running, Private.Unlocked, dockFull = true, extras = true),
            Env(calendar = true, notifications = false, usage = false, Work.Paused, Private.Locked, dockFull = true, extras = true),
            // Now playing as the headline.
            Env(calendar = false, notifications = true, usage = true, Work.Paused, Private.None, dockFull = false, extras = false),
            Env(calendar = false, notifications = false, usage = true, Work.Running, Private.Locked, dockFull = false, extras = true),
            Env(calendar = true, notifications = true, usage = false, Work.None, Private.Unlocked, dockFull = true, extras = false),
            // A timer as the headline.
            Env(calendar = false, notifications = true, usage = false, Work.None, Private.Locked, dockFull = true, extras = true),
        ).map { arrayOf<Any>(it) }

        const val EVENT = "Dentist appointment"
        const val TRACK = "Harvest Moon"
        const val HOME_FOLDER = "Office"
        const val APP_SHORTCUT = "Compose message"
        const val CAMERA_NOTIFICATIONS = 7
    }

    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun string(id: Int) = app.getString(id)

    /** Exceptions thrown on other threads (Dispatchers.IO, Default), which wouldn't fail the test by themselves. */
    private val background = Collections.synchronizedList(ArrayList<Throwable>())
    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    private var dots: ServiceController<NotificationDotsService>? = null
    private var previousIdleTimeout: Pair<Long, TimeUnit>? = null

    @Before
    fun setUp() {
        // A composition that throws leaves Compose busy: fail after this long, rather than the
        // default minute per case.
        previousIdleTimeout = idleTimeout()
        setIdleTimeout(IDLE_TIMEOUT_S, TimeUnit.SECONDS)
        // Replaces HearthApplication's CrashGuard handler for the test (restored after), so
        // a crash here is reported rather than counted towards safe mode.
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> background += e }
        // Background work that home logs rather than crashing on fails the test too.
        BackgroundFailures.listener = { e -> background += e }
        FakeDevice.resetSingletons()
    }

    @After
    fun tearDown() {
        try {
            // The dots and timers live in static flows: clear them for the next test.
            dots?.get()?.onListenerDisconnected()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            BackgroundFailures.listener = null
            previousIdleTimeout?.let { (time, unit) -> setIdleTimeout(time, unit) }
        }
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
        compose.onNodeWithContentDescription(string(R.string.search_hint)).assertExists()
        assertEquals(3, vm.homePageCount.value)
        // Every page is composed: something from each. (Under Robolectric, LauncherActivityInfo
        // labels come out as the package name.)
        listOf("com.example.camera", "com.example.messages", "com.example.notes").forEach { assertShown(it, compose.onAllNodesWithText(it)) }
        listOf("Clock widget", "Agenda").forEach { assertShown(it, compose.onAllNodesWithContentDescription(it)) }
        assertShown("News shortcut", compose.onAllNodesWithText("News"))
        assertShown("Home folder", compose.onAllNodesWithContentDescription(folderDescription(HOME_FOLDER, 3)))
        assertShown("Dock folder", compose.onAllNodesWithContentDescription(folderDescription(string(R.string.folder_default_name), 2)))
        assertEquals(1, vm.dock.value.count { it.tile is Tile.Folder })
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
        checkGlance()
        checkGlanceOff()
        if (env.notifications) checkNotificationMenu(scenario)

        // A folder opened, then closed with back.
        compose.onNodeWithContentDescription(folderDescription(HOME_FOLDER, 3)).performClick()
        compose.waitForIdle()
        assertShown("Folder contents", compose.onAllNodesWithText("com.example.docs"))
        back(scenario)
        assertGone("Folder contents", compose.onAllNodesWithText("com.example.docs"))
        checkHomeIconActions()

        // A widget selected: long-pressed, then let go without moving.
        compose.onNodeWithContentDescription("Clock widget").performTouchInput { longClick() }
        compose.waitForIdle()
        assertShown("Widget settings", compose.onAllNodesWithText(string(R.string.widget_settings)))
        back(scenario)
        assertGone("Widget settings", compose.onAllNodesWithText(string(R.string.widget_settings)))

        // The drawer, opened from the pill, then closed with back.
        compose.onNodeWithContentDescription(string(R.string.search_hint)).performClick()
        compose.waitForIdle()
        val tabs = compose.onAllNodesWithText(string(R.string.tab_personal))
        if (env.work == Work.None) assertGone("Drawer tabs", tabs) else assertShown("Drawer tabs", tabs)
        val private = compose.onAllNodesWithText(string(R.string.private_space))
        if (env.private == Private.None) assertGone("Private space", private) else assertShown("Private space", private)
        val hint = compose.onAllNodesWithText(string(R.string.improve_suggestions))
        if (env.usage) assertGone("Usage access hint", hint) else assertShown("Usage access hint", hint)
        checkDrawerIcon()
        // Search finds an app's own shortcut (the shortcut index).
        compose.onNode(hasSetTextAction()).performTextInput("compose")
        compose.waitUntil(LOAD_TIMEOUT_MS) { count(compose.onAllNodesWithText(APP_SHORTCUT)) > 0 }
        back(scenario)
        compose.waitForIdle()
        assertGone("Drawer tabs", compose.onAllNodesWithText(string(R.string.tab_personal)))
        checkHomeClosesMenus(scenario)

        // Home stopped (another app opened) and started again, then recreated.
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        scenario.recreate()
        compose.waitForIdle()
        compose.onNodeWithContentDescription(string(R.string.search_hint)).assertExists()
        assertShown("camera", compose.onAllNodesWithText("com.example.camera"))
    }

    /**
     * At a Glance: one headline (event, else timer, else now playing; the last two need
     * notification access), and the alarm and Do Not Disturb chips with [Env.extras].
     */
    private fun checkGlance() {
        val event = { compose.onAllNodesWithText(EVENT, substring = true) }
        val timer = { compose.onAllNodesWithContentDescription(string(R.string.glance_timer_description).substringBefore("%"), substring = true) }
        val playing = { compose.onAllNodesWithContentDescription(app.getString(R.string.glance_now_playing_description, ""), substring = true) }
        val expected = when {
            env.calendar -> event
            env.notifications && env.extras -> timer
            env.notifications -> playing
            else -> null
        }
        expected?.let { nodes -> compose.waitUntil(LOAD_TIMEOUT_MS) { count(nodes()) > 0 } }
        compose.waitForIdle()
        if (expected != event) assertGone("Calendar event", event())
        if (expected != timer) assertGone("Timer", timer())
        if (expected != playing) assertGone("Now playing", playing())
        if (expected == playing) assertShown("Track", compose.onAllNodesWithContentDescription(TRACK, substring = true))

        val alarm = compose.onAllNodesWithContentDescription(string(R.string.glance_alarm_description).substringBefore("%"), substring = true)
        val dnd = compose.onAllNodesWithContentDescription(string(R.string.glance_dnd_description))
        if (env.extras) assertShown("Next alarm", alarm) else assertGone("Next alarm", alarm)
        if (env.extras) assertShown("Do Not Disturb", dnd) else assertGone("Do Not Disturb", dnd)
    }

    /**
     * Long-pressing At a Glance opens the home menu with *Customise At a Glance* (#117).
     * Switched off in settings, At a Glance goes from home, calendar observer and all, and
     * the background's menu offers *Customise At a Glance* instead; back on, it returns.
     */
    private fun checkGlanceOff() {
        val date = { compose.onAllNodes(hasClickLabel(string(R.string.open_calendar))) }
        val customise = { compose.onAllNodesWithText(string(R.string.customise_glance)) }
        date()[0].performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertShown("Customise At a Glance", customise())
        backToPopup()
        assertGone("Customise At a Glance", customise())

        val glance = GlanceSettings(app)
        val observers = { compose.runOnIdle { shadowOf(app.contentResolver).getContentObservers(CalendarContract.CONTENT_URI).size } }
        glance.setEnabled(false)
        compose.waitForIdle()
        assertGone("At a Glance", date())
        assertGone("Next alarm", compose.onAllNodesWithContentDescription(string(R.string.glance_alarm_description).substringBefore("%"), substring = true))
        assertEquals(0, observers())
        // Nothing to long-press now: the background's menu offers to customise it (#145),
        // which opens its page afresh in the settings task.
        compose.onAllNodes(isRoot())[0].performTouchInput { longClick(Offset(4f, 4f)) }
        compose.waitForIdle()
        shadowOf(app).clearNextStartedActivities()
        customise()[0].performClick()
        compose.waitForIdle()
        val started = shadowOf(app).nextStartedActivity
        assertEquals(GlanceSettingsActivity::class.java.name, started.component?.className)
        assertEquals(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
            started.flags and (Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        assertGone("Home menu", compose.onAllNodesWithText(string(R.string.wallpaper_and_style)))
        glance.setEnabled(true)
        compose.waitForIdle()
        assertShown("At a Glance", date())
        if (env.calendar) compose.waitUntil(LOAD_TIMEOUT_MS) { count(compose.onAllNodesWithText(EVENT, substring = true)) > 0 }
    }

    /**
     * The camera's long-press menu lists its newest notifications ([CAMERA_NOTIFICATIONS],
     * some with a mistyped text extra), the rest as "+N more"; tapping that closes the menu.
     */
    @OptIn(ExperimentalTestApi::class)
    private fun checkNotificationMenu(scenario: ActivityScenario<MainActivity>) {
        compose.onAllNodesWithText("com.example.camera")[0].performTouchInput { longClick() }
        compose.waitForIdle()
        // Posted as "Message 1" (oldest) to "Message $CAMERA_NOTIFICATIONS"; "Message 0" is another app's.
        val newest = (CAMERA_NOTIFICATIONS downTo 1).map { "Message $it" }
        newest.take(MAX_SHOWN).forEach { assertShown(it, compose.onAllNodesWithText(it)) }
        newest.drop(MAX_SHOWN).forEach { assertGone(it, compose.onAllNodesWithText(it)) }
        assertEquals(MAX_SHOWN, count(compose.onAllNodesWithText("Message ", substring = true)))
        // Swiped away: dismissed through the listener, gone from the menu straight away.
        compose.onNodeWithText(newest[0]).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertGone("Dismissed notification", compose.onAllNodesWithText(newest[0]))
        assertTrue("Not cancelled", dots!!.get().activeNotifications.none { it.id == CAMERA_NOTIFICATIONS })
        // TalkBack's way: the row's Dismiss action.
        compose.onNodeWithText(newest[1]).performCustomAccessibilityActionWithLabel(string(R.string.notification_dismiss))
        compose.waitForIdle()
        assertGone("Notification dismissed by its action", compose.onAllNodesWithText(newest[1]))
        assertTrue("Not cancelled by the action", dots!!.get().activeNotifications.none { it.id == CAMERA_NOTIFICATIONS - 1 })
        // Personal notifications are shown in full, though private (the default visibility).
        assertGone("Contents hidden", compose.onAllNodesWithText(string(R.string.notification_contents_hidden)))
        val more = CAMERA_NOTIFICATIONS - MAX_SHOWN
        val footer = app.resources.getQuantityString(R.plurals.notifications_more, more, more)
        compose.onNodeWithText(footer).performClick()
        compose.waitForIdle()
        assertGone("Notification menu", compose.onAllNodesWithText(footer))
        if (env.work == Work.Running) checkWorkNotification()
    }

    /** The work mail app's private notification: listed, with its contents hidden. */
    private fun checkWorkNotification() {
        val previews = NotificationDotsService.dots.value.filterKeys { it.packageName == "com.example.mail" }.values.flatMap { it.recent }
        assertEquals(1, previews.size)
        assertTrue("Work notification not redacted: ${previews[0]}", previews[0].contentHidden && previews[0].title.isEmpty() && previews[0].text.isEmpty())
        // On the second page: paged there (as TalkBack would), and back after.
        pages(SemanticsActions.PageRight)
        compose.waitForIdle()
        compose.onNodeWithText("com.example.mail").performTouchInput { longClick() }
        compose.waitForIdle()
        assertShown("Contents hidden", compose.onAllNodesWithText(string(R.string.notification_contents_hidden)))
        assertGone("Private title", compose.onAllNodesWithText(FakeDevice.PRIVATE_TITLE, substring = true))
        // Back, delivered to the focused window (the menu's popup) as on a device, closes it.
        backToPopup()
        assertGone("Menu after back", compose.onAllNodesWithText(string(R.string.notification_contents_hidden)))
        compose.onNodeWithText("com.example.mail").performTouchInput { longClick() }
        compose.waitForIdle()
        // Tapped: the menu closes and it opens (the app here: it has no content intent).
        compose.onNodeWithText(string(R.string.notification_contents_hidden)).performClick()
        compose.waitForIdle()
        assertGone("Work notification menu", compose.onAllNodesWithText(string(R.string.notification_contents_hidden)))
        pages(SemanticsActions.PageLeft)
        compose.waitForIdle()
    }

    /**
     * A screen reader's way into an app's long-press menu on home (#108): the messages app's
     * shortcut is one of its icon's actions, and starts it.
     */
    @OptIn(ExperimentalTestApi::class)
    private fun checkHomeIconActions() {
        val messages = hasText("com.example.messages") and hasCustomAction(APP_SHORTCUT)
        compose.waitUntil(LOAD_TIMEOUT_MS) { count(compose.onAllNodes(messages)) > 0 }
        compose.onNode(messages).performCustomAccessibilityActionWithLabel(APP_SHORTCUT)
        compose.waitForIdle()
        assertEquals(listOf("compose"), FakeSystem.startedShortcuts)
    }

    /**
     * An app in the drawer as a screen reader finds it (#108): one stop (the icon and its
     * label one node, described by the app's name), which launches it when activated, opens
     * its menu when long-pressed, and has the menu's entries as actions.
     */
    @OptIn(ExperimentalTestApi::class)
    private fun checkDrawerIcon() {
        val name = "com.example.sheets"
        val icons = compose.onAllNodes(hasText(name) and hasContentDescription(name))
        val shown = count(icons)
        assertTrue("$name isn't in the drawer", shown > 0)
        // Nothing else says its name: no separate image or label stops.
        assertEquals(shown, count(compose.onAllNodes(hasText(name) or hasContentDescription(name))))
        assertEquals(shown, count(compose.onAllNodes(hasContentDescription(name), useUnmergedTree = true)))

        val icon = icons[0]
        icon.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(name, FakeSystem.launched.lastOrNull()?.packageName)

        icon.performCustomAccessibilityActionWithLabel(string(R.string.app_info))
        compose.waitForIdle()
        assertEquals(listOf(name), FakeSystem.appDetails.map { it.packageName })
        listOf(R.string.add_to_home_screen, R.string.uninstall).forEach { label ->
            icon.assert(hasCustomAction(string(label)))
        }

        icon.performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertShown("App menu", compose.onAllNodesWithText(string(R.string.uninstall)))
        backToPopup()
        assertGone("App menu", compose.onAllNodesWithText(string(R.string.uninstall)))
    }

    /**
     * Home pressed while a long-press menu is open closes it (#110): a drawer app's menu,
     * along with the drawer, and home's own menu.
     */
    private fun checkHomeClosesMenus(scenario: ActivityScenario<MainActivity>) {
        compose.onNodeWithContentDescription(string(R.string.search_hint)).performClick()
        compose.waitForIdle()
        val name = "com.example.sheets"
        val drawerIcons = { compose.onAllNodes(hasText(name) and hasContentDescription(name)) }
        drawerIcons()[0].performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertShown("App menu", compose.onAllNodesWithText(string(R.string.uninstall)))
        homePressed(scenario)
        assertGone("App menu after Home", compose.onAllNodesWithText(string(R.string.uninstall)))
        assertGone("Drawer after Home", drawerIcons())

        // Home's menu: a long-press on the background (the corner, clear of everything else).
        compose.onAllNodes(isRoot())[0].performTouchInput { longClick(Offset(4f, 4f)) }
        compose.waitForIdle()
        assertShown("Home menu", compose.onAllNodesWithText(string(R.string.wallpaper_and_style)))
        // Only a long-press on At a Glance offers to customise it.
        assertGone("Customise At a Glance", compose.onAllNodesWithText(string(R.string.customise_glance)))
        homePressed(scenario)
        assertGone("Home menu after Home", compose.onAllNodesWithText(string(R.string.wallpaper_and_style)))
    }

    /** The Home button pressed while home is showing: the activity gets a new home intent. */
    private fun homePressed(scenario: ActivityScenario<MainActivity>) {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, home) }
        compose.waitForIdle()
    }

    private fun hasCustomAction(label: String) = SemanticsMatcher("has the action \"$label\"") { node ->
        SemanticsActions.CustomActions in node.config && node.config[SemanticsActions.CustomActions].any { it.label == label }
    }

    /** Home's pager turned a page ([SemanticsActions.PageLeft] or PageRight). */
    private fun pages(action: SemanticsPropertyKey<AccessibilityAction<() -> Boolean>>) {
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(action))[0].performSemanticsAction(action)
    }

    private fun folderDescription(name: String, items: Int) = app.resources.getQuantityString(R.plurals.folder_description, items, name, items)

    private fun back(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /**
     * Back as the system delivers it while a popup (a long-press menu) is open: to the popup's
     * own focused window, not the activity's dispatcher ([back]), which never sees it.
     */
    private fun backToPopup() {
        compose.runOnIdle {
            val global = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
            val views = global.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(global) as List<*>
            val popup = views.filterIsInstance<android.view.View>().last { it.javaClass.simpleName == "PopupLayout" }
            popup.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK))
            popup.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK))
        }
        compose.waitForIdle()
    }

    private fun count(nodes: SemanticsNodeInteractionCollection) = nodes.fetchSemanticsNodes(atLeastOneRootRequired = false).size
    private fun assertShown(what: String, nodes: SemanticsNodeInteractionCollection) = assertTrue("$what isn't shown", count(nodes) > 0)
    private fun assertGone(what: String, nodes: SemanticsNodeInteractionCollection) = assertTrue("$what is shown", count(nodes) == 0)

    private class Layout(val home: Int)

    /**
     * Apps, profiles, grants and a stored layout of three pages and the dock:
     *  - page 0: a 4×2 widget with settings; apps; an enabled and a disabled pinned shortcut;
     *    a placeholder for an app that isn't available; a named folder of two apps and a
     *    shortcut.
     *  - page 1: a 2×2 widget, and one the system has no provider info for; apps; a work app
     *    and a private space app (placeholders when paused, or always for private space).
     *  - page 2: one app, and a placeholder for an entry from a newer Hearth.
     *  - the dock: five slots pinned, or two (the rest suggestions, or empty); one is an
     *    unnamed folder.
     */
    private fun setUpPhone(device: FakeDevice): Layout {
        val me = device.me
        val apps = listOf("calendar", "camera", "chrome", "clock", "maps", "photos", "messages", "music", "notes", "files", "docs", "sheets", "podcasts")
            .map { "com.example.$it" }
        apps.forEach { device.install(it) }
        device.install("com.example.updating", listed = false)
        device.pinShortcut("com.example.chrome", "news", "News")
        device.pinShortcut("com.example.maps", "home", "Directions home", enabled = false)
        device.publishShortcut("com.example.messages", "compose", APP_SHORTCUT)
        val clockWidget = device.bindWidget(1, "com.example.clock", "Clock widget", reconfigurable = true)
        val agenda = device.bindWidget(2, "com.example.calendar", "Agenda", reconfigurable = false)

        val work: UserHandle? = if (env.work == Work.None) null else device.addProfile(10, UserManager.USER_TYPE_PROFILE_MANAGED, paused = env.work == Work.Paused)
        work?.let { device.install("com.example.mail", it); device.install("com.example.chrome", it) }
        val private: UserHandle? = if (env.private == Private.None) null else device.addProfile(11, UserManager.USER_TYPE_PROFILE_PRIVATE, paused = env.private == Private.Locked)
        private?.let { device.install("com.example.bank", it) }

        if (env.calendar) device.grantCalendar()
        device.addCalendarEvent(EVENT)
        device.setUsageAccess(env.usage, listOf("com.example.music", "com.example.photos", "com.example.maps"))
        val now = System.currentTimeMillis()
        device.playMedia("com.example.music", TRACK, "Neil Young")
        if (env.notifications) {
            val timer = if (env.extras) now + 5 * 60_000L else null
            // A work notification, for the menu to redact (only while the profile runs: a paused one posts nothing).
            val private = work?.takeIf { env.work == Work.Running }?.let { listOf("com.example.mail" to it) }.orEmpty()
            dots = device.grantNotificationAccess(listOf("com.example.messages") + List(CAMERA_NOTIFICATIONS) { "com.example.camera" }, timerEndsAt = timer, private = private)
        }
        if (env.extras) device.setNextAlarm(now + 2 * 60 * 60_000L)
        device.setDoNotDisturb(env.extras)
        // A screen reader on, so icons offer their apps' shortcuts as actions.
        device.setAccessibilityOn(true)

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
            placed(StoredItem.Folder(1, HOME_FOLDER, listOf(app("docs"), app("sheets"), StoredItem.Shortcut("com.example.chrome", "news", s))), Home, 2, 3),
            placed(StoredItem.Widget(2, agenda.flattenToString(), s), Home, 0, 0, page = 1, span = Span(2, 2)),
            placed(StoredItem.Widget(3, "com.example.photos/com.example.photos.Widget", s), Home, 2, 0, page = 1, span = Span(2, 2)),
            placed(app("messages"), Home, 0, 2, page = 1),
            placed(app("music"), Home, 1, 2, page = 1),
            placed(app("notes"), Home, 0, 0, page = 2),
            placed(app("files"), Dock, 0),
            placed(StoredItem.Folder(2, "", listOf(app("clock"), app("podcasts"))), Dock, 3),
        )
        work?.let { items += placed(app("mail", device.serial(it)), Home, 2, 2, page = 1) }
        private?.let { items += placed(app("bank", device.serial(it)), Home, 3, 2, page = 1) }
        if (env.dockFull) {
            items += placed(app("calendar"), Dock, 1)
            items += placed(StoredItem.Shortcut("com.example.chrome", "news", s), Dock, 2)
            items += placed(work?.let { app("chrome", device.serial(it)) } ?: app("updating"), Dock, 4)
        }
        val unreadable = listOf(ItemPos(Home, 1, 0, 2) to "stack")
        device.storeLayout(items, unreadable)
        return Layout(home = items.count { it.pos.container == Home } + unreadable.size)
    }
}

private const val LOAD_TIMEOUT_MS = 5_000L
private const val IDLE_TIMEOUT_S = 10L

// Espresso's idling timeout, which Compose's waitForIdle uses (Espresso is only on the runtime classpath).
private val idlingPolicies get() = Class.forName("androidx.test.espresso.IdlingPolicies")

private fun idleTimeout(): Pair<Long, TimeUnit> {
    val policy = idlingPolicies.getMethod("getMasterIdlingPolicy").invoke(null)
    return policy.javaClass.getMethod("getIdleTimeout").invoke(policy) as Long to
        policy.javaClass.getMethod("getIdleTimeoutUnit").invoke(policy) as TimeUnit
}

private fun setIdleTimeout(time: Long, unit: TimeUnit) {
    idlingPolicies.getMethod("setMasterPolicyTimeout", Long::class.javaPrimitiveType, TimeUnit::class.java).invoke(null, time, unit)
}
