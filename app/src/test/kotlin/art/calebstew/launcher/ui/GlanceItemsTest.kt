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
import androidx.compose.ui.test.hasContentDescription
import art.calebstew.launcher.data.glance.CurrentWeather
import art.calebstew.launcher.data.glance.DayForecast
import art.calebstew.launcher.data.glance.GlanceItem
import art.calebstew.launcher.data.glance.GlanceSettings
import art.calebstew.launcher.data.glance.QuarterHour
import art.calebstew.launcher.data.glance.WeatherCondition
import art.calebstew.launcher.data.glance.WeatherForecast
import art.calebstew.launcher.data.glance.WeatherLocation
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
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

    @Test
    fun `rain soon takes the headline after the timer, and tomorrow shows in the evening`() {
        // A place where it's 20:00-something now, rain starting in 15 to 30 minutes.
        val now = System.currentTimeMillis()
        var offsetMinutes = ((20 * 60 - now / 60_000L % 1440) % 1440 + 1440) % 1440
        if (offsetMinutes > 14 * 60) offsetMinutes -= 1440
        val local = Instant.ofEpochMilli(now).atOffset(ZoneOffset.ofTotalSeconds((offsetMinutes * 60).toInt())).toLocalDateTime()
        val end = local.truncatedTo(ChronoUnit.HOURS).plusMinutes(local.minute / 15 * 15 + 15L)
        val quarters = listOf(0.0, 0.0, 1.0, 1.0).mapIndexed { i, mm -> QuarterHour(end.plusMinutes(15L * i), mm, 0.0) }
        val tomorrow = DayForecast(local.toLocalDate().plusDays(1), 3.0, 11.0, WeatherCondition.Rain, 80)
        glance.saveWeather(
            CurrentWeather(12.0, WeatherCondition.Cloudy, isDay = false, fetchedAtMillis = now),
            WeatherForecast((offsetMinutes * 60).toInt(), emptyList(), listOf(tomorrow), quarters),
        )
        rule.setContent { AtAGlance(onLongPress = {}) }
        set(GlanceItem.Calendar, false)
        rule.waitUntil(TIMEOUT_MS) { shown(R.string.open_timer) && described("Tomorrow: Rain") }
        assertTrue(!described("Rain starting in about"))

        // The timer gone, the rain line takes its place.
        set(GlanceItem.Timer, false)
        rule.waitUntil(TIMEOUT_MS) { described("Rain starting in about") }
        assertGone(R.string.open_timer)

        // Each switches off on its own.
        set(GlanceItem.RainSoon, false)
        rule.waitUntil(TIMEOUT_MS) { shown(R.string.open_media_app) }
        assertTrue(!described("Rain starting in about"))
        set(GlanceItem.Tomorrow, false)
        assertTrue(!described("Tomorrow: Rain"))
        assertShown(R.string.open_forecast)

        // And both go with the weather.
        set(GlanceItem.RainSoon, true)
        set(GlanceItem.Tomorrow, true)
        rule.waitUntil(TIMEOUT_MS) { described("Rain starting in about") && described("Tomorrow: Rain") }
        set(GlanceItem.Weather, false)
        assertTrue(!described("Rain starting in about") && !described("Tomorrow: Rain"))
    }

    private fun described(text: String) =
        rule.onAllNodes(hasContentDescription(text, substring = true)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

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
