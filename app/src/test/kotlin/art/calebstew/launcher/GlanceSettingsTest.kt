package art.calebstew.launcher

import android.content.Context
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.edit
import art.calebstew.launcher.data.glance.GlanceItem
import art.calebstew.launcher.data.glance.GlanceSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import android.os.Looper

/** At a Glance's on/off and item settings (#117): storage, defaults, and its settings page. */
@RunWith(RobolectricTestRunner::class)
class GlanceSettingsTest {
    @get:Rule val rule = createAndroidComposeRule<GlanceSettingsActivity>()

    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(GlanceSettings.PREFS, Context.MODE_PRIVATE)

    @Test
    fun `everything is on by default, and switches apply live`() {
        val glance = GlanceSettings(app)
        assertTrue(glance.enabled.value)
        assertEquals(GlanceItem.entries.toSet(), glance.items.value)

        glance.setItem(GlanceItem.Weather, false)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(GlanceItem.entries.toSet() - GlanceItem.Weather, glance.items.value)
        assertEquals(GlanceItem.entries.toSet() - GlanceItem.Weather, runBlocking { glance.shownItems.first() })

        glance.setEnabled(false)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(glance.enabled.value)
        // The items keep their switches, but nothing is shown.
        assertEquals(GlanceItem.entries.toSet() - GlanceItem.Weather, glance.items.value)
        assertEquals(emptySet<GlanceItem>(), runBlocking { glance.shownItems.first() })
    }

    @Test
    fun `a stored value of the wrong type reads as the default`() {
        prefs.edit(commit = true) {
            putString("enabled", "false")
            putInt("show_weather", 0)
            putBoolean("show_timer", false)
        }
        val glance = GlanceSettings(app)
        assertTrue(glance.enabled.value)
        assertEquals(GlanceItem.entries.toSet() - GlanceItem.Timer, glance.items.value)
        // The new keys travel with export and import, as booleans.
        assertEquals(Boolean::class, GlanceSettings.USER_KEYS["enabled"])
        GlanceItem.entries.forEach { assertEquals(Boolean::class, GlanceSettings.USER_KEYS[it.key]) }
    }

    @Test
    fun `the page switches items, and greys them out while At a Glance is off`() {
        val glance = GlanceSettings(app)
        scrollTo(R.string.settings_glance_dnd)
        rule.onNodeWithText(app.getString(R.string.settings_glance_dnd)).performClick()
        rule.waitForIdle()
        assertFalse(GlanceItem.DoNotDisturb in glance.items.value)
        // The weather's own settings sit under its switch while it's on.
        scrollTo(R.string.settings_weather_location)
        assertTrue(rule.onAllNodesWithText(app.getString(R.string.settings_weather_location)).fetchSemanticsNodes().isNotEmpty())

        scrollTo(R.string.settings_glance_show)
        rule.onNodeWithText(app.getString(R.string.settings_glance_show)).performClick()
        rule.waitForIdle()
        assertFalse(glance.enabled.value)
        scrollTo(R.string.settings_glance_weather)
        rule.onNodeWithText(app.getString(R.string.settings_glance_weather)).assertIsNotEnabled()
        assertTrue(rule.onAllNodesWithText(app.getString(R.string.settings_weather_location)).fetchSemanticsNodes().isEmpty())
    }

    // The page is a lazy list: an item off screen isn't composed until it's scrolled to.
    private fun scrollTo(label: Int) {
        rule.onNode(hasScrollAction()).performScrollToNode(hasText(app.getString(label)))
    }
}
