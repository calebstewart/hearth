package art.calebstew.launcher

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * [MainActivity] after repeated start-up crashes: the safe-mode screen, not home. And with
 * fewer crashes than that, home as usual. (The crash history is CrashGuard's own prefs.)
 */
@RunWith(RobolectricTestRunner::class)
class SafeModeStartTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    private fun recordCrashes(count: Int) {
        val now = System.currentTimeMillis()
        app.getSharedPreferences("crash_guard", Context.MODE_PRIVATE).edit()
            .putString("startup_crashes", (1..count).joinToString(",") { (now - it * 1_000L).toString() })
            .commit()
    }

    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).size
    private fun pills() = compose.onAllNodesWithContentDescription(app.getString(R.string.search_hint))
        .fetchSemanticsNodes(atLeastOneRootRequired = false).size

    @Test
    fun `three start-up crashes open safe mode`() {
        recordCrashes(3)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitForIdle()
            assertEquals(1, shown(app.getString(R.string.safe_mode_title)))
            assertEquals(0, pills())
        }
    }

    @Test
    fun `two start-up crashes still open home`() {
        recordCrashes(2)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitForIdle()
            assertEquals(0, shown(app.getString(R.string.safe_mode_title)))
            assertEquals(1, pills())
        }
    }
}
