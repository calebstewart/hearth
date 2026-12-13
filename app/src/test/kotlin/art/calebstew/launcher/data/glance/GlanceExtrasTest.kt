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
    private val elapsed = 300_000_000L

    private fun timer(
        packageName: String = "com.google.android.deskclock",
        category: String? = Notification.CATEGORY_ALARM,
        ongoing: Boolean = true,
        groupSummary: Boolean = false,
        chronometer: Boolean = true,
        countDown: Boolean = true,
        whenMillis: Long = now + 5 * 60_000L,
        metrics: List<TimerMetric> = emptyList(),
    ) = TimerNotification(packageName, category, ongoing, groupSummary, chronometer, countDown, whenMillis, metrics)

    // --- Timers ---

    @Test
    fun `a clock app's countdown is a running timer ending at its when`() {
        assertEquals(now + 5 * 60_000L, TimerDetection.endsAt(timer(), now, elapsed))
        assertEquals(now + 60_000L, TimerDetection.endsAt(timer(category = null, whenMillis = now + 60_000L), now, elapsed))
    }

    @Test
    fun `any app's alarm-category countdown counts, other apps' countdowns don't`() {
        assertEquals(now + 5 * 60_000L, TimerDetection.endsAt(timer(packageName = "com.example.kitchentimer"), now, elapsed))
        assertNull(TimerDetection.endsAt(timer(packageName = "com.example.app", category = null), now, elapsed))
        assertNull(TimerDetection.endsAt(timer(packageName = "com.example.app", category = Notification.CATEGORY_PROGRESS), now, elapsed))
    }

    @Test
    fun `paused, finished, counting up and non-ongoing notifications aren't running timers`() {
        assertNull("paused: no chronometer", TimerDetection.endsAt(timer(chronometer = false), now, elapsed))
        assertNull("counting up (time's up, stopwatch)", TimerDetection.endsAt(timer(countDown = false), now, elapsed))
        assertNull("ended", TimerDetection.endsAt(timer(whenMillis = now), now, elapsed))
        assertNull("ended", TimerDetection.endsAt(timer(whenMillis = now - 1), now, elapsed))
        assertNull("not ongoing", TimerDetection.endsAt(timer(ongoing = false), now, elapsed))
        assertNull("group summary", TimerDetection.endsAt(timer(groupSummary = true), now, elapsed))
        assertNull("stopwatch", TimerDetection.endsAt(timer(category = Notification.CATEGORY_STOPWATCH), now, elapsed))
    }

    /** Google Clock on Android 17 (#79): MetricStyle, no chronometer, no category. */
    private fun metricTimer(vararg metrics: TimerMetric, packageName: String = "com.google.android.deskclock") =
        timer(packageName = packageName, category = null, chronometer = false, countDown = false, whenMillis = now - 60_000L, metrics = metrics.toList())

    @Test
    fun `a MetricStyle countdown is a running timer, its zero time moved to the wall clock`() {
        val sixHours = 6 * 60 * 60_000L
        val metric = TimerMetric("6h Timer", zeroElapsedRealtime = elapsed + sixHours, countsDown = true)
        assertEquals(now + sixHours, TimerDetection.endsAt(metricTimer(metric), now, elapsed))
    }

    @Test
    fun `MetricStyle - the earliest running countdown wins, ended ones and stopwatches don't count`() {
        val metrics = arrayOf(
            TimerMetric("10m Timer", elapsed + 600_000L, countsDown = true),
            TimerMetric("Ended", elapsed - 1_000L, countsDown = true),
            TimerMetric("Stopwatch", elapsed + 1_000L, countsDown = false),
            TimerMetric("2m Timer", elapsed + 120_000L, countsDown = true),
        )
        assertEquals(now + 120_000L, TimerDetection.endsAt(metricTimer(*metrics), now, elapsed))
        assertNull("ended", TimerDetection.endsAt(metricTimer(TimerMetric(null, elapsed, true)), now, elapsed))
        assertNull("stopwatch", TimerDetection.endsAt(metricTimer(TimerMetric(null, elapsed + 1_000L, false)), now, elapsed))
        assertNull("no metrics", TimerDetection.endsAt(metricTimer(), now, elapsed))
    }

    @Test
    fun `MetricStyle countdowns follow the same app, ongoing and category rules`() {
        val metric = TimerMetric("Timer", elapsed + 60_000L, countsDown = true)
        assertNull(TimerDetection.endsAt(metricTimer(metric, packageName = "com.example.delivery"), now, elapsed))
        assertNull(TimerDetection.endsAt(metricTimer(metric).copy(ongoing = false), now, elapsed))
        assertNull(TimerDetection.endsAt(metricTimer(metric).copy(category = Notification.CATEGORY_STOPWATCH), now, elapsed))
    }

    @Test
    fun `a notification with both a chronometer and metrics ends at the earlier`() {
        val n = timer(whenMillis = now + 300_000L, metrics = listOf(TimerMetric(null, elapsed + 90_000L, true)))
        assertEquals(now + 90_000L, TimerDetection.endsAt(n, now, elapsed))
        assertEquals(now + 300_000L, TimerDetection.endsAt(n.copy(metrics = listOf(TimerMetric(null, elapsed + 900_000L, true))), now, elapsed))
    }

    @Test
    fun `a countdown to the next alarm is the upcoming-alarm notification, not a timer`() {
        val alarmAt = now + 3_600_000L
        val ends = listOf(alarmAt, alarmAt - 30_000L, now + 7_200_000L)
        assertEquals(now + 7_200_000L, TimerDetection.pick(ends, now, alarmAt) { it })
        assertEquals(alarmAt - 30_000L, TimerDetection.pick(ends, now, null) { it })
        assertEquals(alarmAt - 61_000L, TimerDetection.pick(listOf(alarmAt - 61_000L), now, alarmAt) { it })
    }

    // --- Paused timers (#168) ---

    private fun paused(left: Long, countsDown: Boolean = true) = TimerMetric("Timer paused", null, countsDown, pausedMillis = left)

    @Test
    fun `a paused MetricStyle timer is paused with its time left`() {
        val n = metricTimer(paused(86_393_238L))
        assertEquals(86_393_238L, TimerDetection.pausedLeft(n))
        assertNull("not running", TimerDetection.endsAt(n, now, elapsed))
        assertEquals(TimerState.Paused(86_393_238L), TimerDetection.state(n, now, elapsed))
        // Several: the least time left.
        assertEquals(60_000L, TimerDetection.pausedLeft(metricTimer(paused(600_000L), paused(60_000L))))
    }

    @Test
    fun `paused stopwatches, empty paused timers and the usual rules`() {
        assertNull("stopwatch", TimerDetection.pausedLeft(metricTimer(paused(5_000L, countsDown = false))))
        assertNull("nothing left", TimerDetection.pausedLeft(metricTimer(paused(0L))))
        assertNull("other app", TimerDetection.pausedLeft(metricTimer(paused(5_000L), packageName = "com.example.delivery")))
        assertNull("not ongoing", TimerDetection.pausedLeft(metricTimer(paused(5_000L)).copy(ongoing = false)))
        assertNull("group summary", TimerDetection.pausedLeft(metricTimer(paused(5_000L)).copy(groupSummary = true)))
        assertNull("stopwatch category", TimerDetection.pausedLeft(metricTimer(paused(5_000L)).copy(category = Notification.CATEGORY_STOPWATCH)))
        assertNull("no metrics", TimerDetection.state(metricTimer(), now, elapsed))
    }

    @Test
    fun `a running countdown in the same notification outranks a paused one`() {
        val n = metricTimer(paused(30_000L), TimerMetric("10m Timer", elapsed + 600_000L, countsDown = true))
        assertEquals(TimerState.Running(now + 600_000L), TimerDetection.state(n, now, elapsed))
        // A chronometer too.
        assertEquals(TimerState.Running(now + 5 * 60_000L), TimerDetection.state(timer(metrics = listOf(paused(30_000L))), now, elapsed))
    }

    @Test
    fun `pickAny - the earliest-ending running timer, else the paused one with least time left`() {
        val running = listOf(TimerState.Running(now + 600_000L), TimerState.Running(now + 120_000L))
        val pausedOnes = listOf(TimerState.Paused(90_000L), TimerState.Paused(30_000L), TimerState.Paused(3_600_000L))
        assertEquals(TimerState.Running(now + 120_000L), TimerDetection.pickAny(pausedOnes + running, now) { it })
        assertEquals(TimerState.Paused(30_000L), TimerDetection.pickAny(pausedOnes, now) { it })
        // A running timer outranks a paused one with less time left.
        assertEquals(TimerState.Running(now + 600_000L), TimerDetection.pickAny(listOf(TimerState.Paused(1_000L), TimerState.Running(now + 600_000L)), now) { it })
        // Ended running timers and the upcoming alarm don't count: the paused one shows.
        val alarmAt = now + 3_600_000L
        val stale = listOf(TimerState.Running(now - 1_000L), TimerState.Running(alarmAt), TimerState.Paused(90_000L))
        assertEquals(TimerState.Paused(90_000L), TimerDetection.pickAny(stale, now, alarmAt) { it })
        assertNull(TimerDetection.pickAny(listOf(TimerState.Running(now), TimerState.Paused(0L)), now) { it })
        assertNull(TimerDetection.pickAny(emptyList<TimerState>(), now) { it })
    }

    @Test
    fun `a paused countdown rounds up to the second`() {
        assertEquals(Countdown(0, 4, 32), Countdown.of(271_001L))
        assertEquals(Countdown(1, 2, 3), Countdown.of(3_723_000L))
        assertEquals(Countdown(0, 0, 0), Countdown.of(0L))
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
        assertEquals(now + 30_000L, TimerDetection.pick(ends, now, nextAlarmAtMillis = now + 12 * 3_600_000L) { it })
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

    @Test
    fun `rain soon comes after a soon event and a timer, before a later event and now playing`() {
        val soon = EventSelection.When.InMinutes(15)
        val later = EventSelection.When.At(now + 2 * 60 * 60_000L)
        assertEquals(Headline.Event, Headline.pick(soon, hasTimer = true, hasNowPlaying = true, hasRainSoon = true))
        assertEquals(Headline.Timer, Headline.pick(later, hasTimer = true, hasNowPlaying = true, hasRainSoon = true))
        assertEquals(Headline.RainSoon, Headline.pick(later, hasTimer = false, hasNowPlaying = true, hasRainSoon = true))
        assertEquals(Headline.RainSoon, Headline.pick(null, hasTimer = false, hasNowPlaying = true, hasRainSoon = true))
        assertEquals(Headline.RainSoon, Headline.pick(null, hasTimer = false, hasNowPlaying = false, hasRainSoon = true))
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
            "glance_tomorrow" to listOf("%1\$s"),
            "glance_tomorrow_description" to listOf("%1\$s", "%2\$s"),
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
