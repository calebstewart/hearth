package art.calebstew.launcher

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import art.calebstew.launcher.data.LauncherSettings
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Search takes focus (and the keyboard) when the drawer opens from a tap on the search pill,
 * and when it's swiped open with *Show keyboard when opening the drawer* on (the default, #123):
 * then once the drawer has settled open, not while the finger is still on it, and not when the
 * swipe goes back closed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class])
class DrawerKeyboardTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        FakeDevice.resetSingletons()
        val device = FakeDevice(app)
        listOf("camera", "clock", "maps").forEach { device.install("com.example.$it") }
    }

    /** Starts home with the setting [keyboardOnSwipe], or as stored by default if null. */
    private fun launch(keyboardOnSwipe: Boolean?, block: () -> Unit) {
        keyboardOnSwipe?.let { LauncherSettings(app).setKeyboardOnSwipe(it) }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitForIdle()
            block()
        }
    }

    private fun focused() = compose.onAllNodes(hasSetTextAction() and isFocused())
        .fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1

    private fun drawerShowing() = compose.onAllNodes(drawerPane)
        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private val drawerPane = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, app.getString(R.string.drawer_pane_title))

    /** A finger down low on home, moved up by [fraction] of the screen over [millis], still down. */
    private fun TouchInjectionScope.dragUp(fraction: Float, millis: Long) {
        val start = Offset(centerX, height * 0.8f)
        down(start)
        val steps = 20
        repeat(steps) {
            advanceEventTime(millis / steps)
            moveBy(Offset(0f, -height * fraction / steps))
        }
    }

    private fun swipeOpen(checkMidDrag: () -> Unit = {}) {
        compose.onNode(isRoot()).performTouchInput { dragUp(0.6f, 300) }
        compose.waitForIdle()
        checkMidDrag()
        compose.onNode(isRoot()).performTouchInput { up() }
        compose.waitForIdle()
    }

    @Test
    fun swipeFocusesOnceSettledWithTheSettingOn() = launch(keyboardOnSwipe = true) {
        swipeOpen(checkMidDrag = {
            assertEquals("drawer following the finger", true, drawerShowing())
            assertEquals("focused mid-drag", false, focused())
        })
        assertEquals("drawer open", true, drawerShowing())
        assertEquals("focused once open", true, focused())
    }

    @Test
    fun swipeFocusesByDefault() = launch(keyboardOnSwipe = null) {
        swipeOpen()
        assertEquals("drawer open", true, drawerShowing())
        assertEquals("focused once open", true, focused())
    }

    @Test
    fun swipeLeavesSearchAloneWithTheSettingOff()= launch(keyboardOnSwipe = false) {
        swipeOpen()
        assertEquals("drawer open", true, drawerShowing())
        assertEquals(false, focused())
    }

    @Test
    fun cancelledSwipeDoesNotFocus() = launch(keyboardOnSwipe = true) {
        // A short, slow drag let go: not far enough or fast enough to open.
        compose.onNode(isRoot()).performTouchInput { dragUp(0.1f, 2_000) }
        compose.waitForIdle()
        assertEquals("drawer following the finger", true, drawerShowing())
        compose.onNode(isRoot()).performTouchInput { up() }
        compose.waitForIdle()
        assertEquals("drawer open", false, drawerShowing())
        assertEquals(false, focused())
    }

    @Test
    fun tapFocusesEitherWay() = launch(keyboardOnSwipe = false) {
        compose.onNode(hasContentDescription(app.getString(R.string.search_hint))).performClick()
        compose.waitForIdle()
        assertEquals("drawer open", true, drawerShowing())
        assertEquals(true, focused())
    }
}
