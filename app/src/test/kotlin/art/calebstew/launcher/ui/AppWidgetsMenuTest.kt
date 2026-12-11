package art.calebstew.launcher.ui

import android.content.Intent
import android.os.UserManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import art.calebstew.launcher.CalendarPermissionShadow
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.FakeDevice.Companion.placed
import art.calebstew.launcher.LauncherAppsShadow
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.MainActivity
import art.calebstew.launcher.R
import art.calebstew.launcher.UserManagerShadow
import art.calebstew.launcher.data.Container.Dock
import art.calebstew.launcher.data.Container.Home
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.notifications.PackageUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The *Widgets* entry of an app's long-press menu (#115), on the real home screen
 * ([MainActivity], as in HomeSmokeTest): only for apps with widget providers, never for
 * private space; it opens the picker showing only that app's widgets (in that profile),
 * which can be widened to every app's. Also a screen reader's action, from the drawer too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class AppWidgetsMenuTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun string(id: Int) = app.getString(id)
    private fun pkg(name: String) = "com.example.$name"
    private fun stored(name: String) = StoredItem.App("com.example.$name/com.example.$name.Main", 0)

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    /**
     * Home has the clock (with widgets) and the camera (without); the dock has notes (with
     * widgets). A work profile has its own clock with a widget, and private space a bank app
     * with one. Under Robolectric, apps' labels are their package names.
     */
    private fun launch(test: (ActivityScenario<MainActivity>) -> Unit) {
        val device = FakeDevice(app)
        listOf("clock", "camera", "notes", "maps").forEach { device.install(pkg(it)) }
        device.installWidgetProvider(pkg("clock"), CLOCK_WIDGET)
        device.installWidgetProvider(pkg("notes"), NOTES_WIDGET)
        val work = device.addProfile(10, UserManager.USER_TYPE_PROFILE_MANAGED, paused = false)
        device.install(pkg("clock"), work)
        device.installWidgetProvider(pkg("clock"), WORK_CLOCK_WIDGET, work)
        val private = device.addProfile(11, UserManager.USER_TYPE_PROFILE_PRIVATE, paused = false)
        device.install(pkg("bank"), private)
        device.installWidgetProvider(pkg("bank"), BANK_WIDGET, private)
        // A screen reader on, so icons carry their menus' entries as actions.
        device.setAccessibilityOn(true)
        device.storeLayout(
            listOf(
                placed(stored("clock"), Home, 0, 0),
                placed(stored("camera"), Home, 1, 0),
                placed(stored("notes"), Dock, 0),
            ),
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: LauncherViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[LauncherViewModel::class.java] }
            compose.waitUntil(LOAD_TIMEOUT_MS) { vm.homeItems.value.size == 2 && vm.appsWithWidgets.value.isNotEmpty() }
            compose.waitForIdle()
            // Personal and work apps with widgets; private space's never.
            assertEquals(setOf(pkg("clock") to device.me, pkg("notes") to device.me, pkg("clock") to work), vm.appsWithWidgets.value.map { it.packageName to it.user }.toSet())
            assertFalse(PackageUser(pkg("bank"), private) in vm.appsWithWidgets.value)
            test(scenario)
        }
    }

    @Test
    fun `only apps with widgets have the entry, which opens the picker on their widgets`() = launch {
        // The camera has no widgets: no entry.
        longPress(pkg("camera"))
        assertShown(string(R.string.app_info))
        assertGone(string(R.string.widgets))
        dismissMenu()

        // The clock has: the entry closes the menu and opens the picker on its widgets only,
        // not the work profile's clock's nor other apps'.
        longPress(pkg("clock"))
        compose.onNodeWithText(string(R.string.widgets)).performClick()
        compose.waitForIdle()
        assertGone(string(R.string.app_info))
        assertShown(app.getString(R.string.widgets_for_app, pkg("clock")))
        assertShown(CLOCK_WIDGET)
        assertGone(WORK_CLOCK_WIDGET)
        assertGone(NOTES_WIDGET)
        assertGone(string(R.string.suggested_widgets))

        // All widgets: the filter goes.
        compose.onNodeWithText(string(R.string.show_all_widgets)).performClick()
        compose.waitForIdle()
        assertGone(app.getString(R.string.widgets_for_app, pkg("clock")))
        listOf(CLOCK_WIDGET, NOTES_WIDGET, WORK_CLOCK_WIDGET).forEach(::assertShown)
        assertGone(BANK_WIDGET)
    }

    @Test
    fun `a screen reader's action, from the dock and the drawer, never for private space`() = launch { scenario ->
        assertTrue(hasWidgetsAction(icon(pkg("clock"))))
        assertFalse(hasWidgetsAction(icon(pkg("camera"))))

        // The dock's notes: straight to its widgets.
        icon(pkg("notes")).customAction(string(R.string.widgets))
        assertShown(app.getString(R.string.widgets_for_app, pkg("notes")))
        assertShown(NOTES_WIDGET)
        assertGone(CLOCK_WIDGET)
        compose.onNodeWithText(string(R.string.show_all_widgets)).assertExists()
        // Back closes it: home again.
        back(scenario)
        assertGone(string(R.string.show_all_widgets))

        // In the drawer: private space's bank app has no entry; the clock's closes the drawer.
        compose.onNodeWithContentDescription(string(R.string.search_hint)).performClick()
        compose.waitForIdle()
        val bank = drawerIcon(pkg("bank"))
        assertTrue("bank isn't in the drawer", count(bank) > 0)
        assertFalse(hasWidgetsAction(bank[0]))
        val clock = drawerIcon(pkg("clock"))[0]
        assertTrue(hasWidgetsAction(clock))
        clock.customAction(string(R.string.widgets))
        assertShown(app.getString(R.string.widgets_for_app, pkg("clock")))
        assertShown(CLOCK_WIDGET)
        assertGone(NOTES_WIDGET)
        // Back closes the picker, and the drawer has gone with the menu.
        back(scenario)
        assertGone(string(R.string.show_all_widgets))
        assertEquals(0, count(drawerIcon(pkg("maps"))))
        assertShown(pkg("camera"))
    }

    @Test
    fun `Home closes the filtered picker, and home's own Widgets entry opens it unfiltered`() = launch { scenario ->
        longPress(pkg("clock"))
        compose.onNodeWithText(string(R.string.widgets)).performClick()
        compose.waitForIdle()
        assertShown(app.getString(R.string.widgets_for_app, pkg("clock")))

        homePressed(scenario)
        assertGone(CLOCK_WIDGET)
        assertGone(app.getString(R.string.widgets_for_app, pkg("clock")))

        // Home's menu (a long-press on the background, clear of everything else): every widget.
        compose.onAllNodes(isRoot())[0].performTouchInput { longClick(Offset(4f, 4f)) }
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.widgets)).performClick()
        compose.waitForIdle()
        assertGone(app.getString(R.string.widgets_for_app, pkg("clock")))
        assertGone(string(R.string.show_all_widgets))
        listOf(CLOCK_WIDGET, NOTES_WIDGET, WORK_CLOCK_WIDGET).forEach(::assertShown)
    }

    /** The Home button pressed while home is showing: the activity gets a new home intent. */
    private fun homePressed(scenario: ActivityScenario<MainActivity>) {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, home) }
        compose.waitForIdle()
    }

    private fun back(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun longPress(label: String) {
        compose.onAllNodesWithText(label)[0].performTouchInput { longClick() }
        compose.waitForIdle()
    }

    /** Closes the open long-press menu as the system's Back does (to the popup's own window). */
    private fun dismissMenu() {
        compose.runOnIdle {
            val global = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
            val views = global.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(global) as List<*>
            val popup = views.filterIsInstance<android.view.View>().last { it.javaClass.simpleName == "PopupLayout" }
            popup.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK))
            popup.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK))
        }
        compose.waitForIdle()
        assertGone(string(R.string.app_info))
    }

    /** A home or dock icon's node (described by its app's name, with its actions; the dock's have no label). */
    private fun icon(label: String): SemanticsNodeInteraction =
        compose.onNode(hasContentDescription(label) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))

    private fun drawerIcon(label: String): SemanticsNodeInteractionCollection =
        compose.onAllNodes(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))

    private fun hasWidgetsAction(node: SemanticsNodeInteraction): Boolean =
        node.fetchSemanticsNode().config[SemanticsActions.CustomActions].any { it.label == string(R.string.widgets) }

    private fun SemanticsNodeInteraction.customAction(label: String) {
        val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        compose.runOnIdle { action.action() }
        compose.waitForIdle()
    }

    private fun count(nodes: SemanticsNodeInteractionCollection) = nodes.fetchSemanticsNodes(atLeastOneRootRequired = false).size
    private fun assertShown(text: String) = assertTrue("$text isn't shown", count(compose.onAllNodesWithText(text)) > 0)
    private fun assertGone(text: String) = assertTrue("$text is shown", count(compose.onAllNodesWithText(text)) == 0)

    private companion object {
        const val CLOCK_WIDGET = "Clock face"
        const val WORK_CLOCK_WIDGET = "Work clock face"
        const val NOTES_WIDGET = "Note list"
        const val BANK_WIDGET = "Balance"
        const val LOAD_TIMEOUT_MS = 5_000L
    }
}
