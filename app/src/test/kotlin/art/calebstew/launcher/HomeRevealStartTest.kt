package art.calebstew.launcher

import android.provider.Settings
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * [MainActivity] reveals home ([art.calebstew.launcher.ui.HomeReveal]) when it comes back
 * after another app (stopped, then started), not when it first starts, is only paused, or is
 * recreated, and not with animations off (#121).
 */
@RunWith(RobolectricTestRunner::class)
class HomeRevealStartTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    @After
    fun tearDown() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    private fun ActivityScenario<MainActivity>.reveals(): Int {
        compose.waitForIdle()
        var started = -1
        onActivity { started = it.reveal.started }
        return started
    }

    private fun ActivityScenario<MainActivity>.progress(): Float {
        compose.waitForIdle()
        var progress = -1f
        onActivity { progress = it.reveal.progress }
        return progress
    }

    /** Another app opened over home, then closed. */
    private fun ActivityScenario<MainActivity>.leaveAndReturn() {
        moveToState(Lifecycle.State.CREATED)
        moveToState(Lifecycle.State.RESUMED)
    }

    @Test
    fun revealsOnlyWhenComingBack() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals("on first start", 0, scenario.reveals())
            assertEquals(1f, scenario.progress())

            scenario.leaveAndReturn()
            assertEquals("after another app", 1, scenario.reveals())
            // Played through to full size.
            assertEquals(1f, scenario.progress())

            // Only paused (something translucent on top): home never stopped.
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            assertEquals("after a pause", 1, scenario.reveals())

            scenario.leaveAndReturn()
            assertEquals(2, scenario.reveals())

            scenario.recreate()
            assertEquals("after recreation", 0, scenario.reveals())
        }
    }

    @Test
    fun notWithAnimationsOff() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.leaveAndReturn()
            assertEquals(0, scenario.reveals())
            assertEquals(1f, scenario.progress())
        }
    }
}
