package art.calebstew.launcher.ui

import android.content.Intent
import android.os.BatteryManager
import android.os.Looper
import android.provider.CalendarContract
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import art.calebstew.launcher.CalendarPermissionShadow
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.data.glance.GlanceItem
import art.calebstew.launcher.data.glance.GlanceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * At a Glance's all-day events and battery chip (#128): shown when they apply, gone with their
 * switches, the calendar read only with access, and the battery receiver registered only
 * while home is visible with the item on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [CalendarPermissionShadow::class])
class GlanceAgendaBatteryTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var device: FakeDevice
    private lateinit var glance: GlanceSettings

    @Before
    fun setUp() {
        FakeDevice.resetSingletons()
        device = FakeDevice(app)
        glance = GlanceSettings(app)
    }

    @Test
    fun `today's all-day event takes the top line, and goes with the calendar switch`() {
        device.grantCalendar()
        device.addAllDayEvent("Founders Day")
        rule.setContent { AtAGlance(onLongPress = {}) }
        rule.waitUntil(TIMEOUT_MS) { described("All day today: Founders Day") }

        set(GlanceItem.Calendar, false)
        assertFalse(described("Founders Day"))
        assertEquals(0, calendarObservers())
        set(GlanceItem.Calendar, true)
        rule.waitUntil(TIMEOUT_MS) { described("All day today: Founders Day") }
    }

    @Test
    fun `without calendar access there's no agenda, and nothing is read`() {
        device.addAllDayEvent("Founders Day")
        rule.setContent { AtAGlance(onLongPress = {}) }
        rule.waitForIdle()
        assertFalse(described("Founders Day"))
        assertEquals(0, calendarObservers())
    }

    @Test
    fun `the battery chip shows while charging or low, only while home is visible and it's on`() {
        battery(level = 45, plugged = BatteryManager.BATTERY_PLUGGED_USB)
        rule.setContent { AtAGlance(onLongPress = {}) }
        rule.waitUntil(TIMEOUT_MS) { described("Charging, 45%") }
        assertEquals(1, batteryReceivers())

        // Unplugged at 80%: nothing to say. At 12%: low.
        battery(level = 80, plugged = 0)
        rule.waitUntil(TIMEOUT_MS) { !described("Charging") }
        battery(level = 12, plugged = 0)
        rule.waitUntil(TIMEOUT_MS) { described("Battery low, 12%") }

        // Switched off: gone, and the receiver with it.
        set(GlanceItem.Battery, false)
        assertFalse(described("Battery low"))
        assertEquals(0, batteryReceivers())
        set(GlanceItem.Battery, true)
        rule.waitUntil(TIMEOUT_MS) { described("Battery low, 12%") }
        assertEquals(1, batteryReceivers())

        // Home stopped: unregistered until it's visible again.
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.waitForIdle()
        assertEquals(0, batteryReceivers())
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitUntil(TIMEOUT_MS) { batteryReceivers() == 1 }
    }

    /** The battery as the system reports it: sticky, so a new receiver gets it straight away. */
    @Suppress("DEPRECATION")
    private fun battery(level: Int, plugged: Int) {
        val intent = Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_LEVEL, level)
            .putExtra(BatteryManager.EXTRA_SCALE, 100)
            .putExtra(BatteryManager.EXTRA_PLUGGED, plugged)
            .putExtra(
                BatteryManager.EXTRA_STATUS,
                if (plugged != 0) BatteryManager.BATTERY_STATUS_CHARGING else BatteryManager.BATTERY_STATUS_DISCHARGING,
            )
        app.sendStickyBroadcast(intent)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun described(text: String) =
        rule.onAllNodes(hasContentDescription(text, substring = true)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun set(item: GlanceItem, on: Boolean) {
        glance.setItem(item, on)
        rule.waitForIdle()
    }

    private fun calendarObservers() = shadowOf(rule.activity.contentResolver).getContentObservers(CalendarContract.CONTENT_URI).size

    private fun batteryReceivers() = shadowOf(app).registeredReceivers.count { it.intentFilter.hasAction(Intent.ACTION_BATTERY_CHANGED) }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
