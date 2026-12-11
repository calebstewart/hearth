package art.calebstew.launcher

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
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
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * [MainActivity] after repeated start-up crashes: the safe-mode screen, not home. And with
 * fewer crashes than that, home as usual. (The crash history is CrashGuard's own prefs.)
 */
@RunWith(RobolectricTestRunner::class)
class SafeModeStartTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("crash_guard", Context.MODE_PRIVATE)

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    private fun crashTimes(count: Int): String {
        val now = System.currentTimeMillis()
        return (1..count).joinToString(",") { (now - it * 1_000L).toString() }
    }

    private val installed get() = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime

    /** Stores [count] start-up crashes, recorded by [install]; returns their stored form. */
    private fun recordCrashes(count: Int, install: Long = installed): String =
        crashTimes(count).also { prefs.edit().putString("startup_crashes", it).putLong("install", install).commit() }

    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).size
    private fun pills() = compose.onAllNodesWithContentDescription(app.getString(R.string.search_hint))
        .fetchSemanticsNodes(atLeastOneRootRequired = false).size

    private fun texts(view: View): List<String> = when (view) {
        is TextView -> listOf(view.text.toString())
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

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

    @Test
    fun `crashes recorded before an update don't open safe mode`() {
        recordCrashes(3, install = installed - 1)
        prefs.edit().putString("safe_mode_crashes", crashTimes(3)).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitForIdle()
            assertEquals(0, shown(app.getString(R.string.safe_mode_title)))
            assertEquals(1, pills())
            assertFalse("forgotten", prefs.contains("startup_crashes") || prefs.contains("safe_mode_crashes"))
        }
    }

    @Test
    fun `crashes recorded before the install was stored don't open safe mode`() {
        recordCrashes(3)
        prefs.edit().remove("install").commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitForIdle()
            assertEquals(1, pills())
        }
    }

    @Test
    fun `try again opens home once`() {
        val history = recordCrashes(3)
        prefs.edit().putString("try_once_for", history).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitForIdle()
            assertEquals(1, pills())
            assertNull("used up", prefs.getString("try_once_for", null))
        }
    }

    @Test
    fun `the crash history is kept through the whole start-up window, then cleared`() {
        recordCrashes(2)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitForIdle()
            // A crash at 40 s must still add to these two (it used to find them cleared at 30 s).
            ShadowLooper.idleMainLooper(40, TimeUnit.SECONDS)
            assertTrue(prefs.contains("startup_crashes"))
            ShadowLooper.idleMainLooper(25, TimeUnit.SECONDS)
            assertFalse("healthy", prefs.contains("startup_crashes"))
        }
    }

    @Test
    fun `safe mode that keeps crashing falls back to plain views`() {
        recordCrashes(3)
        prefs.edit().putString("safe_mode_crashes", crashTimes(3)).commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val shownTexts = texts(activity.findViewById(android.R.id.content))
                assertTrue(shownTexts.toString(), app.getString(R.string.safe_mode_fallback_explanation) in shownTexts)
                assertTrue(app.getString(R.string.safe_mode_choose_home) in shownTexts)
            }
        }
    }
}
