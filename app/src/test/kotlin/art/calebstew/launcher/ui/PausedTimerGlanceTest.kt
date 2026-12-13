package art.calebstew.launcher.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.R
import art.calebstew.launcher.data.glance.TimerState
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
import org.robolectric.android.controller.ServiceController

/**
 * A paused Google Clock timer (MetricStyle extras as captured in #168) gets At a Glance's
 * headline as "Timer paused · 23:59:54 left", and a running timer outranks it.
 */
@RunWith(RobolectricTestRunner::class)
class PausedTimerGlanceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = RuntimeEnvironment.getApplication()
    private var dots: ServiceController<NotificationDotsService>? = null

    @Before
    fun setUp() {
        FakeDevice.resetSingletons()
    }

    @After
    fun tearDown() {
        // The timers are a static flow.
        dots?.get()?.onListenerDisconnected()
    }

    @Test
    fun `a paused timer shows its time left`() {
        dots = FakeDevice(app).grantNotificationAccess(emptyList(), pausedTimerLeft = 86_393_238L)
        rule.setContent { AtAGlance(onLongPress = {}) }
        rule.waitUntil(TIMEOUT_MS) { NotificationDotsService.timers.value.isNotEmpty() }
        assertEquals(listOf(TimerState.Paused(86_393_238L)), NotificationDotsService.timers.value.map { it.state })
        val left = app.getString(R.string.glance_countdown_hms, 23, 59, 54)
        rule.waitUntil(TIMEOUT_MS) { described(app.getString(R.string.glance_timer_paused_description, left)) }
        assertTrue(!described(prefix(R.string.glance_timer_description)))
    }

    @Test
    fun `a running timer outranks a paused one`() {
        val now = System.currentTimeMillis()
        dots = FakeDevice(app).grantNotificationAccess(emptyList(), timerEndsAt = now + 5 * 60_000L, pausedTimerLeft = 60_000L)
        rule.setContent { AtAGlance(onLongPress = {}) }
        rule.waitUntil(TIMEOUT_MS) { NotificationDotsService.timers.value.size == 2 }
        rule.waitUntil(TIMEOUT_MS) { described(prefix(R.string.glance_timer_description)) }
        assertTrue(!described(prefix(R.string.glance_timer_paused_description)))
    }

    /** The description before its time left: "Timer, " or "Timer paused, ". */
    private fun prefix(id: Int) = app.getString(id, "\u0000").substringBefore("\u0000")

    private fun described(text: String) =
        rule.onAllNodes(hasContentDescription(text, substring = true)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
