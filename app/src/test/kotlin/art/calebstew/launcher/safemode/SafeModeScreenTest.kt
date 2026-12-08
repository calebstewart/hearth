package art.calebstew.launcher.safemode

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Safe mode's reset and restore, through the screen, on the stored layout text. */
@RunWith(RobolectricTestRunner::class)
class SafeModeScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val dockLine = """{"container":"Dock","page":0,"x":0,"y":0,"item":{"kind":"app","component":"a/.A","user":0}}"""
    private val homeLine = """{"container":"Home","page":0,"x":1,"y":1,"item":{"kind":"app","component":"b/.B","user":0}}"""

    @Test
    fun `reset home pages backs up, keeps the dock, and restore brings it back`() {
        val prefs = rule.activity.getSharedPreferences(SafeModeLayout.PREFS, Context.MODE_PRIVATE)
        val original = "$homeLine\n$dockLine"
        prefs.edit().putString(SafeModeLayout.KEY_LAYOUT, original).commit()
        rule.setContent { SafeModeScreen(rule.activity) }

        rule.onNodeWithText("Reset home pages").performScrollTo().performClick()
        rule.onNodeWithText("Reset").performClick()
        rule.waitForIdle()
        assertEquals(dockLine, prefs.getString(SafeModeLayout.KEY_LAYOUT, null))
        assertEquals(original, prefs.getString(SafeModeLayout.KEY_BACKUP, null))

        rule.onNodeWithText("Restore previous layout").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(original, prefs.getString(SafeModeLayout.KEY_LAYOUT, null))
    }

    @Test
    fun `a second reset keeps the full layout in the backup`() {
        val prefs = rule.activity.getSharedPreferences(SafeModeLayout.PREFS, Context.MODE_PRIVATE)
        val original = "$homeLine\n$dockLine"
        prefs.edit().putString(SafeModeLayout.KEY_LAYOUT, original).commit()
        rule.setContent { SafeModeScreen(rule.activity) }

        rule.onNodeWithText("Reset home pages").performScrollTo().performClick()
        rule.onNodeWithText("Reset").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Reset home layout").performScrollTo().performClick()
        rule.onNodeWithText("Reset").performClick()
        rule.waitForIdle()
        assertEquals("", prefs.getString(SafeModeLayout.KEY_LAYOUT, null))
        assertEquals(original, prefs.getString(SafeModeLayout.KEY_BACKUP, null))
    }

    @Test
    fun `reset home layout clears everything`() {
        val prefs = rule.activity.getSharedPreferences(SafeModeLayout.PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(SafeModeLayout.KEY_LAYOUT, "$homeLine\n$dockLine").commit()
        rule.setContent { SafeModeScreen(rule.activity) }

        rule.onNodeWithText("Reset home layout").performScrollTo().performClick()
        rule.onNodeWithText("Reset").performClick()
        rule.waitForIdle()
        assertEquals("", prefs.getString(SafeModeLayout.KEY_LAYOUT, null))
    }
}
