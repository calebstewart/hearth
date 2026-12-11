package art.calebstew.launcher.ui

import android.content.pm.ApplicationInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.swipe
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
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
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.data.WorkspaceItem
import art.calebstew.launcher.data.isNeighbour
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The open folder's panel (#81) on the real home screen ([MainActivity], its view model and
 * stored layout, as in HomeSmokeTest): opening and closing it, renaming, reordering by
 * touch and with a screen reader's actions, moving items out, paging a big folder; and the
 * screen reader's way to make folders from home.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class FolderPanelUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun string(id: Int) = app.getString(id)
    private fun pkg(name: String) = "com.example.$name"
    private fun stored(name: String) = StoredItem.App("com.example.$name/com.example.$name.Main", 0)

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    /**
     * Page 0: the folder "Office" (docs, sheets, notes) at (0,0), a big folder at (3,0), and
     * apps at (1,1), (2,1) (both games), (1,2) and (0,2); the dock has one app.
     */
    private fun launch(bigSize: Int = BIG, test: (ActivityScenario<MainActivity>, LauncherViewModel) -> Unit) {
        val device = FakeDevice(app)
        val big = (1..bigSize).map { "app%02d".format(it) }
        (listOf("docs", "sheets", "notes", "maps", "files", "camera") + big).forEach { device.install(pkg(it)) }
        listOf("chess", "puzzle").forEach { device.install(pkg(it), category = ApplicationInfo.CATEGORY_GAME) }
        device.storeLayout(
            listOf(
                placed(StoredItem.Folder(1, OFFICE, listOf(stored("docs"), stored("sheets"), stored("notes"))), Home, 0, 0),
                placed(StoredItem.Folder(2, "", big.map(::stored)), Home, 3, 0),
                placed(stored("chess"), Home, 1, 1),
                placed(stored("puzzle"), Home, 2, 1),
                placed(stored("camera"), Home, 1, 2),
                placed(stored("maps"), Home, 0, 2),
                placed(stored("files"), Dock, 0),
            ),
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: LauncherViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[LauncherViewModel::class.java] }
            compose.waitUntil(LOAD_TIMEOUT_MS) { vm.homeItems.value.size == 6 }
            compose.waitForIdle()
            test(scenario, vm)
        }
    }

    @Test
    fun `open, rename, reorder and move out`() = launch { _, vm ->
        // Where home's cells are, for the drag out (home is hidden from accessibility while
        // the folder is open).
        val camera = bounds(pkg("camera"))
        val chess = bounds(pkg("chess"))
        open(OFFICE, 3)
        assertShown(pkg("docs"))

        // Renamed: saved with the keyboard's Done.
        compose.onNode(hasSetTextAction() and hasContentDescription(string(R.string.folder_name))).run {
            performTextReplacement("Work")
            performImeAction()
        }
        compose.waitForIdle()
        assertEquals("Work", folder(vm, 1)?.name)

        // A screen reader's actions: the moves, then its menu's (Remove, App info, ...), each once.
        val labels = actionLabels(pkg("docs"))
        assertEquals(listOf(string(R.string.move_later), string(R.string.move_to_home_screen), string(R.string.remove)), labels.take(3))
        assertEquals(labels.distinct(), labels)

        // Reordered with a screen reader's action.
        item(pkg("docs")).customAction(string(R.string.move_later))
        assertEquals(listOf("sheets", "docs", "notes"), names(vm, 1))
        item(pkg("docs")).customAction(string(R.string.move_earlier))
        assertEquals(listOf("docs", "sheets", "notes"), names(vm, 1))

        // Reordered by touch: notes (second row) held, dragged up onto the first cell.
        val notes = bounds(pkg("notes"))
        val docs = bounds(pkg("docs"))
        item(pkg("notes")).performTouchInput {
            down(center)
            advanceEventTime(LONG_PRESS_MS)
            dragTo(center + (docs.center - notes.center))
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("notes", "docs", "sheets"), names(vm, 1))

        // Moved out with a screen reader's action: to the free cell nearest the folder.
        item(pkg("sheets")).customAction(string(R.string.move_to_home_screen))
        assertEquals(listOf("notes", "docs"), names(vm, 1))
        val sheets = posOf(vm, "sheets")
        assertNotNull(sheets)
        sheets!!
        assertTrue("sheets went to $sheets", isNeighbour(ItemPos(Home, 0, 0, 0), sheets))

        // Dragged out by touch, onto an empty home cell (two rows below camera): the panel
        // steps aside, and the folder, left with one item, becomes that item.
        val target = camera.center + (camera.center - chess.center) * 2f
        val from = bounds(pkg("docs"))
        item(pkg("docs")).performTouchInput {
            down(center)
            advanceEventTime(LONG_PRESS_MS)
            dragTo(target - from.topLeft)
            up()
        }
        compose.waitForIdle()
        assertEquals(ItemPos(Home, 1, 4, 0), posOf(vm, "docs"))
        assertNull(folder(vm, 1))
        assertEquals(ItemPos(Home, 0, 0, 0), posOf(vm, "notes"))
        assertEquals(0, count(compose.onAllNodes(hasContentDescription(string(R.string.folder_name)))))
    }

    @Test
    fun `back closes it`() = launch { scenario, _ ->
        open(OFFICE, 3)
        assertShown(pkg("sheets"))
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertGone(pkg("sheets"))
    }

    @Test
    fun `a big folder has pages`() = launch { _, _ ->
        open(string(R.string.folder_default_name), BIG)
        compose.onNodeWithContentDescription(app.getString(R.string.folder_page, 1, 2)).assertExists()
        compose.onNodeWithText(pkg("app01")).assertIsDisplayed()
        compose.onNodeWithText(pkg("app17")).assertIsNotDisplayed()
        compose.onNodeWithText(pkg("app01")).performTouchInput { swipe(center, Offset(center.x - width * 3f, center.y), 300) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription(app.getString(R.string.folder_page, 2, 2)).assertExists()
        compose.onNodeWithText(pkg("app17")).assertIsDisplayed()
    }

    @Test
    fun `a screen reader makes folders from home`() = launch { _, vm ->
        // Chess and the game next to it: a new folder named after their category.
        item(pkg("chess")).customAction(string(R.string.create_folder_with))
        compose.onNodeWithText(string(R.string.create_folder_with_title)).assertExists()
        compose.onNode(hasText(pkg("puzzle")) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        val games = vm.prefs.workspace.value.items.single { it.pos == ItemPos(Home, 2, 1, 0) }.key as WorkspaceItem.Folder
        assertEquals(listOf("puzzle", "chess"), games.children.map(::nameOf))
        assertEquals(ApplicationInfo.getCategoryTitle(app, ApplicationInfo.CATEGORY_GAME)?.toString().orEmpty(), games.name)

        // Camera added to a folder of its page: Office (the dock has none). Its actions are
        // the folder ones, then its menu's, each once.
        val labels = actionLabels(pkg("camera"))
        assertEquals(string(R.string.add_to_folder), labels.first())
        assertTrue(string(R.string.app_info) in labels)
        assertEquals(labels.distinct(), labels)
        item(pkg("camera")).customAction(string(R.string.add_to_folder))
        compose.onNode(hasText(OFFICE) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertEquals(listOf("docs", "sheets", "notes", "camera"), names(vm, 1))
        assertNull(posOf(vm, "camera"))
    }

    @Test
    fun `a drop inside the panel over the hidden top targets reorders`() = launch { _, vm ->
        // The top targets (Remove, App info, Uninstall) show above home's grid while
        // dragging; Office's panel, opened from the grid's top row, covers them (#102).
        val gridTop = compose.onNodeWithContentDescription(folderDescription(OFFICE, 3)).fetchSemanticsNode().boundsInRoot.top
        open(OFFICE, 3)
        val card = panelBounds()
        // Over the first target, Remove (App info or Uninstall would leave the folder as it is).
        val to = Offset(card.left + card.width * 0.1f, card.top + 4f)
        assertTrue("the panel's top ($to) isn't over the top targets (above $gridTop)", to.y < gridTop - 20f)
        val from = bounds(pkg("notes")).center
        compose.onRoot().performTouchInput {
            down(from)
            advanceEventTime(LONG_PRESS_MS)
            dragTo(from + Offset(0f, -80f))
        }
        // A frame with the drag started, for the top targets to show (and have bounds):
        // without one, the whole gesture runs before they're composed and can't be hit.
        compose.waitForIdle()
        compose.onRoot().performTouchInput {
            dragTo(to)
            up()
        }
        compose.waitForIdle()
        // Still in the folder (not removed), moved to its first row.
        assertEquals(3, names(vm, 1).size)
        assertTrue(names(vm, 1).indexOf("notes") < 2)
    }

    @Test
    fun `dragged out of the panel, an item can still be dropped on Remove`() = launch { _, vm ->
        open(OFFICE, 3)
        val card = panelBounds()
        // The same spot as above (Remove, under the panel), reached after leaving the panel:
        // the panel hides and stops taking drops, so Remove gets it.
        val remove = Offset(card.left + card.width * 0.1f, card.top + 4f)
        val outside = Offset(card.center.x, card.bottom + 60f)
        val from = bounds(pkg("notes")).center
        compose.onRoot().performTouchInput {
            down(from)
            advanceEventTime(LONG_PRESS_MS)
            dragTo(outside)
        }
        // A frame out there, for the panel to see the drag has left it.
        compose.waitForIdle()
        compose.onRoot().performTouchInput {
            dragTo(remove)
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("docs", "sheets"), names(vm, 1))
        assertNull(posOf(vm, "notes"))
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xxhdpi")
    fun `a drop in a landscape folder's wider grid lands where it's dropped`() = launch { _, vm ->
        open(string(R.string.folder_default_name), BIG)
        // Pages of 8 columns by 2 rows here: app10 is in the second row, second column.
        val to = bounds(pkg("app10")).center
        val from = bounds(pkg("app01"))
        item(pkg("app01")).performTouchInput {
            down(center)
            advanceEventTime(LONG_PRESS_MS)
            dragTo(to - from.topLeft)
            up()
        }
        compose.waitForIdle()
        assertEquals(9, names(vm, 2).indexOf("app01"))
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun `a narrow screen shows a full folder in the panel`() = launch(bigSize = 12) { _, _ ->
        assertAllInPanel(12)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xxxhdpi", fontScale = 1.3f)
    fun `large display and font sizes show a full folder in the panel`() = launch(bigSize = 12) { _, _ ->
        assertAllInPanel(12)
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xxhdpi")
    fun `landscape shows a full folder in the panel`() = launch(bigSize = 12) { _, _ ->
        assertAllInPanel(12)
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xxhdpi")
    fun `landscape shows a big folder in the panel`() = launch { _, _ ->
        assertAllInPanel(BIG)
    }

    // Helpers

    private fun folderDescription(name: String, items: Int) =
        app.resources.getQuantityString(R.plurals.folder_description, items, name, items)

    /** The open panel's bounds (its card). */
    private fun panelBounds(): Rect =
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNode().boundsInRoot

    /**
     * Opens the unnamed folder of [items] apps and turns its pages: every item shows on one,
     * and whatever shows of an item is all of it, inside the panel (not cut off by its edge).
     */
    private fun assertAllInPanel(items: Int) {
        open(string(R.string.folder_default_name), items)
        val names = (1..items).map { pkg("app%02d".format(it)) }
        val seen = mutableSetOf<String>()
        repeat(items) {
            val card = panelBounds()
            // Mostly on the panel: on this page (the next starts at the grid's edge, in the panel's padding).
            val shown = names.filter { card.contains(fullBounds(it).center) }
            assertTrue("nothing shows in the panel at $card", shown.isNotEmpty())
            shown.forEach { name ->
                val b = fullBounds(name)
                val inside = b.left >= card.left - 1f && b.right <= card.right + 1f && b.top >= card.top - 1f && b.bottom <= card.bottom + 1f
                assertTrue("$name at $b is cut off by the panel at $card", inside)
                item(name).assertIsDisplayed()
            }
            seen += shown
            if (seen.size == items) return
            item(shown.first()).performTouchInput { swipe(center, Offset(center.x - card.width, center.y), 300) }
            compose.waitForIdle()
        }
        assertEquals(names.toSet(), seen)
    }

    private fun open(name: String, items: Int) {
        val description = app.resources.getQuantityString(R.plurals.folder_description, items, name, items)
        compose.onNodeWithContentDescription(description).performClick()
        compose.waitForIdle()
    }

    /** An icon's node (its icon and label merged, with its actions). */
    private fun item(label: String): SemanticsNodeInteraction =
        compose.onNode(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))

    private fun bounds(label: String): Rect = item(label).fetchSemanticsNode().boundsInRoot

    /** An icon's bounds, not clipped by the panel (as [bounds] are). */
    private fun fullBounds(label: String): Rect = item(label).fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }

    private fun actionLabels(label: String): List<String> =
        item(label).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }

    private fun SemanticsNodeInteraction.customAction(label: String) {
        val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        compose.runOnIdle { action.action() }
        compose.waitForIdle()
    }

    private fun androidx.compose.ui.test.TouchInjectionScope.dragTo(to: Offset) {
        val from = currentPosition() ?: center
        val steps = 20
        for (i in 1..steps) {
            moveTo(from + (to - from) * (i / steps.toFloat()))
            advanceEventTime(STEP_MS)
        }
        // Held there long enough for the drop target to settle.
        advanceEventTime(STEP_MS * 5)
        moveTo(to)
    }

    private fun folder(vm: LauncherViewModel, id: Long): WorkspaceItem.Folder? =
        vm.prefs.workspace.value.items.firstNotNullOfOrNull { (it.key as? WorkspaceItem.Folder)?.takeIf { f -> f.id == id } }

    private fun names(vm: LauncherViewModel, id: Long): List<String> = folder(vm, id)?.children?.map(::nameOf).orEmpty()

    private fun nameOf(item: WorkspaceItem): String = (item as WorkspaceItem.App).packageName.removePrefix("com.example.")

    private fun posOf(vm: LauncherViewModel, name: String): ItemPos? =
        vm.prefs.workspace.value.items.firstOrNull { (it.key as? WorkspaceItem.App)?.packageName == pkg(name) }?.pos

    private fun count(nodes: SemanticsNodeInteractionCollection) = nodes.fetchSemanticsNodes(atLeastOneRootRequired = false).size
    private fun assertShown(text: String) = assertTrue("$text isn't shown", count(compose.onAllNodesWithText(text)) > 0)
    private fun assertGone(text: String) = assertTrue("$text is shown", count(compose.onAllNodesWithText(text)) == 0)

    private companion object {
        const val OFFICE = "Office"
        const val BIG = 18
        const val LOAD_TIMEOUT_MS = 5_000L
        const val LONG_PRESS_MS = 1_000L
        const val STEP_MS = 16L
    }
}
