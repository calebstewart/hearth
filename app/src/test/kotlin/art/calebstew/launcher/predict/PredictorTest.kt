package art.calebstew.launcher.predict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class PredictorTest {
    private val predictor = Predictor()

    // A Wednesday.
    private val now = ZonedDateTime.of(2026, 12, 9, 8, 0, 0, 0, ZoneOffset.UTC)

    private fun at(daysAgo: Long, hour: Int, minute: Int = 0) =
        now.minusDays(daysAgo).withHour(hour).withMinute(minute).toInstant().toEpochMilli()

    @Test
    fun `empty history gives no suggestions`() {
        assertEquals(emptyList<String>(), predictor.rank(emptyList(), setOf("a"), now))
    }

    @Test
    fun `prefers apps used at this time of day`() {
        val events = (1L..5L).flatMap { d ->
            listOf(UsageEvent("news", at(d, 8)), UsageEvent("tv", at(d, 21)))
        }.sortedBy { it.timeMillis }

        val ranked = predictor.rank(events, setOf("news", "tv"), now)

        assertEquals(listOf("news", "tv"), ranked)
        // And the reverse in the evening.
        assertEquals(listOf("tv", "news"), predictor.rank(events, setOf("news", "tv"), now.withHour(21)))
    }

    @Test
    fun `time of day wraps around midnight`() {
        val events = (1L..5L).flatMap { d ->
            listOf(UsageEvent("late", at(d, 23, 50)), UsageEvent("noon", at(d, 12)))
        }.sortedBy { it.timeMillis }

        assertEquals("late", predictor.rank(events, setOf("late", "noon"), now.withHour(0).withMinute(10)).first())
    }

    @Test
    fun `only suggests candidates`() {
        val events = listOf(UsageEvent("gone", at(1, 8)), UsageEvent("kept", at(2, 12)))
        assertEquals(listOf("kept"), predictor.rank(events, setOf("kept"), now))
    }

    @Test
    fun `boosts the app that usually follows the previous one`() {
        // "maps" is used closest to now, but music always follows car.
        val events = (1L..6L).flatMap { d ->
            listOf(
                UsageEvent("car", at(d, 7, 0)),
                UsageEvent("music", at(d, 7, 2)),
                UsageEvent("maps", at(d, 8, 0)),
            )
        }.sortedBy { it.timeMillis }
        val candidates = setOf("maps", "car", "music")

        assertEquals("maps", predictor.rank(events, candidates, now).first())
        assertEquals("music", predictor.rank(events, candidates, now, previousApp = "car").first())
    }

    @Test
    fun `sequences skip non-candidate apps such as the launcher`() {
        val events = (1L..6L).flatMap { d ->
            listOf(
                UsageEvent("car", at(d, 8, 0)),
                UsageEvent("art.calebstew.launcher", at(d, 8, 1)),
                UsageEvent("music", at(d, 8, 2)),
                UsageEvent("maps", at(d, 8, 3)),
            )
        }.sortedBy { it.timeMillis }

        val ranked = predictor.rank(events, setOf("car", "music", "maps"), now, previousApp = "car")

        assertEquals("music", ranked.first())
    }

    @Test
    fun `a few launches today beat a heavy habit from earlier in the fortnight`() {
        // "habit": six times a day, every day from 3 to 14 days ago, exactly at this time.
        val habit = (3L..14L).flatMap { d -> List(6) { UsageEvent("habit", at(d, 8)) } }
        // "fresh": three times this morning, a little before now.
        val fresh = listOf(at(0, 6), at(0, 7), at(0, 7, 30)).map { UsageEvent("fresh", it) }
        val events = (habit + fresh).sortedBy { it.timeMillis }

        assertEquals("fresh", predictor.rank(events, setOf("habit", "fresh"), now).first())
    }

    @Test
    fun `the recent boost fades within the day`() {
        // Used once 20 hours ago vs. a steady habit at this time of day.
        val events = (
            (1L..6L).map { UsageEvent("habit", at(it, 8)) } +
                UsageEvent("once", now.minusHours(20).toInstant().toEpochMilli())
            ).sortedBy { it.timeMillis }

        assertEquals("habit", predictor.rank(events, setOf("habit", "once"), now).first())
    }

    @Test
    fun `recent habits outweigh old ones`() {
        val events = listOf(
            UsageEvent("old", at(60, 8)), UsageEvent("old", at(61, 8)), UsageEvent("old", at(62, 8)),
            UsageEvent("new", at(1, 8)),
        ).sortedBy { it.timeMillis }

        val ranked = predictor.rank(events, setOf("old", "new"), now)

        assertEquals("new", ranked.first())
        assertTrue("old" in ranked)
    }
}
