package art.calebstew.launcher.data.glance

import android.app.Notification
import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GlanceExtrasTest {
    private val now = 1_000_000_000L

    private fun timer(
        packageName: String = "com.google.android.deskclock",
        category: String? = Notification.CATEGORY_ALARM,
        ongoing: Boolean = true,
        groupSummary: Boolean = false,
        chronometer: Boolean = true,
        countDown: Boolean = true,
        whenMillis: Long = now + 5 * 60_000L,
    ) = TimerNotification(packageName, category, ongoing, groupSummary, chronometer, countDown, whenMillis)

    // --- Timers ---

    @Test
    fun `a clock app's countdown is a running timer ending at its when`() {
        assertEquals(now + 5 * 60_000L, TimerDetection.endsAt(timer(), now))
        assertEquals(now + 60_000L, TimerDetection.endsAt(timer(category = null, whenMillis = now + 60_000L), now))
    }

    @Test
    fun `any app's alarm-category countdown counts, other apps' countdowns don't`() {
        assertEquals(now + 5 * 60_000L, TimerDetection.endsAt(timer(packageName = "com.example.kitchentimer"), now))
        assertNull(TimerDetection.endsAt(timer(packageName = "com.example.app", category = null), now))
        assertNull(TimerDetection.endsAt(timer(packageName = "com.example.app", category = Notification.CATEGORY_PROGRESS), now))
    }

    @Test
    fun `paused, finished, counting up and non-ongoing notifications aren't running timers`() {
        assertNull("paused: no chronometer", TimerDetection.endsAt(timer(chronometer = false), now))
        assertNull("counting up (time's up, stopwatch)", TimerDetection.endsAt(timer(countDown = false), now))
        assertNull("ended", TimerDetection.endsAt(timer(whenMillis = now), now))
        assertNull("ended", TimerDetection.endsAt(timer(whenMillis = now - 1), now))
        assertNull("not ongoing", TimerDetection.endsAt(timer(ongoing = false), now))
        assertNull("group summary", TimerDetection.endsAt(timer(groupSummary = true), now))
        assertNull("stopwatch", TimerDetection.endsAt(timer(category = Notification.CATEGORY_STOPWATCH), now))
    }

    @Test
    fun `mayBeTimer only lets clock apps and alarm-category notifications through`() {
        assertTrue(TimerDetection.mayBeTimer("com.android.deskclock", null))
        assertTrue(TimerDetection.mayBeTimer("com.example", Notification.CATEGORY_ALARM))
        assertFalse(TimerDetection.mayBeTimer("com.spotify.music", Notification.CATEGORY_TRANSPORT))
    }

    @Test
    fun `the timer that goes off first is shown, ignoring ended ones`() {
        val ends = listOf(now + 90_000L, now - 1_000L, now + 30_000L, now + 600_000L)
        assertEquals(now + 30_000L, TimerDetection.pick(ends, now) { it })
        assertNull(TimerDetection.pick(listOf(now - 1L, now), now) { it })
        assertNull(TimerDetection.pick(emptyList<Long>(), now) { it })
    }

    @Test
    fun `countdown rounds up to the second and splits hours`() {
        assertEquals(Countdown(0, 4, 32), Countdown.until(now + 271_001L, now))
        assertEquals(Countdown(0, 4, 32), Countdown.until(now + 272_000L, now))
        assertEquals(Countdown(0, 0, 1), Countdown.until(now + 1L, now))
        assertEquals(Countdown(0, 0, 0), Countdown.until(now, now))
        assertEquals(Countdown(0, 0, 0), Countdown.until(now - 5_000L, now))
        assertEquals(Countdown(1, 2, 3), Countdown.until(now + 3_723_000L, now))
        assertEquals(Countdown(25, 0, 0), Countdown.until(now + 90_000_000L, now))
    }

    @Test
    fun `the timer ticks on whole seconds`() {
        assertEquals(1000L, nextSecondDelay(5_000L))
        assertEquals(1L, nextSecondDelay(5_999L))
        assertEquals(750L, nextSecondDelay(5_250L))
    }

    // --- Alarm ---

    @Test
    fun `the alarm shows within 12 hours and not once it's past`() {
        assertTrue(AlarmSelection.shows(now + 60_000L, now))
        assertTrue(AlarmSelection.shows(now + AlarmSelection.WINDOW_MS, now))
        assertFalse(AlarmSelection.shows(now + AlarmSelection.WINDOW_MS + 1, now))
        assertFalse(AlarmSelection.shows(now, now))
        assertFalse(AlarmSelection.shows(now - 60_000L, now))
    }

    // --- Do Not Disturb ---

    @Test
    fun `do not disturb is on for any filter but all`() {
        assertFalse(DndState.isOn(NotificationManager.INTERRUPTION_FILTER_ALL))
        assertFalse(DndState.isOn(NotificationManager.INTERRUPTION_FILTER_UNKNOWN))
        assertTrue(DndState.isOn(NotificationManager.INTERRUPTION_FILTER_PRIORITY))
        assertTrue(DndState.isOn(NotificationManager.INTERRUPTION_FILTER_ALARMS))
        assertTrue(DndState.isOn(NotificationManager.INTERRUPTION_FILTER_NONE))
    }

    // --- Now playing ---

    @Test
    fun `now playing is the first active session with a title`() {
        val sessions = listOf(
            MediaSessionFacts(active = false, title = "Paused podcast", artist = "Host", handle = 1),
            MediaSessionFacts(active = true, title = "  ", artist = "Nobody", handle = 2),
            MediaSessionFacts(active = true, title = " Song ", artist = " Band ", handle = 3),
            MediaSessionFacts(active = true, title = "Other", artist = null, handle = 4),
        )
        assertEquals(NowPlayingSelection.Track("Song", "Band", 3), NowPlayingSelection.pick(sessions))
    }

    @Test
    fun `a blank artist is dropped and nothing playing gives null`() {
        assertEquals(
            NowPlayingSelection.Track("Song", null, 0),
            NowPlayingSelection.pick(listOf(MediaSessionFacts(true, "Song", " ", 0))),
        )
        assertNull(NowPlayingSelection.pick(listOf(MediaSessionFacts(false, "Song", "Band", 0))))
        assertNull(NowPlayingSelection.pick(emptyList<MediaSessionFacts<Int>>()))
    }

    // --- Headline priority ---

    @Test
    fun `headline priority - soon event, timer, later event, now playing`() {
        val soon = EventSelection.When.InMinutes(15)
        val happening = EventSelection.When.Now
        val later = EventSelection.When.At(now + 2 * 60 * 60_000L)

        assertEquals(Headline.Event, Headline.pick(soon, hasTimer = true, hasNowPlaying = true))
        assertEquals(Headline.Event, Headline.pick(happening, hasTimer = true, hasNowPlaying = true))
        assertEquals(Headline.Timer, Headline.pick(later, hasTimer = true, hasNowPlaying = true))
        assertEquals(Headline.Timer, Headline.pick(null, hasTimer = true, hasNowPlaying = true))
        assertEquals(Headline.Event, Headline.pick(later, hasTimer = false, hasNowPlaying = true))
        assertEquals(Headline.NowPlaying, Headline.pick(null, hasTimer = false, hasNowPlaying = true))
        assertNull(Headline.pick(null, hasTimer = false, hasNowPlaying = false))
    }

    // --- Strings ---

    @Test
    fun `glance format strings keep their placeholders in every translation`() {
        val expected = mapOf(
            "glance_timer" to listOf("%1\$s"),
            "glance_timer_description" to listOf("%1\$s"),
            "glance_countdown_ms" to listOf("%1\$d", "%2\$02d"),
            "glance_countdown_hms" to listOf("%1\$d", "%2\$02d", "%3\$02d"),
            "glance_now_playing" to listOf("%1\$s", "%2\$s"),
            "glance_now_playing_description" to listOf("%1\$s"),
            "glance_alarm_description" to listOf("%1\$s"),
        )
        val files = File("src/main/res").listFiles { f -> f.name.startsWith("values") }.orEmpty()
            .map { File(it, "strings.xml") }.filter { it.isFile }
        assertTrue(files.isNotEmpty())
        var checked = 0
        for (file in files) {
            val xml = file.readText()
            for ((name, placeholders) in expected) {
                val value = Regex("""<string name="$name">(.*?)</string>""").find(xml)?.groupValues?.get(1) ?: continue
                checked++
                for (p in placeholders) {
                    assertEquals("$name in ${file.path}: $p", 1, value.split(p).size - 1)
                }
            }
        }
        assertTrue("the English strings were found", checked >= expected.size)
    }
}
