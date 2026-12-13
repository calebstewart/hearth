package art.calebstew.launcher.data.glance

import android.app.Notification
import android.app.NotificationManager

/*
 * Pure rules for the At a Glance extras (running timer, next alarm, Do Not Disturb, now
 * playing) and for which item gets the headline. Android types stay out of the inputs so
 * these can be unit-tested; GlanceSystem.kt and NotificationDotsService feed them.
 */

/** What timer detection needs to know about one posted notification. */
data class TimerNotification(
    val packageName: String,
    /** `Notification.category`. */
    val category: String?,
    /** `FLAG_ONGOING_EVENT`. */
    val ongoing: Boolean,
    /** `FLAG_GROUP_SUMMARY`. */
    val groupSummary: Boolean,
    /** `EXTRA_SHOW_CHRONOMETER` (`setUsesChronometer(true)`). */
    val showsChronometer: Boolean,
    /** `EXTRA_CHRONOMETER_COUNT_DOWN` (`setChronometerCountDown(true)`). */
    val chronometerCountsDown: Boolean,
    /** `Notification.when`: for a counting-down chronometer, the moment it reaches zero. */
    val whenMillis: Long,
    /** The time metrics of a `Notification.MetricStyle` notification (see [TimerMetric]). */
    val metrics: List<TimerMetric> = emptyList(),
)

/**
 * One time metric of a `Notification.MetricStyle` notification (Android 17), as Google Clock
 * posts its timers: a `Notification.Metric.TimeDifference` that either
 *
 * - runs: reaches zero at [zeroElapsedRealtime] on the `SystemClock.elapsedRealtime()` clock
 *   (`TimeDifference.forTimer`, #79); or
 * - is paused with [pausedMillis] left on it (`TimeDifference.forPausedTimer`, #168), and
 *   [zeroElapsedRealtime] is null.
 *
 * [countsDown] is true for a timer, false for a stopwatch. See TimerMetrics.
 */
data class TimerMetric(
    val label: String?,
    val zeroElapsedRealtime: Long?,
    val countsDown: Boolean,
    val pausedMillis: Long? = null,
)

/** A timer's state, for At a Glance. */
sealed interface TimerState {
    /** Counting down: goes off at [endsAtMillis] (wall clock). */
    data class Running(val endsAtMillis: Long) : TimerState

    /** Paused with [leftMillis] left on it. Nothing changes until the clock app reposts it. */
    data class Paused(val leftMillis: Long) : TimerState
}

/**
 * Finds running and paused timers among the posted notifications. Best effort: there is no
 * API for other apps' timers, so this reads the clock app's ongoing notification. A
 * notification counts as a running timer when all of these hold:
 *
 * - it comes from a known clock app ([CLOCK_PACKAGES]) or has `Notification.CATEGORY_ALARM`
 *   (what AOSP DeskClock and most timer apps use for timers);
 * - it is ongoing, and not a group summary;
 * - and either
 *   - it has a `MetricStyle` timer metric counting *down* to a moment still in the future
 *     (Google Clock on Android 17, #79), or
 *   - it shows a chronometer counting *down* (`setUsesChronometer` +
 *     `setChronometerCountDown`) whose end (`when`) is still in the future (AOSP DeskClock
 *     and other clock apps).
 *
 * It counts as a paused timer ([pausedLeft]) under the same first two rules when it has a
 * paused `MetricStyle` timer metric (`TimeDifference.forPausedTimer`: Google Clock on
 * Android 17, #168) with time left on it.
 *
 * Those are the only reliable places the time left is exposed. A countdown drawn only in a
 * custom (RemoteViews) layout isn't (its views can't be read without inflating them, and
 * their text has no fixed format), and neither is a paused chronometer timer's (only in its
 * text). So timers that already went off ("Time's up", which counts up), stopwatches
 * (`CATEGORY_STOPWATCH`, or counting up), paused timers other than MetricStyle ones, and
 * timers drawn only in a custom layout are not shown.
 */
object TimerDetection {
    /** Clock apps whose ongoing countdown notifications are taken as timers. */
    val CLOCK_PACKAGES = setOf(
        "com.google.android.deskclock", // Google Clock
        "com.android.deskclock", // AOSP DeskClock and many OEM builds of it
        "com.sec.android.app.clockpackage", // Samsung Clock
        "org.fossify.clock", // Fossify Clock
        "com.simplemobiletools.clock", // Simple Clock
    )

    /**
     * Whether a notification could be a timer at all, by where it comes from. The listener
     * uses this to skip re-reading notifications for unrelated updates (downloads, music).
     */
    fun mayBeTimer(packageName: String, category: String?): Boolean =
        packageName in CLOCK_PACKAGES || category == Notification.CATEGORY_ALARM

    /**
     * When the timer in [n] goes off (wall-clock millis), or null if [n] isn't a running timer
     * at [nowMillis]. [elapsedRealtimeMillis] is `SystemClock.elapsedRealtime()` read at the
     * same moment, to place metric zero times on the wall clock. With several running
     * countdowns in one notification, the earliest end wins.
     */
    fun endsAt(n: TimerNotification, nowMillis: Long, elapsedRealtimeMillis: Long): Long? {
        if (!couldBeTimer(n)) return null
        val fromMetrics = n.metrics
            .mapNotNull { m -> m.zeroElapsedRealtime?.takeIf { m.countsDown && it > elapsedRealtimeMillis } }
            .minOfOrNull { nowMillis + (it - elapsedRealtimeMillis) }
        val fromChronometer = n.whenMillis
            .takeIf { n.showsChronometer && n.chronometerCountsDown && it > nowMillis }
        return listOfNotNull(fromMetrics, fromChronometer).minOrNull()
    }

    /**
     * The time left on the paused timer in [n] (millis), or null if it has none. With several
     * paused countdowns in one notification, the least time left wins.
     */
    fun pausedLeft(n: TimerNotification): Long? {
        if (!couldBeTimer(n)) return null
        return n.metrics
            .mapNotNull { m -> m.pausedMillis?.takeIf { m.countsDown && m.zeroElapsedRealtime == null && it > 0 } }
            .minOrNull()
    }

    /**
     * [n]'s timer: running if it has a running countdown (which outranks a paused one in the
     * same notification), else paused, else null.
     */
    fun state(n: TimerNotification, nowMillis: Long, elapsedRealtimeMillis: Long): TimerState? =
        endsAt(n, nowMillis, elapsedRealtimeMillis)?.let { TimerState.Running(it) }
            ?: pausedLeft(n)?.let { TimerState.Paused(it) }

    /** The rules running and paused timers share: where it comes from, ongoing, no summary. */
    private fun couldBeTimer(n: TimerNotification): Boolean =
        mayBeTimer(n.packageName, n.category) &&
            n.category != Notification.CATEGORY_STOPWATCH &&
            n.ongoing && !n.groupSummary

    /**
     * How close (either way) a countdown's end may be to the next alarm and still be taken for
     * that alarm: a clock app's "upcoming alarm" notification counting down to it isn't a timer.
     */
    const val ALARM_MATCH_MS = 60_000L

    /**
     * The timer to show: the one that goes off first, among those still running. Countdowns
     * ending within [ALARM_MATCH_MS] of [nextAlarmAtMillis] (the system's next alarm, if any)
     * are skipped as "upcoming alarm" notifications.
     */
    fun <T> pick(timers: Iterable<T>, nowMillis: Long, nextAlarmAtMillis: Long? = null, endsAt: (T) -> Long): T? =
        timers.filter { t ->
            val end = endsAt(t)
            end > nowMillis && (nextAlarmAtMillis == null || kotlin.math.abs(end - nextAlarmAtMillis) > ALARM_MATCH_MS)
        }.minByOrNull(endsAt)

    /**
     * The timer to show among running and paused ones. A running timer outranks a paused one
     * (it's the one about to go off): the running one that goes off first, as [pick] picks it;
     * failing that, the paused one with the least time left.
     */
    fun <T> pickAny(timers: Iterable<T>, nowMillis: Long, nextAlarmAtMillis: Long? = null, state: (T) -> TimerState): T? {
        val running = timers.mapNotNull { t -> (state(t) as? TimerState.Running)?.let { t to it.endsAtMillis } }
        pick(running, nowMillis, nextAlarmAtMillis) { it.second }?.let { return it.first }
        return timers
            .mapNotNull { t -> (state(t) as? TimerState.Paused)?.let { t to it.leftMillis } }
            .filter { it.second > 0 }
            .minByOrNull { it.second }
            ?.first
    }
}

/** A countdown split for display: "4:32" or "1:02:03". */
data class Countdown(val hours: Int, val minutes: Int, val seconds: Int) {
    companion object {
        /**
         * The time left until [endMillis], rounded *up* to the second, as a clock's countdown
         * does: 4.2 s left reads 0:05, and it reads 0:00 only once it's over.
         */
        fun until(endMillis: Long, nowMillis: Long): Countdown {
            val total = ((endMillis - nowMillis).coerceAtLeast(0) + 999) / 1000
            return Countdown((total / 3600).toInt(), (total / 60 % 60).toInt(), (total % 60).toInt())
        }

        /** [leftMillis] left on a paused timer, rounded up to the second as [until] does. */
        fun of(leftMillis: Long): Countdown = until(leftMillis, 0L)
    }
}

/** Millis to the next whole second after [nowMillis] (the timer line ticks every second). */
fun nextSecondDelay(nowMillis: Long): Long = 1000L - nowMillis % 1000L

/** The next alarm chip. */
object AlarmSelection {
    /** Show the next alarm when it goes off within this long (Pixel shows tomorrow morning's). */
    const val WINDOW_MS = 12 * 60 * 60_000L

    fun shows(triggerAtMillis: Long, nowMillis: Long): Boolean =
        triggerAtMillis > nowMillis && triggerAtMillis - nowMillis <= WINDOW_MS
}

/** The Do Not Disturb chip. */
object DndState {
    /**
     * Whether Do Not Disturb is on, from `NotificationManager.getCurrentInterruptionFilter()`:
     * any filter other than "all" (priority only, alarms only, total silence). Unknown (the
     * service isn't ready) counts as off.
     */
    fun isOn(interruptionFilter: Int): Boolean =
        interruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            interruptionFilter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
}

/** What now-playing selection needs to know about one active media session. */
data class MediaSessionFacts<H>(
    /** `PlaybackState.isActive()`: playing, buffering, seeking, skipping. */
    val active: Boolean,
    val title: String?,
    val artist: String?,
    /** Passed through to the result (e.g. the controller), untouched. */
    val handle: H,
)

/** Now playing: what the active media session is playing. */
object NowPlayingSelection {
    /** The playing track, title and artist trimmed (artist null when blank). */
    data class Track<H>(val title: String, val artist: String?, val handle: H)

    /**
     * The first session that is actively playing something with a title. Sessions come in the
     * system's priority order (the one the media keys would control first), so the first is
     * the one Pixel would show too. Paused sessions aren't shown.
     */
    fun <H> pick(sessions: List<MediaSessionFacts<H>>): Track<H>? =
        sessions.firstNotNullOfOrNull { s ->
            val title = s.title?.trim()
            if (!s.active || title.isNullOrEmpty()) null
            else Track(title, s.artist?.trim()?.takeIf { it.isNotEmpty() }, s.handle)
        }
}

/**
 * Which item gets the big top line. At most one does; the date line below it keeps the
 * weather, alarm and Do Not Disturb chips. Priority, highest first:
 *
 * 1. an event happening now or within the hour ("Standup in 15 min"): the most time-critical;
 * 2. a timer, running or paused: short-lived and something you just started, so what you're
 *    watching;
 * 3. rain or snow starting or stopping within 2 hours ([RainSoonRule]): news you don't have
 *    yet that's gone once it happens, so above anything further off (and back once a timer
 *    ends);
 * 4. a later event ("Lunch at 12:30 PM", up to 3 hours ahead);
 * 5. now playing: the media notification shows it anyway;
 * 6. the calendar's agenda ([AgendaSelection], #128): tomorrow's first event in the evening,
 *    or today's all-day events. Only when nothing else has the line, and never with a timed
 *    event coming up.
 *
 * The hidden items come back as soon as the one above them goes away.
 */
enum class Headline {
    Event,
    Timer,
    RainSoon,
    NowPlaying,
    Agenda,
    ;

    companion object {
        fun pick(
            event: EventSelection.When?,
            hasTimer: Boolean,
            hasNowPlaying: Boolean,
            hasRainSoon: Boolean = false,
            hasAgenda: Boolean = false,
        ): Headline? = when {
            event != null && event !is EventSelection.When.At -> Event
            hasTimer -> Timer
            hasRainSoon -> RainSoon
            event != null -> Event
            hasNowPlaying -> NowPlaying
            hasAgenda -> Agenda
            else -> null
        }
    }
}
