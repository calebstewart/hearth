package art.calebstew.launcher.data.glance

import art.calebstew.launcher.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherTest {
    @Test
    fun `parses an Open-Meteo current-weather response`() {
        val json = """
            {"latitude":45.52,"longitude":-122.67,"generationtime_ms":0.05,"utc_offset_seconds":-28800,
             "timezone":"America/Los_Angeles","timezone_abbreviation":"GMT-8","elevation":12.0,
             "current_units":{"time":"iso8601","interval":"seconds","temperature_2m":"°C","weather_code":"wmo code","is_day":""},
             "current":{"time":"2026-12-08T09:15","interval":900,"temperature_2m":7.4,"weather_code":61,"is_day":1}}
        """.trimIndent()
        val w = OpenMeteo.parseForecast(json, fetchedAtMillis = 1234L)
        assertEquals(7.4, w.temperatureC, 0.0001)
        assertEquals(WeatherCondition.Rain, w.condition)
        assertTrue(w.isDay)
        assertEquals(1234L, w.fetchedAtMillis)
    }

    @Test
    fun `night and integer temperatures parse`() {
        val json = """{"current":{"temperature_2m":-3,"weather_code":0,"is_day":0}}"""
        val w = OpenMeteo.parseForecast(json, 0L)
        assertEquals(-3.0, w.temperatureC, 0.0)
        assertEquals(WeatherCondition.Clear, w.condition)
        assertFalse(w.isDay)
    }

    @Test(expected = org.json.JSONException::class)
    fun `an error response throws`() {
        OpenMeteo.parseForecast("""{"error":true,"reason":"Latitude must be in range"}""", 0L)
    }

    @Test
    fun `parses geocoding results with disambiguating detail`() {
        val json = """
            {"results":[
              {"id":5746545,"name":"Portland","latitude":45.52345,"longitude":-122.67621,"country_code":"US",
               "admin1":"Oregon","country":"United States"},
              {"id":2643743,"name":"London","latitude":51.50853,"longitude":-0.12574,"country":"United Kingdom",
               "admin1":"England"},
              {"id":1,"name":"Monaco","latitude":43.73,"longitude":7.42,"country":"Monaco"}
            ],"generationtime_ms":0.6}
        """.trimIndent()
        val places = OpenMeteo.parseGeocoding(json)
        assertEquals(3, places.size)
        assertEquals(WeatherLocation("Portland", "Portland, Oregon, United States", 45.52345, -122.67621), places[0])
        assertEquals("London, England, United Kingdom", places[1].detail)
        // Missing admin1 and a country equal to the name don't repeat or leave gaps.
        assertEquals("Monaco", places[2].detail)
    }

    @Test
    fun `no geocoding matches is an empty list`() {
        assertEquals(emptyList<WeatherLocation>(), OpenMeteo.parseGeocoding("""{"generationtime_ms":0.3}"""))
    }

    @Test
    fun `forecast url rounds coordinates and asks for current conditions`() {
        val url = OpenMeteo.forecastUrl(WeatherLocation("X", "X", 45.523456, -122.676219))
        assertTrue(url, url.startsWith("https://api.open-meteo.com/v1/forecast?"))
        assertTrue(url, "latitude=45.52&longitude=-122.68" in url)
        assertTrue(url, "current=temperature_2m,weather_code,is_day" in url)
    }

    @Test
    fun `geocoding url encodes the query`() {
        val url = OpenMeteo.geocodingUrl(" São Paulo ", "pt")
        assertTrue(url, "name=S%C3%A3o+Paulo&" in url)
        assertTrue(url, "language=pt" in url)
    }

    @Test
    fun `maps WMO codes to conditions`() {
        val expected = mapOf(
            0 to WeatherCondition.Clear,
            1 to WeatherCondition.Clear,
            2 to WeatherCondition.PartlyCloudy,
            3 to WeatherCondition.Cloudy,
            45 to WeatherCondition.Fog,
            48 to WeatherCondition.Fog,
            51 to WeatherCondition.Drizzle,
            57 to WeatherCondition.Drizzle,
            61 to WeatherCondition.Rain,
            67 to WeatherCondition.Rain,
            80 to WeatherCondition.Rain,
            82 to WeatherCondition.Rain,
            71 to WeatherCondition.Snow,
            77 to WeatherCondition.Snow,
            86 to WeatherCondition.Snow,
            95 to WeatherCondition.Thunderstorm,
            99 to WeatherCondition.Thunderstorm,
            42 to WeatherCondition.Cloudy, // unknown codes fall back to something neutral
        )
        expected.forEach { (code, condition) -> assertEquals("code $code", condition, WeatherCondition.fromWmoCode(code)) }
    }

    @Test
    fun `formats temperature in either unit`() {
        val c = R.string.temperature_celsius
        val f = R.string.temperature_fahrenheit
        assertEquals(DisplayTemperature(7, c), displayTemperature(7.4, fahrenheit = false))
        assertEquals(DisplayTemperature(8, c), displayTemperature(7.5, fahrenheit = false))
        assertEquals(DisplayTemperature(45, f), displayTemperature(7.4, fahrenheit = true))
        assertEquals(DisplayTemperature(-3, c), displayTemperature(-3.4, fahrenheit = false))
        // Not "-0": a negative reading that rounds to zero shows as 0.
        assertEquals(DisplayTemperature(0, c), displayTemperature(-0.4, fahrenheit = false))
        assertEquals(DisplayTemperature(32, f), displayTemperature(0.0, fahrenheit = true))
    }

    private fun reading(at: Long) = CurrentWeather(10.0, WeatherCondition.Clear, true, at)

    @Test
    fun `cache goes stale after the refresh interval and is hidden after the max age`() {
        val now = 10_000_000_000L
        val p = WeatherCachePolicy
        assertTrue(p.isStale(null, now))
        assertFalse(p.isStale(reading(now - p.REFRESH_AFTER_MS + 1), now))
        assertTrue(p.isStale(reading(now - p.REFRESH_AFTER_MS), now))

        assertFalse(p.isDisplayable(null, now))
        assertTrue(p.isDisplayable(reading(now - p.MAX_AGE_MS + 1), now))
        assertFalse(p.isDisplayable(reading(now - p.MAX_AGE_MS), now))
    }

    @Test
    fun `a reading from the future (clock moved back) is stale and hidden`() {
        val now = 10_000_000_000L
        assertTrue(WeatherCachePolicy.isStale(reading(now + 60_000), now))
        assertFalse(WeatherCachePolicy.isDisplayable(reading(now + 60_000), now))
    }

    @Test
    fun `fetches when stale unless a recent attempt failed`() {
        val now = 10_000_000_000L
        val p = WeatherCachePolicy
        val stale = reading(now - p.REFRESH_AFTER_MS - 1)
        assertTrue(p.shouldFetch(null, lastAttemptMillis = 0L, nowMillis = now))
        assertTrue(p.shouldFetch(stale, lastAttemptMillis = now - p.RETRY_AFTER_MS, nowMillis = now))
        assertFalse(p.shouldFetch(stale, lastAttemptMillis = now - 1_000, nowMillis = now))
        assertFalse(p.shouldFetch(reading(now - 1_000), lastAttemptMillis = 0L, nowMillis = now))
        // An attempt "in the future" (clock moved back) doesn't block fetching forever.
        assertTrue(p.shouldFetch(stale, lastAttemptMillis = now + 60_000, nowMillis = now))
    }

    @Test
    fun `next check is when the cache goes stale or the retry wait ends`() {
        val now = 10_000_000_000L
        val p = WeatherCachePolicy
        assertEquals(p.REFRESH_AFTER_MS - 5 * 60_000L, p.nextCheckDelay(reading(now - 5 * 60_000L), now - 5 * 60_000L, now))
        assertEquals(p.RETRY_AFTER_MS - 1_000, p.nextCheckDelay(null, now - 1_000, now))
        // Never a busy loop.
        assertEquals(60_000L, p.nextCheckDelay(null, 0L, now))
    }
}
