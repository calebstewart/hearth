package art.calebstew.launcher.ui

import android.app.AlarmManager
import android.app.NotificationManager
import android.media.session.MediaSessionManager
import android.provider.CalendarContract
import androidx.activity.ComponentActivity
import art.calebstew.launcher.hasClickLabel
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import art.calebstew.launcher.CalendarPermissionShadow
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.R
import art.calebstew.launcher.data.glance.CurrentWeather
import art.calebstew.launcher.data.glance.GlanceItem
import art.calebstew.launcher.data.glance.GlanceSettings
import art.calebstew.launcher.data.glance.WeatherCondition
import art.calebstew.launcher.data.glance.WeatherLocation
import art.calebstew.launcher.notifications.NotificationDotsService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaSessionManager

/**
 * At a Glance's item switches (#117): an item switched off disappears, and so do its
 * listeners (calendar observer, alarm and Do Not Disturb receivers, media session listener,
 * the listener service's timer reading) and the weather fetch. Switched back on, it returns.
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [CalendarPermissionShadow::class])
class GlanceItemsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = RuntimeEnvironment.getApplication()
    private var dots: ServiceController<NotificationDotsService>? = null
    private lateinit var glance: GlanceSettings

    @Before
    fun setUp() {
        FakeDevice.resetSingletons()
        val device = FakeDevice(app)
        val now = System.currentTimeMillis()
        device.grantCalendar()
        device.addCalendarEvent("Dentist appointment")
        device.setNextAlarm(now + 2 * 60 * 60_000L)
        device.setDoNotDisturb(true)
        device.playMedia("com.example.music", "Harvest Moon", "Neil Young")
        dots = device.grantNotificationAccess(emptyList(), timerEndsAt = now + 5 * 60_000L)
        glance = GlanceSettings(app)
        glance.setLocation(WeatherLocation("Portland", "Portland, Oregon", 45.5, -122.7))
        // Fresh: nothing to fetch while the weather is on.
        glance.saveWeather(CurrentWeather(12.0, WeatherCondition.Clear, isDay = true, fetchedAtMillis = now))
    }

    @After
    fun tearDown() {
        // The timers and dots are static flows.
        dots?.get()?.onListenerDisconnected()
    }

    @Test
    fun `switching items off hides them and stops their listeners`() {
        rule.setContent { AtAGlance(onLongPress = {}) }
        rule.waitUntil(TIMEOUT_MS) { shown(R.string.open_timer) || shown(R.string.open_event) }
        rule.waitForIdle()

        // Everything on: the event headline (it beats the timer), and every chip.
        assertShown(R.string.open_event, R.string.open_calendar, R.string.open_forecast, R.string.open_alarm, R.string.open_dnd_settings)
        assertEquals(1, calendarObservers())
        assertEquals(1, receivers(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
        assertEquals(1, receivers(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED))
        assertEquals(1, mediaListeners())
        assertTrue(NotificationDotsService.timers.value.isNotEmpty())

        // Calendar off: no event, no observer; the timer takes the headline.
        set(GlanceItem.Calendar, false)
        rule.waitUntil(TIMEOUT_MS) { shown(R.string.open_timer) }
        assertGone(R.string.open_event)
        assertEquals(0, calendarObservers())

        // Timer off: the listener service stops reading them; now playing takes the headline.
        set(GlanceItem.Timer, false)
        rule.waitUntil(TIMEOUT_MS) { NotificationDotsService.timers.value.isEmpty() }
        rule.waitUntil(TIMEOUT_MS) { shown(R.string.open_media_app) }
        assertGone(R.string.open_timer)
        // The alarm is still watched for its chip.
        assertEquals(1, receivers(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))

        set(GlanceItem.NowPlaying, false)
        assertGone(R.string.open_media_app)
        assertEquals(0, mediaListeners())

        // Alarm off (and the timer, which also reads it): no chip, no receiver.
        set(GlanceItem.Alarm, false)
        assertGone(R.string.open_alarm)
        assertEquals(0, receivers(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))

        set(GlanceItem.DoNotDisturb, false)
        assertGone(R.string.open_dnd_settings)
        assertEquals(0, receivers(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED))

        // Weather off: no chip, and a new location (no reading yet) isn't fetched for.
        set(GlanceItem.Weather, false)
        assertGone(R.string.open_forecast)
        glance.setLocation(WeatherLocation("Salem", "Salem, Oregon", 44.9, -123.0))
        rule.waitForIdle()
        assertEquals(0L, glance.lastAttemptMillis)

        // The date stays.
        assertShown(R.string.open_calendar)

        // Back on, the event and its observer return.
        set(GlanceItem.Calendar, true)
        rule.waitUntil(TIMEOUT_MS) { shown(R.string.open_event) }
        assertEquals(1, calendarObservers())
        set(GlanceItem.DoNotDisturb, true)
        assertShown(R.string.open_dnd_settings)
        assertEquals(1, receivers(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED))
        assertEquals(0, receivers(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
    }

    @Test
    fun `timers come back when switched on again`() {
        set(GlanceItem.Timer, false)
        rule.waitUntil(TIMEOUT_MS) { NotificationDotsService.timers.value.isEmpty() }
        set(GlanceItem.Timer, true)
        rule.waitUntil(TIMEOUT_MS) { NotificationDotsService.timers.value.isNotEmpty() }
        // And go with At a Glance itself.
        glance.setEnabled(false)
        rule.waitUntil(TIMEOUT_MS) { NotificationDotsService.timers.value.isEmpty() }
    }

    private fun set(item: GlanceItem, on: Boolean) {
        glance.setItem(item, on)
        rule.waitForIdle()
    }

    private fun shown(label: Int) =
        rule.onAllNodes(hasClickLabel(app.getString(label))).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun assertShown(vararg labels: Int) = labels.forEach { assertTrue("${app.getString(it)} isn't shown", shown(it)) }
    private fun assertGone(vararg labels: Int) = labels.forEach { assertTrue("${app.getString(it)} is shown", !shown(it)) }

    private fun calendarObservers() = shadowOf(rule.activity.contentResolver).getContentObservers(CalendarContract.CONTENT_URI).size

    private fun receivers(action: String) = shadowOf(app).registeredReceivers.count { it.intentFilter.hasAction(action) }

    // Robolectric keeps the listeners in a private static set.
    private fun mediaListeners(): Int {
        app.getSystemService(MediaSessionManager::class.java)
        val field = ShadowMediaSessionManager::class.java.getDeclaredField("listeners").apply { isAccessible = true }
        return (field.get(null) as Set<*>).size
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
