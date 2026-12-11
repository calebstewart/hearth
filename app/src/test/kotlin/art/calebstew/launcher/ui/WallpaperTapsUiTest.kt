package art.calebstew.launcher.ui

import android.app.WallpaperManager
import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import art.calebstew.launcher.CalendarPermissionShadow
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.FakeDevice.Companion.placed
import art.calebstew.launcher.LauncherAppsShadow
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.MainActivity
import art.calebstew.launcher.UserManagerShadow
import art.calebstew.launcher.data.Container.Dock
import art.calebstew.launcher.data.Container.Home
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.data.WorkspaceItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowWallpaperManager.WallpaperCommandRecord
import kotlin.math.roundToInt

/** Taps on empty home space and drops on home reach the wallpaper (#122), and nothing else does. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class WallpaperTapsUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    @Test
    fun `the decision`() {
        assertTrue(isWallpaperTap(onWidget = false, deselectedWidget = false, homeCovered = false))
        assertFalse(isWallpaperTap(onWidget = true, deselectedWidget = false, homeCovered = false))
        assertFalse(isWallpaperTap(onWidget = false, deselectedWidget = true, homeCovered = false))
        assertFalse(isWallpaperTap(onWidget = false, deselectedWidget = false, homeCovered = true))
    }

    @Test
    fun `a tap on empty space is sent in window coordinates`() = launch { scenario, _ ->
        val point = emptyPoint()
        compose.onRoot().performTouchInput { click(point) }
        compose.waitForIdle()
        val taps = records(scenario).filter { it.action == WallpaperManager.COMMAND_TAP }
        assertEquals(1, taps.size)
        val origin = composeOrigin(scenario)
        assertEquals((origin[0] + point.x.roundToInt()).toFloat(), taps[0].x.toFloat(), 1f)
        assertEquals((origin[1] + point.y.roundToInt()).toFloat(), taps[0].y.toFloat(), 1f)
        assertNotNull(taps[0].windowToken)
    }

    @Test
    fun `icons, long-presses and swipes aren't taps`() = launch { scenario, _ ->
        item(pkg("maps")).performClick()
        compose.waitForIdle()
        // A swipe up opens the drawer; one down pulls the shade.
        compose.onRoot().performTouchInput { swipeUp(startY = centerY, endY = centerY - height / 4f) }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), records(scenario).map { it.action })
    }

    @Test
    fun `a long-press on empty space opens the menu, not a tap`() = launch { scenario, _ ->
        val point = emptyPoint()
        compose.onRoot().performTouchInput { longClick(point) }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), records(scenario).map { it.action })
    }

    @Test
    fun `a drop on home is sent where it landed`() = launch { scenario, vm ->
        val from = item(pkg("maps")).fetchSemanticsNode().boundsInRoot
        val to = emptyPoint()
        item(pkg("maps")).performTouchInput {
            down(center)
            advanceEventTime(LONG_PRESS_MS)
            moveTo(center + (to - from.center) * 0.5f)
            moveTo(center + (to - from.center))
            advanceEventTime(STEP_MS)
            up()
        }
        compose.waitForIdle()
        val moved = vm.prefs.workspace.value.items.single { (it.key as? WorkspaceItem.App)?.packageName == pkg("maps") }.pos
        assertTrue("maps is still at $moved", moved != ItemPos(Home, 0, 0, 0))
        val drops = records(scenario).filter { it.action == WallpaperManager.COMMAND_DROP }
        assertEquals(1, drops.size)
        val origin = composeOrigin(scenario)
        assertEquals((origin[0] + to.x.roundToInt()).toFloat(), drops[0].x.toFloat(), 2f)
        assertEquals((origin[1] + to.y.roundToInt()).toFloat(), drops[0].y.toFloat(), 2f)
        assertTrue(records(scenario).none { it.action == WallpaperManager.COMMAND_TAP })
    }

    private fun pkg(name: String) = "com.example.$name"
    private fun stored(name: String) = StoredItem.App("com.example.$name/com.example.$name.Main", 0)

    /** Maps at home's first cell, files in the dock. */
    private fun launch(test: (ActivityScenario<MainActivity>, LauncherViewModel) -> Unit) {
        val device = FakeDevice(app)
        listOf("maps", "files").forEach { device.install(pkg(it)) }
        device.storeLayout(listOf(placed(stored("maps"), Home, 0, 0), placed(stored("files"), Dock, 0)))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: LauncherViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[LauncherViewModel::class.java] }
            compose.waitUntil(LOAD_TIMEOUT_MS) { vm.homeItems.value.size == 1 }
            compose.waitForIdle()
            test(scenario, vm)
        }
    }

    /** The middle of the screen: in the grid, rows below maps, nothing there. */
    private fun emptyPoint(): Offset {
        val size = compose.onRoot().fetchSemanticsNode().size
        return Offset(size.width / 2f, size.height / 2f)
    }

    private fun item(label: String): SemanticsNodeInteraction =
        compose.onNode(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))

    private fun records(scenario: ActivityScenario<MainActivity>): List<WallpaperCommandRecord> {
        var records = emptyList<WallpaperCommandRecord>()
        scenario.onActivity { records = shadowOf(WallpaperManager.getInstance(it)).wallpaperCommandRecords.toList() }
        return records
    }

    private fun composeOrigin(scenario: ActivityScenario<MainActivity>): IntArray {
        val origin = IntArray(2)
        scenario.onActivity { it.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).getLocationInWindow(origin) }
        return origin
    }

    private companion object {
        const val LOAD_TIMEOUT_MS = 5_000L
        const val LONG_PRESS_MS = 1_000L
        const val STEP_MS = 16L
    }
}
