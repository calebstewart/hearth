package art.calebstew.launcher.system

import android.content.Intent
import art.calebstew.launcher.GlanceSettingsActivity
import art.calebstew.launcher.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Each settings page opened from home starts its (shared) task afresh on that page, rather
 * than bringing it forward on whichever page was open there last (#145).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsPagesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val actions = SystemActions(app)

    @Before
    fun setUp() {
        shadowOf(app).clearNextStartedActivities()
    }

    private fun started(): Intent = shadowOf(app).nextStartedActivity

    private fun assertFresh(page: Class<*>, intent: Intent) {
        assertEquals(page.name, intent.component?.className)
        assertEquals(TASK_FLAGS, intent.flags and TASK_FLAGS)
    }

    @Test
    fun `Home settings starts its task afresh on Home settings`() {
        actions.openLauncherSettings()
        assertFresh(SettingsActivity::class.java, started())
    }

    @Test
    fun `Customise At a Glance starts the task afresh on At a Glance's page`() {
        actions.openGlanceSettings()
        assertFresh(GlanceSettingsActivity::class.java, started())
    }

    @Test
    fun `one after the other, each opens its own page`() {
        actions.openLauncherSettings()
        actions.openGlanceSettings()
        actions.openLauncherSettings()
        assertFresh(SettingsActivity::class.java, started())
        assertFresh(GlanceSettingsActivity::class.java, started())
        assertFresh(SettingsActivity::class.java, started())
    }

    private companion object {
        const val TASK_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
    }
}
