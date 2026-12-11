package art.calebstew.launcher.data.glance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class WeatherForecastTest {
    /** A trimmed `/v1/forecast` response for a place at UTC-8, fetched at 09:15 local. */
    private val response = """
        {"latitude":45.52,"longitude":-122.67,"utc_offset_seconds":-28800,"timezone":"America/Los_Angeles",
         "current":{"time":"2026-12-08T09:15","interval":900,"temperature_2m":7.4,"weather_code":61,"is_day":1},
         "hourly_units":{"time":"iso8601","temperature_2m":"°C"},
         "hourly":{
           "time":["2026-12-08T07:00","2026-12-08T08:00","2026-12-08T09:00","2026-12-08T10:00","2026-12-08T11:00","2026-12-08T12:00"],
           "temperature_2m":[5.0,6.1,7.2,8.4,null,9.6],
           "weather_code":[3,3,61,63,61,2],
           "is_day":[0,1,1,1,1,1],
           "precipitation_probability":[10,20,80,65,40,null]
         },
         "daily":{
           "time":["2026-12-08","2026-12-09","2026-12-10"],
           "weather_code":[61,3,71],
           "temperature_2m_max":[10.2,8.0,1.5],
           "temperature_2m_min":[4.1,2.9,-3.2],
           "precipitation_probability_max":[85,5,null]
         }}
    """.trimIndent()

    private val offset = ZoneOffset.ofHours(-8)

    private fun millisAt(local: String): Long = LocalDateTime.parse(local).toInstant(offset).toEpochMilli()

    @Test
    fun `parses current conditions and the forecast from one response`() {
        val r = OpenMeteo.parseReading(response, fetchedAtMillis = 42L)
        assertEquals(7.4, r.current.temperatureC, 0.0)
        assertEquals(42L, r.current.fetchedAtMillis)
        val f = r.forecast!!
        assertEquals(-28800, f.utcOffsetSeconds)
        // Hours before the current one are dropped; the hour with no temperature is skipped.
        assertEquals(
            listOf("2026-12-08T09:00", "2026-12-08T10:00", "2026-12-08T12:00"),
            f.hours.map { it.time.toString() },
        )
        assertEquals(HourForecast(LocalDateTime.parse("2026-12-08T09:00"), 7.2, WeatherCondition.Rain, true, 80), f.hours[0])
        assertNull(f.hours[2].precipitationChance)
        assertEquals(WeatherCondition.PartlyCloudy, f.hours[2].condition)
        assertEquals(3, f.days.size)
        assertEquals(DayForecast(LocalDate.parse("2026-12-10"), -3.2, 1.5, WeatherCondition.Snow, null), f.days[2])
        assertEquals(85, f.days[0].precipitationChance)
    }

    @Test
    fun `a response without a forecast still gives the current reading`() {
        val r = OpenMeteo.parseReading("""{"current":{"temperature_2m":3,"weather_code":0,"is_day":0}}""", 0L)
        assertEquals(WeatherCondition.Clear, r.current.condition)
        assertNull(r.forecast)
    }

    @Test
    fun `a malformed forecast is dropped, not the reading`() {
        val json = """{"current":{"temperature_2m":3,"weather_code":0,"is_day":1},"hourly":{"time":["not a time"]},"daily":{}}"""
        val r = OpenMeteo.parseReading(json, 0L)
        assertEquals(3.0, r.current.temperatureC, 0.0)
        assertNull(r.forecast)
    }

    @Test
    fun `keeps at most a day of hours`() {
        val start = LocalDateTime.parse("2026-12-08T00:00")
        val times = (0 until 48).joinToString(",") { "\"${start.plusHours(it.toLong())}\"" }
        val temps = (0 until 48).joinToString(",") { "1.0" }
        val codes = (0 until 48).joinToString(",") { "0" }
        val json = """{"current":{"time":"2026-12-08T00:00","temperature_2m":1,"weather_code":0},
            "hourly":{"time":[$times],"temperature_2m":[$temps],"weather_code":[$codes]},
            "daily":{"time":[],"weather_code":[]}}"""
        val f = OpenMeteo.parseReading(json, 0L).forecast!!
        assertEquals(OpenMeteo.FORECAST_HOURS, f.hours.size)
        assertTrue(f.hours.all { it.isDay }) // no is_day: daytime
    }

    @Test
    fun `forecast url asks for hours and days in the same request`() {
        val url = OpenMeteo.forecastUrl(WeatherLocation("X", "X", 1.0, 2.0))
        assertTrue(url, "current=temperature_2m,weather_code,is_day&" in url)
        assertTrue(url, "&hourly=temperature_2m,weather_code,is_day,precipitation_probability&" in url)
        assertTrue(url, "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&" in url)
        assertTrue(url, "&forecast_days=7&" in url)
        assertTrue(url, url.endsWith("&timezone=auto"))
    }

    @Test
    fun `upcoming hours and days follow the place's clock`() {
        val f = OpenMeteo.parseReading(response, 0L).forecast!!
        // 09:30 there: the 09:00 hour is still on.
        assertEquals(3, f.upcomingHours(millisAt("2026-12-08T09:30")).size)
        // 10:00 there: it's over.
        assertEquals("2026-12-08T10:00", f.upcomingHours(millisAt("2026-12-08T10:00")).first().time.toString())
        assertEquals(1, f.upcomingHours(millisAt("2026-12-08T09:30"), limit = 1).size)
        assertEquals(LocalDate.parse("2026-12-08"), f.today(millisAt("2026-12-08T23:59")))
        assertEquals(3, f.upcomingDays(millisAt("2026-12-08T23:59")).size)
        // Past midnight there (08:00 UTC), today's entry goes.
        assertEquals(LocalDate.parse("2026-12-09"), f.upcomingDays(millisAt("2026-12-09T00:00")).first().date)
    }

    @Test
    fun `the cached form reads back the same`() {
        val f = OpenMeteo.parseReading(response, 0L).forecast!!
        assertEquals(f, WeatherForecast.decode(f.encode()))
        val empty = WeatherForecast(3600, emptyList(), emptyList())
        assertEquals(empty, WeatherForecast.decode(empty.encode()))
    }

    @Test
    fun `an unreadable cache is no forecast`() {
        assertNull(WeatherForecast.decode(null))
        assertNull(WeatherForecast.decode(""))
        assertNull(WeatherForecast.decode("{"))
        assertNull(WeatherForecast.decode("""{"v":99,"o":0,"h":[],"d":[]}"""))
        assertNull(WeatherForecast.decode("""{"v":1,"o":0,"h":[{"t":"2026-12-08T09:00","c":1,"w":"Hail","d":true}],"d":[]}"""))
    }

    @Test
    fun `a repeated hour appears once and an impossible offset is no forecast`() {
        val json = """{"current":{"time":"2026-12-08T09:00","temperature_2m":1,"weather_code":0},
            "hourly":{"time":["2026-12-08T09:00","2026-12-08T09:00","2026-12-08T10:00"],"temperature_2m":[1,2,3],"weather_code":[0,0,0]},
            "daily":{"time":[]}}"""
        val f = OpenMeteo.parseReading(json, 0L).forecast!!
        assertEquals(listOf("2026-12-08T09:00", "2026-12-08T10:00"), f.hours.map { it.time.toString() })
        val twice = HourForecast(LocalDateTime.parse("2026-12-08T09:00"), 1.0, WeatherCondition.Clear, true, null)
        assertEquals(1, WeatherForecast(0, listOf(twice, twice), emptyList()).upcomingHours(0L).size)
        assertNull(OpenMeteo.parseReading(json.replace("{\"current\"", "{\"utc_offset_seconds\":999999,\"current\""), 0L).forecast)
        assertNull(WeatherForecast.decode("""{"v":1,"o":999999,"h":[],"d":[]}"""))
    }

    @Test
    fun `only a chance of precipitation worth mentioning is shown`() {
        assertNull(WeatherForecast.shownChance(null))
        assertNull(WeatherForecast.shownChance(0))
        assertNull(WeatherForecast.shownChance(9))
        assertEquals(10, WeatherForecast.shownChance(10))
        assertEquals(100, WeatherForecast.shownChance(100))
        assertNull(WeatherForecast.shownChance(120))
    }
}
