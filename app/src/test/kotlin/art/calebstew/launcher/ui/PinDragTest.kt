package art.calebstew.launcher.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.Intent
import android.view.DragEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import art.calebstew.launcher.CalendarPermissionShadow
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.FakeDevice.Companion.placed
import art.calebstew.launcher.LauncherAppsShadow
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.MainActivity
import art.calebstew.launcher.UserManagerShadow
import art.calebstew.launcher.data.Container.Home
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.ShortcutKey
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.data.WorkspaceItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * A shortcut dragged from the pin sheet onto home (#124), on the real home screen
 * ([MainActivity], as in HomeSmokeTest). The sheet's side (View.startDragAndDrop from its
 * own window) needs the system's drag and drop, which Robolectric doesn't have; home's side
 * gets the drag's events as the system delivers them to its window.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class PinDragTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun pkg(name: String) = "com.example.$name"
    private fun stored(name: String) = StoredItem.App("com.example.$name/com.example.$name.Main", 0)

    private lateinit var device: FakeDevice
    private var accepts = 0
    private val item get() = WorkspaceItem.Shortcut(ShortcutKey(pkg("browser"), SHORTCUT_ID, device.me))

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    /** Home has the clock in its first cell and the camera in its third; the browser asks to pin a shortcut. */
    private fun launch(test: (ActivityScenario<MainActivity>) -> Unit) {
        device = FakeDevice(app)
        listOf("clock", "camera", "browser").forEach { device.install(pkg(it)) }
        device.storeLayout(listOf(placed(stored("clock"), Home, 0, 0), placed(stored("camera"), Home, 2, 0)))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: LauncherViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[LauncherViewModel::class.java] }
            compose.waitUntil(LOAD_TIMEOUT_MS) { vm.homeItems.value.size == 2 }
            compose.waitForIdle()
            test(scenario)
        }
    }

    /** What the sheet does as the drag starts: the request, accepted by "the system" pinning the shortcut. */
    private fun beginPinDrag(): PinDrag = PinDrags.begin(item, icon = null) {
        accepts++
        device.pinShortcut(pkg("browser"), SHORTCUT_ID, "Example")
        true
    }

    /** The empty cell between the clock's and the camera's, in window coordinates. */
    private fun secondCell(): Offset {
        fun centre(label: String) = compose.onNode(hasContentDescription(label) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
            .fetchSemanticsNode().boundsInWindow.center
        val a = centre(pkg("clock"))
        val b = centre(pkg("camera"))
        return Offset((a.x + b.x) / 2, (a.y + b.y) / 2)
    }

    private fun shortcutsPlaced(): List<ItemPos> =
        LauncherPrefs.get(app).workspace.value.items.filter { it.key == item }.map { it.pos }

    @Test
    fun `dropped on a home cell, it's accepted once and placed there`() = launch { scenario ->
        val drag = beginPinDrag()
        val at = secondCell()
        send(scenario, DragEvent.ACTION_DRAG_STARTED, drag, Offset(at.x, at.y + 300f))
        send(scenario, DragEvent.ACTION_DRAG_LOCATION, drag, Offset(at.x, at.y + 300f))
        send(scenario, DragEvent.ACTION_DRAG_LOCATION, drag, at)
        assertEquals(0, accepts)
        send(scenario, DragEvent.ACTION_DROP, drag, at)
        send(scenario, DragEvent.ACTION_DRAG_ENDED, drag, at)

        assertEquals(1, accepts)
        assertEquals(listOf(ItemPos(Home, 1, 0, 0)), shortcutsPlaced())
        // Over: a late event for it is nobody's.
        assertNull(PinDrags.find(PinDrags.clipData(drag).description))
    }

    @Test
    fun `a drag that ends without a drop accepts nothing`() = launch { scenario ->
        val drag = beginPinDrag()
        val at = secondCell()
        send(scenario, DragEvent.ACTION_DRAG_STARTED, drag, at)
        send(scenario, DragEvent.ACTION_DRAG_LOCATION, drag, at)
        send(scenario, DragEvent.ACTION_DRAG_ENDED, drag, at)

        assertEquals(0, accepts)
        assertTrue(shortcutsPlaced().isEmpty())
        assertNull(PinDrags.find(PinDrags.clipData(drag).description))
    }

    @Test
    fun `bringing home forward for it doesn't count as Home pressed, which would cancel it`() = launch { scenario ->
        val drag = beginPinDrag()
        val at = secondCell()
        send(scenario, DragEvent.ACTION_DRAG_STARTED, drag, at)
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).putExtra(MainActivity.EXTRA_PIN_DRAG, true)
        scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, home) }
        compose.waitForIdle()
        send(scenario, DragEvent.ACTION_DRAG_LOCATION, drag, at)
        send(scenario, DragEvent.ACTION_DROP, drag, at)
        send(scenario, DragEvent.ACTION_DRAG_ENDED, drag, at)

        assertEquals(1, accepts)
        assertEquals(listOf(ItemPos(Home, 1, 0, 0)), shortcutsPlaced())
    }

    @Test
    fun `the extra on a home intent counts only while a pin drag is starting`() = launch { scenario ->
        val drag = beginPinDrag()
        val at = secondCell()
        send(scenario, DragEvent.ACTION_DRAG_STARTED, drag, at)
        // Long after the sheet's own intent could come: this one is anyone's, and Home
        // pressed, which cancels the drag.
        ShadowSystemClock.advanceBy(Duration.ofMillis(PinDrags.START_WINDOW_MS + 1))
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).putExtra(MainActivity.EXTRA_PIN_DRAG, true)
        scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, home) }
        compose.waitForIdle()
        send(scenario, DragEvent.ACTION_DRAG_LOCATION, drag, at)
        send(scenario, DragEvent.ACTION_DROP, drag, at)
        send(scenario, DragEvent.ACTION_DRAG_ENDED, drag, at)

        assertEquals(0, accepts)
        assertTrue(shortcutsPlaced().isEmpty())
    }

    @Test
    fun `a pin drag that didn't reach home in time can't be taken up later`() {
        val drag = PinDrags.begin(WorkspaceItem.Shortcut(ShortcutKey("p", "s", android.os.Process.myUserHandle())), null) { true }
        val description = PinDrags.clipData(drag).description
        assertEquals(drag, PinDrags.find(description))
        ShadowSystemClock.advanceBy(Duration.ofMillis(PinDrags.START_WINDOW_MS + 1))
        assertNull(PinDrags.find(description))
        PinDrags.end(drag)
    }

    @Test
    fun `another app's drag is ignored`() = launch { scenario ->
        val drag = beginPinDrag()
        val at = secondCell()
        val other = ClipData(ClipDescription(drag.id.toString(), arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN)), ClipData.Item("hi"))
        listOf(DragEvent.ACTION_DRAG_STARTED, DragEvent.ACTION_DRAG_LOCATION, DragEvent.ACTION_DROP, DragEvent.ACTION_DRAG_ENDED).forEach {
            send(scenario, it, other, at)
        }
        assertEquals(0, accepts)
        assertTrue(shortcutsPlaced().isEmpty())
    }

    @Test
    fun `a request is accepted at most once`() {
        var calls = 0
        val drag = PinDrag(1, WorkspaceItem.Shortcut(ShortcutKey("p", "s", android.os.Process.myUserHandle())), null) { calls++; true }
        assertTrue(drag.accept())
        assertTrue(drag.accept())
        assertEquals(1, calls)
        val failing = PinDrag(2, drag.item, null) { error("binder died") }
        assertFalse(failing.accept())
    }

    private fun send(scenario: ActivityScenario<MainActivity>, action: Int, drag: PinDrag, at: Offset) =
        send(scenario, action, PinDrags.clipData(drag), at)

    /** A drag event delivered to home's window, as the system does. */
    private fun send(scenario: ActivityScenario<MainActivity>, action: Int, data: ClipData, at: Offset) {
        scenario.onActivity { it.window.decorView.dispatchDragEvent(dragEvent(action, at, data)) }
        compose.waitForIdle()
    }

    /** DragEvent.obtain is hidden: (action, x, y, offsetX, offsetY, flags, localState, description, data, surface, permissions, result). */
    private fun dragEvent(action: Int, at: Offset, data: ClipData): DragEvent {
        val obtain = DragEvent::class.java.methods.single { it.name == "obtain" && it.parameterCount == 12 }
        return obtain.invoke(
            null, action, at.x, at.y, 0f, 0f, 0, null, data.description,
            if (action == DragEvent.ACTION_DROP) data else null, null, null, action == DragEvent.ACTION_DROP,
        ) as DragEvent
    }

    private companion object {
        const val SHORTCUT_ID = "example"
        const val LOAD_TIMEOUT_MS = 5_000L
    }
}
