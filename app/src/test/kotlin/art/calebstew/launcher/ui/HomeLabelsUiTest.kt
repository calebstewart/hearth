package art.calebstew.launcher.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Density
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
 * Icon labels on a small phone (360x780 dp) with a 5x6 grid, where rows are shorter than a
 * full-size icon and its label (#109): each label is either laid out whole, inside its icon's
 * cell, or deliberately left out; never cut short.
 *
 * Robolectric draws no system bars, so the screen is 708 dp tall: 780 dp less a 24 dp status
 * bar and 48 dp of 3-button navigation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h708dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class HomeLabelsUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun pkg(row: Int) = "com.example.app$row"

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    @Test
    fun `labels fit short rows`() = check(expectLabels = true)

    @Test
    @Config(fontScale = 1.3f)
    fun `labels fit short rows at a large font size`() = check(expectLabels = null)

    @Test
    fun `with app names off home shows no labels but icons keep their descriptions`() {
        launchHome(homeLabels = false) { _ ->
            val screenHeightPx = app.resources.displayMetrics.heightPixels
            val onHome = { nodes: List<SemanticsNode> -> nodes.filter { it.boundsInRoot.top < screenHeightPx } }
            (0 until ROWS).forEach { row ->
                val labels = onHome(compose.onAllNodesWithText(pkg(row), useUnmergedTree = true).fetchSemanticsNodes())
                assertEquals("${pkg(row)} has labels on home: ${labels.map { it.boundsInRoot }}", 0, labels.size)
                // Still announced: the icon is read by its name.
                val icons = onHome(compose.onAllNodesWithContentDescription(pkg(row), substring = true).fetchSemanticsNodes())
                assertTrue("${pkg(row)} has no icon description on home", icons.isNotEmpty())
            }
            // The drawer keeps its labels (composed below the screen while closed).
            assertTrue(compose.onAllNodesWithText(pkg(0), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        }
    }

    /** [expectLabels]: whether labels must show (null: either way, as long as none is clipped). */
    private fun check(expectLabels: Boolean?) = launchHome(homeLabels = true) { vm ->
        val screenHeightPx = app.resources.displayMetrics.heightPixels
        val cell = vm.widgets.measured.value.portrait?.cell ?: error("cell not measured")
        assertEquals((360f - 16f) / 5, cell.widthDp, 0.5f)
        assertTrue("rows of ${cell.heightDp} dp are tall enough for a full icon and label", cell.heightDp < 90f)

        // As Compose converts sizes (non-linear font scaling included).
        val density = Density(app)
        val lineHeightPx = with(density) { IconLabelLineHeight.toPx() }
        val cellHeightPx = cell.heightDp * density.density
        val labels = (0 until ROWS).mapNotNull { row ->
            // Home's, not the closed drawer's (composed below the screen).
            val nodes = compose.onAllNodesWithText(pkg(row), useUnmergedTree = true).fetchSemanticsNodes()
                .filter { it.boundsInRoot.top < screenHeightPx }
            assertTrue("${pkg(row)} has ${nodes.size} labels: ${nodes.map { it.boundsInRoot }}", nodes.size <= 1)
            nodes.firstOrNull()?.let { row to it.boundsInRoot }
        }
        if (expectLabels != null) assertEquals(if (expectLabels) ROWS else 0, labels.size)
        // All or none: the rows are all the same height.
        assertTrue(labels.size == 0 || labels.size == ROWS)

        labels.forEach { (row, label) ->
            // Laid out whole: one full line (allowing for a pixel's rounding). An icon is
            // laid out within its cell, so a label that doesn't fit under its icon is
            // cut short, not drawn over the next row.
            assertTrue("${pkg(row)}'s label is ${label.height} px tall, not $lineHeightPx", label.height >= lineHeightPx - 1f)
        }
        labels.zipWithNext().forEach { (above, below) ->
            // A row apart: each in its own cell.
            assertEquals(cellHeightPx, below.second.top - above.second.top, 1f)
        }
    }

    /** Home on a 5x6 grid with an app in every row of the first column, then [block] with its view model. */
    private fun launchHome(homeLabels: Boolean, block: (LauncherViewModel) -> Unit) {
        val device = FakeDevice(app)
        (0 until ROWS).forEach { device.install(pkg(it)) }
        // An app in every row of the first column.
        device.storeLayout((0 until ROWS).map { placed(StoredItem.App("${pkg(it)}/${pkg(it)}.Main", 0), Home, 0, it) })
        LauncherSettings(app).run {
            setGrid(GridPreset.G5x6)
            setHomeLabels(homeLabels)
        }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: LauncherViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[LauncherViewModel::class.java] }
            compose.waitUntil(LOAD_TIMEOUT_MS) { vm.homeItems.value.size == ROWS }
            compose.waitForIdle()
            assertEquals(GridPreset.G5x6.size, vm.grid.value)
            block(vm)
        }
    }

    private companion object {
        const val ROWS = 6
        const val LOAD_TIMEOUT_MS = 5_000L
    }
}
