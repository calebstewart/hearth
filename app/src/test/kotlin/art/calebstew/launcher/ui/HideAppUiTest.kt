package art.calebstew.launcher.ui

import android.os.Looper
import android.os.UserManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import art.calebstew.launcher.CalendarPermissionShadow
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.FakeDevice.Companion.placed
import art.calebstew.launcher.LauncherAppsShadow
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.MainActivity
import art.calebstew.launcher.R
import art.calebstew.launcher.SettingsActivity
import art.calebstew.launcher.Tile
import art.calebstew.launcher.UserManagerShadow
import art.calebstew.launcher.data.Container.Home
import art.calebstew.launcher.data.HiddenApp
import art.calebstew.launcher.data.LauncherSettings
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Hiding apps from the drawer (#120), on the real home screen ([MainActivity]): the drawer's
 * *Hide app* entry (also a screen reader's action) takes an app out of the list but not off
 * home; search still finds it unless *Show hidden apps in search* is off, and offers *Unhide
 * app*; hidden apps aren't suggested. Never offered for private space.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class HideAppUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun string(id: Int) = app.getString(id)
    private fun pkg(name: String) = "com.example.$name"
    private lateinit var device: FakeDevice

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    /**
     * Maps is on home, and suggested with music (usage history); notes is only in the drawer.
     * Private space (unlocked) has a bank app. Under Robolectric, apps' labels are their
     * package names.
     */
    private fun launch(test: (LauncherViewModel) -> Unit) {
        device = FakeDevice(app)
        listOf("maps", "music", "notes", "camera").forEach { device.install(pkg(it)) }
        val private = device.addProfile(11, UserManager.USER_TYPE_PROFILE_PRIVATE, paused = false)
        device.install(pkg("bank"), private)
        device.setUsageAccess(true, listOf(pkg("maps"), pkg("music")))
        device.setAccessibilityOn(true)
        device.storeLayout(listOf(placed(StoredItem.App("${pkg("maps")}/${pkg("maps")}.Main", device.serial(device.me)), Home, 0, 0)))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: LauncherViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[LauncherViewModel::class.java] }
            compose.waitUntil(LOAD_TIMEOUT_MS) { vm.homeItems.value.size == 1 && vm.suggestions.value.isNotEmpty() }
            compose.waitForIdle()
            test(vm)
        }
    }

    @Test
    fun `hiding from the drawer's menu takes an app out of the list, and search can unhide it`() = launch { vm ->
        openDrawer()
        assertTrue(hasAction(drawerIcon(pkg("notes"))[0], string(R.string.hide_app)))
        // Private space has its own lock: nothing to hide there.
        assertFalse(hasAction(drawerIcon(pkg("bank"))[0], string(R.string.hide_app)))

        compose.onAllNodesWithText(pkg("notes"))[0].performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.hide_app)).performClick()
        waitFor { PackageUser(pkg("notes"), device.me) in vm.hiddenApps.value }
        compose.waitForIdle()
        assertEquals(setOf("${pkg("notes")}#${device.serial(device.me)}"), vm.settings.hiddenApps.value)
        assertGone(pkg("notes"))
        assertShown(pkg("camera"))

        // Search still finds it (on by default)...
        compose.onNode(hasSetTextAction()).performTextInput("notes")
        compose.waitForIdle()
        assertShown(pkg("notes"))
        // ...unless that's turned off.
        compose.runOnIdle { vm.settings.setShowHiddenInSearch(false) }
        compose.waitForIdle()
        assertGone(pkg("notes"))
        compose.runOnIdle { vm.settings.setShowHiddenInSearch(true) }
        compose.waitForIdle()

        // Found by search, it offers Unhide app instead.
        assertFalse(hasAction(drawerIcon(pkg("notes"))[0], string(R.string.hide_app)))
        compose.onAllNodesWithText(pkg("notes"))[0].performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.unhide_app)).performClick()
        waitFor { vm.hiddenApps.value.isEmpty() }
        assertTrue(vm.settings.hiddenApps.value.isEmpty())

        // Back in the list.
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.waitForIdle()
        assertShown(pkg("notes"))
    }

    @Test
    fun `a hidden app stays on home but isn't suggested`() = launch { vm ->
        assertTrue(vm.suggestions.value.any { it.packageName == pkg("maps") })
        assertTrue(vm.dock.value.any { (it.tile as? Tile.App)?.app?.packageName == pkg("maps") })

        // As a screen reader would: the action on the drawer's list entry.
        openDrawer()
        val maps = drawerIcon(pkg("maps"))
        val listed = (0 until count(maps)).map { maps[it] }.last { hasAction(it, string(R.string.hide_app)) }
        val action = listed.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == string(R.string.hide_app) }
        compose.runOnIdle { action.action() }
        waitFor { vm.suggestions.value.none { it.packageName == pkg("maps") } }
        compose.waitForIdle()

        assertTrue(vm.suggestions.value.any { it.packageName == pkg("music") })
        assertTrue(vm.dock.value.none { (it.tile as? Tile.App)?.app?.packageName == pkg("maps") })
        // Still on home.
        assertEquals(pkg("maps"), (vm.homeItems.value.single().tile as Tile.App).app.packageName)

        compose.runOnIdle { vm.unhideApp(vm.appsState.value.apps.first { it.packageName == pkg("maps") }) }
        waitFor { vm.suggestions.value.any { it.packageName == pkg("maps") } }
    }

    @Test
    fun `settings list hidden apps, including those of profiles not here, and unhide them`() {
        device = FakeDevice(app)
        device.install(pkg("notes"))
        val settings = LauncherSettings(app)
        settings.hideApp(HiddenApp(pkg("notes"), device.serial(device.me)))
        settings.hideApp(HiddenApp(pkg("slack"), 99))
        ActivityScenario.launch(SettingsActivity::class.java).use {
            val list = compose.onNode(hasScrollAction())
            list.performScrollToNode(hasText(string(R.string.settings_hidden_apps)))
            // Looked up off the main thread: the app's name once found, else its package name.
            list.performScrollToNode(hasText(pkg("slack")))
            waitFor { count(compose.onAllNodesWithText(string(R.string.settings_hidden_app_unavailable))) == 1 }
            assertShown(pkg("notes"))
            assertShown(string(R.string.settings_unhide_all))

            compose.onNodeWithContentDescription(app.getString(R.string.settings_unhide_app, pkg("notes"))).performClick()
            compose.waitForIdle()
            assertEquals(setOf(HiddenApp(pkg("slack"), 99).key), settings.hiddenApps.value)
            assertGone(pkg("notes"))
            assertGone(string(R.string.settings_unhide_all))
        }
    }

    /**
     * Wait for [condition], running the main looper each time: a view model flow fed by
     * another (the resolved hidden apps feeding suggestions) can still be queued there when
     * Compose has nothing left to do.
     */
    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(LOAD_TIMEOUT_MS) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun openDrawer() {
        compose.onNodeWithContentDescription(string(R.string.search_hint)).performClick()
        compose.waitForIdle()
    }

    private fun drawerIcon(label: String): SemanticsNodeInteractionCollection =
        compose.onAllNodes(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))

    private fun hasAction(node: SemanticsNodeInteraction, label: String): Boolean =
        node.fetchSemanticsNode().config[SemanticsActions.CustomActions].any { it.label == label }

    private fun count(nodes: SemanticsNodeInteractionCollection) = nodes.fetchSemanticsNodes(atLeastOneRootRequired = false).size
    private fun assertShown(text: String) = assertTrue("$text isn't shown", count(compose.onAllNodesWithText(text)) > 0)
    private fun assertGone(text: String) = assertTrue("$text is shown", count(compose.onAllNodesWithText(text)) == 0)

    private companion object {
        const val LOAD_TIMEOUT_MS = 5_000L
    }
}
