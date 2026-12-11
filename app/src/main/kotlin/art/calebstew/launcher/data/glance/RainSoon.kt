package art.calebstew.launcher.data.glance

import java.time.Instant
import java.time.LocalDate
import kotlin.math.roundToInt

/*
 * Pure rules for the weather's two extra lines in At a Glance (#118): rain or snow starting or
 * stopping soon (a headline), and tomorrow's forecast in the evening (a chip). Both come from
 * the forecast cached with each reading: no request of their own.
 */

/** "Rain starting in ~15 min": what changes ([change]), what falls ([kind]) and in how long. */
data class RainSoon(val change: Change, val kind: Kind, val minutes: Int) {
    enum class Change { Starting, Stopping }

    enum class Kind { Rain, Snow }
}

/**
 * When to say that rain (or snow) starts or stops soon, from Open-Meteo's 15-minute
 * precipitation ([QuarterHour]s: each the amount over the 15 minutes *before* its time).
 *
 * - The quarter hour we're in is "wet" with at least [WET_MM] (0.2 mm in 15 minutes, light
 *   rain); less, it's dry.
 * - Dry now: **starting** when a quarter hour beginning within [HORIZON_MIN] (2 hours) is wet;
 *   the minutes are to its beginning.
 * - Wet now: **stopping** when a dry spell of at least [DRY_SPELL] quarter hours (half an hour,
 *   so a short lull isn't "stopping") begins within the horizon, each under [DRY_MM]. Rain
 *   that goes on past the horizon says nothing (the weather chip shows it's raining).
 *
 * Against flicker, as forecast amounts wobble around a threshold from one refresh to the next
 * and the time to the change around the horizon, a line already showing ([previous]) is kept
 * on looser terms (hysteresis):
 *
 * - starting is kept while the coming rain is at least [DRY_MM] (rather than [WET_MM]) and
 *   begins within [KEEP_HORIZON_MIN] (2.5 hours);
 * - stopping is kept while it's still at least [DRY_MM] now, and the dry spell is under
 *   [WET_MM] (rather than [DRY_MM]) and begins within [KEEP_HORIZON_MIN].
 *
 * Minutes are rounded ([shownMinutes]): the data is in quarter hours, so "~" is honest.
 * Readings over [MAX_AGE_MS] old say nothing: a countdown from old data would mislead.
 */
object RainSoonRule {
    const val WET_MM = 0.2
    const val DRY_MM = 0.1
    const val DRY_SPELL = 2
    const val HORIZON_MIN = 120
    const val KEEP_HORIZON_MIN = 150
    const val MAX_AGE_MS = 60 * 60_000L

    /** Snow when at least half the precipitation (as water) is snow. Open-Meteo: 7 cm of snow ≈ 10 mm of water. */
    private const val SNOW_CM_PER_MM = 0.7

    private const val QUARTER_MS = 15 * 60_000L

    /** What to show at [nowMillis] for a reading fetched at [fetchedAtMillis], or null. */
    fun pick(forecast: WeatherForecast, fetchedAtMillis: Long, nowMillis: Long, previous: RainSoon.Change?): RainSoon? {
        if (nowMillis - fetchedAtMillis !in 0..MAX_AGE_MS) return null
        return describe(forecast, nowMillis, previous)
    }

    /**
     * Whether a line shows, or could (on the looser terms), at [nowMillis]: then the weather
     * refreshes more often ([WeatherCachePolicy.REFRESH_SOON_AFTER_MS]). Ignores the reading's
     * age, as the refresh is what fixes that.
     */
    fun changesSoon(forecast: WeatherForecast, nowMillis: Long): Boolean =
        RainSoon.Change.entries.any { describe(forecast, nowMillis, previous = it) != null }

    internal fun describe(forecast: WeatherForecast, nowMillis: Long, previous: RainSoon.Change?): RainSoon? {
        val offset = runCatching { forecast.offset }.getOrNull() ?: return null
        // Each quarter hour's end on the clock; only an unbroken run from the current one.
        val ends = forecast.quarterHours.map { it.end.toInstant(offset).toEpochMilli() }
        val first = ends.indexOfFirst { it - QUARTER_MS <= nowMillis && nowMillis < it }
        if (first < 0) return null
        var last = first
        while (last + 1 < ends.size && ends[last + 1] - ends[last] == QUARTER_MS) last++
        val slots = forecast.quarterHours.subList(first, last + 1)
        val starts = ends.subList(first, last + 1).map { it - QUARTER_MS }

        // The looser terms only keep the line that's showing, not the other one.
        fun horizon(change: RainSoon.Change) = nowMillis + (if (previous == change) KEEP_HORIZON_MIN else HORIZON_MIN) * 60_000L
        val now = slots[0]
        val keepStopping = previous == RainSoon.Change.Stopping
        if (now.precipitationMm < (if (keepStopping) DRY_MM else WET_MM)) {
            val wet = if (previous == RainSoon.Change.Starting) DRY_MM else WET_MM
            val horizon = horizon(RainSoon.Change.Starting)
            val i = (1 until slots.size).firstOrNull { slots[it].precipitationMm >= wet && starts[it] < horizon } ?: return null
            return RainSoon(RainSoon.Change.Starting, kind(slots[i]), shownMinutes(starts[i] - nowMillis))
        }
        val dry = if (keepStopping) WET_MM else DRY_MM
        val horizon = horizon(RainSoon.Change.Stopping)
        val i = (1..slots.size - DRY_SPELL).firstOrNull { i ->
            starts[i] < horizon && (i until i + DRY_SPELL).all { slots[it].precipitationMm < dry }
        } ?: return null
        return RainSoon(RainSoon.Change.Stopping, kind(now), shownMinutes(starts[i] - nowMillis))
    }

    private fun kind(q: QuarterHour): RainSoon.Kind =
        if (q.snowfallCm / SNOW_CM_PER_MM * 2 >= q.precipitationMm && q.snowfallCm > 0) RainSoon.Kind.Snow else RainSoon.Kind.Rain

    /**
     * [millis] as the minutes shown after "~": to the nearest 5 up to an hour, then to the
     * nearest 15 (the data's own step); never under 5.
     */
    fun shownMinutes(millis: Long): Int {
        val minutes = millis / 60_000.0
        val step = if (minutes <= 60) 5 else 15
        return ((minutes / step).roundToInt() * step).coerceAtLeast(5)
    }
}

/** Tomorrow's forecast, as a chip after the date in the evening. */
object TomorrowRule {
    /** From this hour (the place's time) until midnight. */
    const val EVENING_HOUR = 18

    /** Tomorrow at the place, if it's evening there at [nowMillis] and the forecast has it. */
    fun pick(forecast: WeatherForecast, nowMillis: Long): DayForecast? {
        val offset = runCatching { forecast.offset }.getOrNull() ?: return null
        val local = Instant.ofEpochMilli(nowMillis).atOffset(offset)
        if (local.hour < EVENING_HOUR) return null
        val tomorrow: LocalDate = local.toLocalDate().plusDays(1)
        return forecast.days.firstOrNull { it.date == tomorrow }
    }
}
