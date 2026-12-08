package art.calebstew.launcher.predict

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** One time an app was brought to the foreground. */
data class UsageEvent(val packageName: String, val timeMillis: Long)

/**
 * On-device app suggestion model.
 *
 * Pixel Launcher gets its predictions from the system `AppPredictionService` (backed by
 * Android System Intelligence). That API is `@SystemApi` and only answers the system's own
 * recents provider, which is why third-party launchers never show suggestions. This is a
 * small, transparent replacement that scores each app from its launch history:
 *
 *  - **time of day**: launches near the current minute-of-day count most (Gaussian kernel,
 *    wrapping around midnight);
 *  - **day type**: weekday vs weekend launches are matched, mismatches are discounted;
 *  - **recency**: each launch decays with a half-life of a few days, and the habit total
 *    is square-root compressed so long-term heavy use can't drown out recent changes;
 *  - **right now**: apps used in the last few hours get a direct boost;
 *  - **sequence**: apps that usually follow the app you just left get a boost.
 */
class Predictor(
    private val halfLifeDays: Double = 3.0,
    private val timeSigmaMinutes: Double = 75.0,
    /** Floor so frequently used apps still rank at "unusual" times. */
    private val baseTimeWeight: Double = 0.15,
    private val dayMismatchWeight: Double = 0.6,
    private val sequenceWeight: Double = 0.5,
    /** Boost for very recent use: each launch adds 0.5^(hours ago / half-life), capped at 1. */
    private val recentWeight: Double = 1.0,
    private val recentHalfLifeHours: Double = 3.0,
    /** How soon after the previous app a launch must be to count as "followed it". */
    private val sequenceWindowMillis: Long = 10 * 60_000L,
) {
    /**
     * @param events foreground events, oldest first.
     * @param candidates package names that may be suggested (launchable, not blocked).
     * @param previousApp the app most recently used before returning home, if known.
     * @return candidates ordered best-first; only apps with some history are included.
     */
    fun rank(
        events: List<UsageEvent>,
        candidates: Set<String>,
        now: ZonedDateTime,
        previousApp: String? = null,
    ): List<String> {
        if (events.isEmpty() || candidates.isEmpty()) return emptyList()

        val zone = now.zone
        val nowMillis = now.toInstant().toEpochMilli()
        val nowMinute = minuteOfDay(now)
        val nowWeekend = now.dayOfWeek.isWeekend()

        val contextScore = HashMap<String, Double>()
        val sequenceScore = HashMap<String, Double>()
        val recentScore = HashMap<String, Double>()

        // Only candidate apps take part in sequences, so "A -> home -> recents -> B" still
        // counts as B following A.
        var prev: UsageEvent? = null
        for (event in events) {
            val pkg = event.packageName
            if (pkg !in candidates || event.timeMillis > nowMillis) continue
            run {
                val decay = recencyDecay(nowMillis - event.timeMillis)
                val at = Instant.ofEpochMilli(event.timeMillis).atZone(zone)
                val timeWeight = baseTimeWeight + (1 - baseTimeWeight) * timeKernel(nowMinute, minuteOfDay(at))
                val dayWeight = if (at.dayOfWeek.isWeekend() == nowWeekend) 1.0 else dayMismatchWeight
                contextScore.merge(pkg, decay * timeWeight * dayWeight, Double::plus)
                recentScore.merge(pkg, recentBoost(nowMillis - event.timeMillis), Double::plus)

                if (previousApp != null && prev?.packageName == previousApp &&
                    event.timeMillis - prev.timeMillis <= sequenceWindowMillis
                ) {
                    sequenceScore.merge(pkg, decay, Double::plus)
                }
            }
            prev = event
        }

        val maxContext = contextScore.values.maxOrNull() ?: return emptyList()
        val maxSequence = sequenceScore.values.maxOrNull() ?: 0.0

        return contextScore.keys
            .associateWith { pkg ->
                val c = sqrt(contextScore.getValue(pkg) / maxContext)
                val s = if (maxSequence > 0) (sequenceScore[pkg] ?: 0.0) / maxSequence else 0.0
                // Not normalised: "used an hour ago" should mean the same whatever else ran.
                val r = min(1.0, recentScore[pkg] ?: 0.0)
                c + sequenceWeight * s + recentWeight * r
            }
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .map { it.key }
    }

    private fun recencyDecay(ageMillis: Long): Double {
        val ageDays = ageMillis / 86_400_000.0
        return 0.5.pow(ageDays / halfLifeDays)
    }

    private fun recentBoost(ageMillis: Long): Double {
        val ageHours = ageMillis / 3_600_000.0
        return if (ageHours > RECENT_HORIZON_HOURS) 0.0 else 0.5.pow(ageHours / recentHalfLifeHours)
    }

    private fun timeKernel(a: Int, b: Int): Double {
        val d = abs(a - b).let { min(it, MINUTES_PER_DAY - it) }.toDouble()
        return exp(-(d * d) / (2 * timeSigmaMinutes * timeSigmaMinutes))
    }

    private fun minuteOfDay(t: ZonedDateTime) = t.hour * 60 + t.minute

    private fun DayOfWeek.isWeekend() = this == DayOfWeek.SATURDAY || this == DayOfWeek.SUNDAY

    companion object {
        private const val MINUTES_PER_DAY = 24 * 60
        private const val RECENT_HORIZON_HOURS = 24.0

        fun now(zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime = ZonedDateTime.now(zone)
    }
}
