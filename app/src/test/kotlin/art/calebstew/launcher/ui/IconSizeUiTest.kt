package art.calebstew.launcher.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import art.calebstew.launcher.CalendarPermissionShadow
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.FakeDevice.Companion.placed
import art.calebstew.launcher.LauncherAppsShadow
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.MainActivity
import art.calebstew.launcher.UserManagerShadow
import art.calebstew.launcher.data.Container.Home
import art.calebstew.launcher.data.GridPreset
import art.calebstew.launcher.data.IconSizePreset
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.data.StoredItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The icon size setting (#125) on a 4x4 grid, whose cells have room for any preset: icons on
 * home and in the drawer are drawn at the chosen size as soon as it's changed, and widgets are
 * still told whole cells (#41).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class IconSizeUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private val density get() = app.resources.displayMetrics.density
    private val screenHeightPx get() = app.resources.displayMetrics.heightPixels

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    @Test
    fun `extra large icons on home and in the drawer`() = check(IconSizePreset.ExtraLarge)

    @Test
    fun `small icons on home and in the drawer`() = check(IconSizePreset.Small)

    /** Home at the default size, then switched to [preset]. */
    private fun check(preset: IconSizePreset) {
        val device = FakeDevice(app)
        device.install(PKG)
        device.storeLayout(listOf(placed(StoredItem.App("$PKG/$PKG.Main", 0), Home, 0)))
        val settings = LauncherSettings(app).apply {
            setGrid(GridPreset.G4x4)
            setHomeLabels(false)
            setDockSuggestions(false)
            setDrawerSuggestions(false)
        }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: LauncherViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[LauncherViewModel::class.java] }
            compose.waitUntil(LOAD_TIMEOUT_MS) { vm.homeItems.value.size == 1 }
            compose.waitForIdle()
            val cell = vm.widgets.measured.value.portrait?.cell ?: error("cell not measured")
            assertEquals(IconSize.value, homeIconDp(), 0.5f)
            assertEquals(IconSize.value, drawerIconDp(), 0.5f)

            settings.setIconSize(preset)
            compose.waitForIdle()
            assertEquals("home icon", preset.dp.toFloat(), homeIconDp(), 0.5f)
            assertEquals("drawer icon", preset.dp.toFloat(), drawerIconDp(), 0.5f)
            // Cells stay whole cells (what widgets are told, #41), not icons: only the dock,
            // as tall as its icons, takes its difference from the rows.
            val resized = vm.widgets.measured.value.portrait?.cell ?: error("cell not measured")
            assertEquals(cell.widthDp, resized.widthDp, 0.01f)
            assertEquals(cell.heightDp - (preset.dp - IconSize.value) / ROWS, resized.heightDp, 0.5f)
        }
    }

    /**
     * The app's two icons, top to bottom: on home, and in the closed drawer (parked at the
     * bottom of the screen, out of the accessibility tree, so only in the unmerged one).
     */
    private fun icons(): Pair<SemanticsNode, SemanticsNode> {
        val nodes = compose.onAllNodesWithContentDescription(PKG, substring = true, useUnmergedTree = true).fetchSemanticsNodes()
            .sortedBy { it.boundsInRoot.top }
        assertEquals("icons: ${nodes.map { it.boundsInRoot }}", 2, nodes.size)
        assertTrue("home's icon isn't on screen", nodes.first().boundsInRoot.bottom < screenHeightPx)
        return nodes.first() to nodes.last()
    }

    /** The home icon's size: its height less its padding above and below (no app names on home). */
    private fun homeIconDp(): Float = icons().first.heightDp() - IconPadding.value * 2

    /** The drawer icon's size: its height less its padding and label. */
    private fun drawerIconDp(): Float {
        val drawer = icons().second
        val label = compose.onAllNodesWithText(PKG, useUnmergedTree = true).fetchSemanticsNodes()
            .single { it.boundsInRoot.top >= drawer.boundsInRoot.top }
        return drawer.heightDp() - IconPadding.value * 2 - IconLabelGap.value - label.heightDp()
    }

    private fun SemanticsNode.heightDp() = boundsInRoot.height / density

    private companion object {
        const val PKG = "com.example.sized"
        const val ROWS = 4
        const val LOAD_TIMEOUT_MS = 5_000L
    }
}
