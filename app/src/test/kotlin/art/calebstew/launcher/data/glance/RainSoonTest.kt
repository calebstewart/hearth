package art.calebstew.launcher.data.glance

import art.calebstew.launcher.data.glance.RainSoon.Change.Starting
import art.calebstew.launcher.data.glance.RainSoon.Change.Stopping
import art.calebstew.launcher.data.glance.RainSoon.Kind.Rain
import art.calebstew.launcher.data.glance.RainSoon.Kind.Snow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Rain or snow starting or stopping soon, and tomorrow's forecast in the evening (#118). */
class RainSoonTest {
    private val offset = ZoneOffset.ofHours(-8)

    private fun millisAt(local: String): Long = LocalDateTime.parse(local).toInstant(offset).toEpochMilli()

    /** Quarter hours ending at 18:15, 18:30, ... (the first is 18:00 to 18:15) with these amounts in mm. */
    private fun forecast(vararg mm: Double, snowCm: Double = 0.0, days: List<DayForecast> = emptyList()): WeatherForecast {
        val start = LocalDateTime.parse("2026-12-10T18:15")
        val quarters = mm.mapIndexed { i, p -> QuarterHour(start.plusMinutes(15L * i), p, if (p > 0) snowCm else 0.0) }
        return WeatherForecast(-8 * 3600, emptyList(), days, quarters)
    }

    /** At 18:05 (in the first quarter hour), from a reading fetched then. */
    private val now = millisAt("2026-12-10T18:05")

    private fun pick(f: WeatherForecast, previous: RainSoon.Change? = null, at: Long = now) = RainSoonRule.pick(f, now, at, previous)

    // --- Parsing ---

    @Test
    fun `parses the 15-minute precipitation from the same response`() {
        val json = """{"utc_offset_seconds":-28800,
            "current":{"time":"2026-12-10T18:00","temperature_2m":7,"weather_code":3,"is_day":0},
            "hourly":{"time":[]},"daily":{"time":[]},
            "minutely_15":{"time":["2026-12-10T18:15","2026-12-10T18:30","2026-12-10T18:45","2026-12-10T18:30","oops","2026-12-10T19:00"],
                           "precipitation":[0.0,0.5,null,0.7,1.0,0.3],
                           "snowfall":[0.0,0.14,0.0,0.0,0.0]}}"""
        val f = OpenMeteo.parseReading(json, 0L).forecast!!
        // A missing amount is skipped, a repeated time kept once, an unreadable time dropped,
        // and a missing snowfall is none.
        assertEquals(
            listOf(
                QuarterHour(LocalDateTime.parse("2026-12-10T18:15"), 0.0, 0.0),
                QuarterHour(LocalDateTime.parse("2026-12-10T18:30"), 0.5, 0.14),
                QuarterHour(LocalDateTime.parse("2026-12-10T19:00"), 0.3, 0.0),
            ),
            f.quarterHours,
        )
    }

    @Test
    fun `a missing or malformed minutely_15 costs only the rain line`() {
        val base = """{"current":{"time":"2026-12-10T18:00","temperature_2m":7,"weather_code":3},"hourly":{"time":[]},"daily":{"time":[]}"""
        assertEquals(emptyList<QuarterHour>(), OpenMeteo.parseReading("$base}", 0L).forecast!!.quarterHours)
        assertEquals(emptyList<QuarterHour>(), OpenMeteo.parseReading("""$base,"minutely_15":{"time":"x"}}""", 0L).forecast!!.quarterHours)
        assertEquals(emptyList<QuarterHour>(), OpenMeteo.parseReading("""$base,"minutely_15":[1,2]}""", 0L).forecast!!.quarterHours)
        assertEquals(emptyList<QuarterHour>(), OpenMeteo.parseReading("""$base,"minutely_15":{"time":["2026-12-10T18:15"]}}""", 0L).forecast!!.quarterHours)
    }

    @Test
    fun `the url asks for 15-minute precipitation in the same request`() {
        val url = OpenMeteo.forecastUrl(WeatherLocation("X", "X", 1.0, 2.0))
        assertTrue(url, "&minutely_15=precipitation,snowfall&forecast_minutely_15=16&" in url)
        assertTrue(url, url.startsWith("https://api.open-meteo.com/v1/forecast?latitude=1.00&longitude=2.00&"))
    }

    @Test
    fun `quarter hours survive the cache, and an older cache without them still reads`() {
        val f = forecast(0.0, 0.3, 0.0, snowCm = 0.2)
        assertEquals(f, WeatherForecast.decode(f.encode()))
        val old = WeatherForecast.decode("""{"v":1,"o":0,"h":[],"d":[]}""")!!
        assertEquals(emptyList<QuarterHour>(), old.quarterHours)
    }

    // --- Starting and stopping ---

    @Test
    fun `rain starting within two hours`() {
        // Dry until the quarter hour from 18:30: 25 minutes from 18:05.
        assertEquals(RainSoon(Starting, Rain, 25), pick(forecast(0.0, 0.0, 0.5, 0.5)))
        // The next quarter hour: from 18:15, 10 minutes.
        assertEquals(RainSoon(Starting, Rain, 10), pick(forecast(0.0, 0.4)))
        // From 19:45, 100 minutes: past an hour, to the nearest 15.
        assertEquals(RainSoon(Starting, Rain, 105), pick(forecast(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.4)))
        // From 20:15: more than two hours off.
        assertNull(pick(forecast(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.4)))
        // All dry.
        assertNull(pick(forecast(0.0, 0.0, 0.0, 0.0)))
    }

    @Test
    fun `a trace of rain isn't rain`() {
        assertNull(pick(forecast(0.0, 0.1, 0.1, 0.0)))
        // Drizzling a trace now, proper rain from 18:15: that's starting.
        assertEquals(RainSoon(Starting, Rain, 10), pick(forecast(0.1, 0.3)))
    }

    @Test
    fun `rain stopping needs half an hour dry`() {
        // Raining now; dry from 18:30 on.
        assertEquals(RainSoon(Stopping, Rain, 25), pick(forecast(0.6, 0.4, 0.0, 0.0, 0.0)))
        // A 15-minute lull isn't stopping; the half hour from 18:45 is.
        assertEquals(RainSoon(Stopping, Rain, 40), pick(forecast(0.6, 0.0, 0.5, 0.0, 0.0)))
        // Raining throughout: nothing to say (the weather chip says it's raining).
        assertNull(pick(forecast(0.6, 0.6, 0.6, 0.6, 0.6)))
        // A single dry quarter hour at the end of the data isn't enough to say it stops.
        assertNull(pick(forecast(0.6, 0.6, 0.0)))
    }

    @Test
    fun `snow when most of it is snow`() {
        // 0.14 cm of snow is 0.2 mm of water: all of 0.2 mm.
        assertEquals(RainSoon(Starting, Snow, 10), pick(forecast(0.0, 0.2, snowCm = 0.14)))
        // A little snow in a lot of rain is rain.
        assertEquals(RainSoon(Starting, Rain, 10), pick(forecast(0.0, 2.0, snowCm = 0.1)))
        assertEquals(RainSoon(Stopping, Snow, 10), pick(forecast(0.5, 0.0, 0.0, snowCm = 0.5)))
    }

    @Test
    fun `minutes are rounded and never under five`() {
        assertEquals(5, RainSoonRule.shownMinutes(60_000L))
        assertEquals(5, RainSoonRule.shownMinutes(7 * 60_000L))
        assertEquals(10, RainSoonRule.shownMinutes(8 * 60_000L))
        assertEquals(60, RainSoonRule.shownMinutes(60 * 60_000L))
        assertEquals(60, RainSoonRule.shownMinutes(67 * 60_000L))
        assertEquals(75, RainSoonRule.shownMinutes(68 * 60_000L))
        // Inside the first quarter hour, the line counts down with the clock.
        val f = forecast(0.0, 0.0, 0.5)
        assertEquals(RainSoon(Starting, Rain, 20), pick(f, at = millisAt("2026-12-10T18:12")))
        assertEquals(RainSoon(Starting, Rain, 10), pick(f, at = millisAt("2026-12-10T18:20")))
    }

    // --- Hysteresis ---

    @Test
    fun `a starting line is kept on looser terms`() {
        // Forecast wobbles from 0.2 to 0.1 mm: not enough to start a line, enough to keep one.
        val weak = forecast(0.0, 0.0, 0.1, 0.1)
        assertNull(pick(weak))
        assertEquals(RainSoon(Starting, Rain, 25), pick(weak, previous = Starting))
        // But not to keep a stopping line as starting.
        assertNull(pick(weak, previous = Stopping))
        // The horizon too: from 20:15 (130 minutes) keeps a line but doesn't start one.
        val far = forecast(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.4)
        assertNull(pick(far))
        assertEquals(RainSoon(Starting, Rain, 135), pick(far, previous = Starting))
        assertNull(pick(far, previous = Stopping))
    }

    @Test
    fun `a stopping line is kept on looser terms`() {
        // Easing to 0.1 mm now: still raining for a line already saying it stops (rather than
        // the line going away and coming back as the amounts wobble).
        val easing = forecast(0.1, 0.1, 0.0, 0.0)
        assertNull(pick(easing))
        assertEquals(RainSoon(Stopping, Rain, 10), pick(easing, previous = Stopping))
        // A dry spell with traces of 0.1 mm keeps the line, but doesn't start one.
        val traces = forecast(0.6, 0.1, 0.1, 0.6)
        assertNull(pick(traces))
        assertEquals(RainSoon(Stopping, Rain, 10), pick(traces, previous = Stopping))
    }

    @Test
    fun `old readings, gaps and the end of the data say nothing`() {
        val f = forecast(0.0, 0.0, 0.5)
        // An hour-old reading is still used; older isn't.
        assertEquals(RainSoon(Starting, Rain, 25), RainSoonRule.pick(f, now - RainSoonRule.MAX_AGE_MS, now, null))
        assertNull(RainSoonRule.pick(f, now - RainSoonRule.MAX_AGE_MS - 1, now, null))
        // A reading from the future (clock moved back).
        assertNull(RainSoonRule.pick(f, now + 60_000L, now, null))
        // No quarter hour for now: before the data or after it.
        assertNull(RainSoonRule.describe(f, millisAt("2026-12-10T17:59"), null))
        assertNull(RainSoonRule.describe(f, millisAt("2026-12-10T18:45"), null))
        // Rain only after a gap in the data isn't counted.
        val start = LocalDateTime.parse("2026-12-10T18:15")
        val gap = WeatherForecast(-8 * 3600, emptyList(), emptyList(), listOf(QuarterHour(start, 0.0, 0.0), QuarterHour(start.plusMinutes(30), 0.5, 0.0)))
        assertNull(pick(gap))
        assertNull(pick(WeatherForecast(0, emptyList(), emptyList())))
    }

    @Test
    fun `refreshes sooner only while a line shows or could`() {
        assertTrue(RainSoonRule.changesSoon(forecast(0.0, 0.0, 0.5), now))
        assertTrue(RainSoonRule.changesSoon(forecast(0.0, 0.1), now)) // a trace: could show
        assertFalse(RainSoonRule.changesSoon(forecast(0.0, 0.0, 0.0, 0.0), now))
        assertFalse(RainSoonRule.changesSoon(forecast(0.6, 0.6, 0.6, 0.6), now))
        val w = CurrentWeather(5.0, WeatherCondition.Rain, false, fetchedAtMillis = 0L)
        val soon = WeatherCachePolicy.REFRESH_SOON_AFTER_MS
        assertFalse(WeatherCachePolicy.isStale(w, soon - 1, refreshAfter = soon))
        assertTrue(WeatherCachePolicy.isStale(w, soon, refreshAfter = soon))
        assertFalse(WeatherCachePolicy.isStale(w, soon))
        assertEquals(soon, WeatherCachePolicy.nextCheckDelay(w, lastAttemptMillis = 0L, nowMillis = 0L, refreshAfter = soon))
    }

    // --- Tomorrow ---

    @Test
    fun `tomorrow shows in the evening at the place`() {
        val tomorrow = DayForecast(LocalDate.parse("2026-12-11"), 2.0, 9.0, WeatherCondition.Rain, 60)
        val f = forecast(days = listOf(DayForecast(LocalDate.parse("2026-12-10"), 1.0, 8.0, WeatherCondition.Clear, null), tomorrow))
        assertNull(TomorrowRule.pick(f, millisAt("2026-12-10T17:59")))
        assertEquals(tomorrow, TomorrowRule.pick(f, millisAt("2026-12-10T18:00")))
        assertEquals(tomorrow, TomorrowRule.pick(f, millisAt("2026-12-10T23:59")))
        // After midnight it's a new day: tomorrow is the 12th, not in the forecast.
        assertNull(TomorrowRule.pick(f, millisAt("2026-12-11T00:00")))
        assertNull(TomorrowRule.pick(f, millisAt("2026-12-11T19:00")))
        // The place's evening, not UTC's: 18:00 at UTC-8 is 02:00 UTC.
        assertEquals(tomorrow, TomorrowRule.pick(f, LocalDateTime.parse("2026-12-11T02:00").toInstant(ZoneOffset.UTC).toEpochMilli()))
    }
}
