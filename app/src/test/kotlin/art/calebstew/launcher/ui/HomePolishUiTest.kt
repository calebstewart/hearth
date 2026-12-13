package art.calebstew.launcher.ui

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import art.calebstew.launcher.CalendarPermissionShadow
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.FakeDevice.Companion.placed
import art.calebstew.launcher.LauncherAppsShadow
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.MainActivity
import art.calebstew.launcher.R
import art.calebstew.launcher.Tile
import art.calebstew.launcher.UserManagerShadow
import art.calebstew.launcher.data.Container.Home
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.StoredItem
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
 * Polish batch (#128) on the real home screen ([MainActivity]), as a screen reader uses it:
 * *Move to page N* on a home icon, the page dots saying which page shows, the undo snackbar
 * after *Remove*, and *Suggest app again* in the drawer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class HomePolishUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun string(id: Int) = app.getString(id)
    private fun pkg(name: String) = "com.example.$name"
    private lateinit var device: FakeDevice

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    /** Maps and music on page 1, notes on page 2. Under Robolectric, apps' labels are their package names. */
    private fun launch(test: (LauncherViewModel) -> Unit) {
        device = FakeDevice(app)
        listOf("maps", "music", "notes").forEach { device.install(pkg(it)) }
        device.setAccessibilityOn(true)
        fun stored(name: String) = StoredItem.App("${pkg(name)}/${pkg(name)}.Main", device.serial(device.me))
        device.storeLayout(
            listOf(
                placed(stored("maps"), Home, 0, 0),
                placed(stored("music"), Home, 1, 0),
                placed(stored("notes"), Home, 0, 0, page = 1),
            ),
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: LauncherViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[LauncherViewModel::class.java] }
            compose.waitUntil(LOAD_TIMEOUT_MS) { vm.homeItems.value.size == 3 }
            compose.waitForIdle()
            test(vm)
        }
    }

    @Test
    fun `move to page moves a home icon there and shows it, and the page dots say so`() = launch { vm ->
        compose.onNodeWithContentDescription(app.getString(R.string.home_page, 1, 2)).assertExists()
        val maps = homeIcon(pkg("maps"))
        assertTrue(hasAction(maps, app.getString(R.string.move_to_page, 2)))
        assertTrue(hasAction(maps, string(R.string.move_to_new_page)))
        assertFalse("not its own page", hasAction(maps, app.getString(R.string.move_to_page, 1)))

        runAction(maps, app.getString(R.string.move_to_page, 2))
        waitFor { posOf(vm, "maps") == ItemPos(Home, 1, 0, page = 1) }
        compose.waitForIdle()
        // Its page shows, and is announced (a polite live region).
        compose.onNodeWithContentDescription(app.getString(R.string.home_page, 2, 2)).assertExists()
    }

    @Test
    fun `removing an icon offers to undo it, which puts it back`() = launch { vm ->
        compose.mainClock.autoAdvance = false
        runAction(homeIcon(pkg("music")), string(R.string.remove))
        compose.mainClock.advanceTimeBy(500)
        waitFor { vm.homeItems.value.size == 2 }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText(string(R.string.item_removed)).assertExists()
        compose.onNodeWithText(string(R.string.undo)).performClick()
        compose.mainClock.advanceTimeBy(500)
        waitFor { vm.homeItems.value.size == 3 }
        assertEquals(ItemPos(Home, 1, 0), posOf(vm, "music"))
        compose.mainClock.autoAdvance = true
    }

    private fun posOf(vm: LauncherViewModel, name: String): ItemPos? =
        vm.homeItems.value.firstOrNull { (it.tile as? Tile.App)?.app?.packageName == pkg(name) }?.pos

    @Test
    fun `an app taken out of suggestions offers suggest again in the drawer`() = launch { vm ->
        val notes = vm.appsState.value.apps.single { it.packageName == pkg("notes") }
        compose.runOnIdle { vm.dontSuggest(notes) }
        compose.onNodeWithContentDescription(string(R.string.search_hint)).performClick()
        compose.waitForIdle()
        val listed = drawerIcons(pkg("notes"))
        val node = (0 until count(listed)).map { listed[it] }.last { hasAction(it, string(R.string.hide_app)) }
        assertTrue(hasAction(node, string(R.string.suggest_app_again)))
        runAction(node, string(R.string.suggest_app_again))
        waitFor { pkg("notes") !in vm.settings.blockedSuggestions.value }
        compose.waitForIdle()
        assertFalse(hasAction(drawerIcons(pkg("maps"))[0], string(R.string.suggest_app_again)))
    }

    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(LOAD_TIMEOUT_MS) {
        shadowOf(Looper.getMainLooper()).idle()
        runCatching(condition).getOrDefault(false)
    }

    private fun drawerIcons(label: String): SemanticsNodeInteractionCollection =
        compose.onAllNodes(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))

    /** The home icon labelled [label]: the one with the *Move to page* actions. */
    private fun homeIcon(label: String): SemanticsNodeInteraction {
        val nodes = drawerIcons(label)
        return (0 until count(nodes)).map { nodes[it] }.first { node ->
            node.fetchSemanticsNode().config[SemanticsActions.CustomActions].any { it.label == string(R.string.remove) }
        }
    }

    private fun hasAction(node: SemanticsNodeInteraction, label: String): Boolean =
        node.fetchSemanticsNode().config[SemanticsActions.CustomActions].any { it.label == label }

    private fun runAction(node: SemanticsNodeInteraction, label: String) {
        val action = node.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        compose.runOnIdle { action.action() }
    }

    private fun count(nodes: SemanticsNodeInteractionCollection) = nodes.fetchSemanticsNodes(atLeastOneRootRequired = false).size

    private companion object {
        const val LOAD_TIMEOUT_MS = 5_000L
    }
}
