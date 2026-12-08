package art.calebstew.launcher.data.glance

import androidx.annotation.StringRes
import art.calebstew.launcher.R
import org.json.JSONObject
import kotlin.math.roundToInt

/** Simplified sky conditions, enough to pick a glyph. */
enum class WeatherCondition(@StringRes val label: Int) {
    Clear(R.string.weather_clear),
    PartlyCloudy(R.string.weather_partly_cloudy),
    Cloudy(R.string.weather_cloudy),
    Fog(R.string.weather_fog),
    Drizzle(R.string.weather_drizzle),
    Rain(R.string.weather_rain),
    Snow(R.string.weather_snow),
    Thunderstorm(R.string.weather_thunderstorm),
    ;

    companion object {
        /** WMO weather interpretation codes, as returned in Open-Meteo's `weather_code`. */
        fun fromWmoCode(code: Int): WeatherCondition = when (code) {
            0, 1 -> Clear // clear sky, mainly clear
            2 -> PartlyCloudy
            3 -> Cloudy
            45, 48 -> Fog
            51, 53, 55, 56, 57 -> Drizzle // incl. freezing drizzle
            61, 63, 65, 66, 67, 80, 81, 82 -> Rain // rain, freezing rain, showers
            71, 73, 75, 77, 85, 86 -> Snow // snow, snow grains, snow showers
            95, 96, 99 -> Thunderstorm
            else -> Cloudy
        }
    }
}

/** A weather location chosen by the user in settings. */
data class WeatherLocation(
    /** Short name for the home screen, e.g. "Portland". */
    val name: String,
    /** Disambiguated name for settings, e.g. "Portland, Oregon, United States". */
    val detail: String,
    val latitude: Double,
    val longitude: Double,
)

/** Current conditions. Temperature is always stored in Celsius and converted for display. */
data class CurrentWeather(
    val temperatureC: Double,
    val condition: WeatherCondition,
    val isDay: Boolean,
    /** When we fetched it (epoch millis), for cache staleness. */
    val fetchedAtMillis: Long,
)

enum class TemperatureUnit(@StringRes val label: Int) {
    Auto(R.string.temperature_unit_auto),
    Celsius(R.string.temperature_unit_celsius),
    Fahrenheit(R.string.temperature_unit_fahrenheit),
}

/** A temperature as shown: whole degrees in the chosen unit, with its string resource. */
data class DisplayTemperature(val degrees: Int, @StringRes val format: Int)

/** [celsius] rounded to whole degrees C or F, and the format for "12°C" or "54°F". */
fun displayTemperature(celsius: Double, fahrenheit: Boolean): DisplayTemperature {
    val value = if (fahrenheit) celsius * 9.0 / 5.0 + 32.0 else celsius
    val format = if (fahrenheit) R.string.temperature_fahrenheit else R.string.temperature_celsius
    return DisplayTemperature(value.roundToInt(), format)
}

/** When the cached weather should be refreshed or hidden. */
object WeatherCachePolicy {
    /** Refresh once the cached reading is this old (Open-Meteo updates every 15 minutes). */
    const val REFRESH_AFTER_MS = 30 * 60_000L

    /** After a failed fetch, wait this long before trying again. */
    const val RETRY_AFTER_MS = 10 * 60_000L

    /** Older readings are hidden rather than shown as if current. */
    const val MAX_AGE_MS = 3 * 60 * 60_000L

    fun isStale(weather: CurrentWeather?, nowMillis: Long): Boolean =
        weather == null || age(weather, nowMillis) >= REFRESH_AFTER_MS

    fun isDisplayable(weather: CurrentWeather?, nowMillis: Long): Boolean =
        weather != null && age(weather, nowMillis) < MAX_AGE_MS

    /** Whether to fetch now, given the cache and the last attempt (successful or not). */
    fun shouldFetch(weather: CurrentWeather?, lastAttemptMillis: Long, nowMillis: Long): Boolean =
        isStale(weather, nowMillis) && !recently(lastAttemptMillis, nowMillis, RETRY_AFTER_MS)

    /** Millis until [shouldFetch] could next become true. */
    fun nextCheckDelay(weather: CurrentWeather?, lastAttemptMillis: Long, nowMillis: Long): Long {
        val untilStale = if (weather == null) 0L else REFRESH_AFTER_MS - age(weather, nowMillis)
        val untilRetry = lastAttemptMillis + RETRY_AFTER_MS - nowMillis
        return maxOf(untilStale, untilRetry, MIN_CHECK_MS)
    }

    // A clock that moved backwards counts as stale rather than "fresh for a very long time".
    private fun age(weather: CurrentWeather, nowMillis: Long): Long =
        (nowMillis - weather.fetchedAtMillis).let { if (it < 0) Long.MAX_VALUE else it }

    private fun recently(thenMillis: Long, nowMillis: Long, window: Long): Boolean =
        thenMillis in (nowMillis - window + 1)..nowMillis

    private const val MIN_CHECK_MS = 60_000L
}

/** Open-Meteo request URLs and response parsing. No API key is needed. */
object OpenMeteo {
    fun forecastUrl(location: WeatherLocation): String =
        "https://api.open-meteo.com/v1/forecast" +
            "?latitude=${coord(location.latitude)}&longitude=${coord(location.longitude)}" +
            "&current=temperature_2m,weather_code,is_day&timezone=auto"

    fun geocodingUrl(query: String, language: String): String =
        "https://geocoding-api.open-meteo.com/v1/search" +
            "?name=${java.net.URLEncoder.encode(query.trim(), "UTF-8")}" +
            "&count=$GEOCODING_RESULTS&language=${java.net.URLEncoder.encode(language, "UTF-8")}&format=json"

    /** Parse a `/v1/forecast` response requested with [forecastUrl]. */
    fun parseForecast(json: String, fetchedAtMillis: Long): CurrentWeather {
        val current = JSONObject(json).getJSONObject("current")
        return CurrentWeather(
            temperatureC = current.getDouble("temperature_2m"),
            condition = WeatherCondition.fromWmoCode(current.getInt("weather_code")),
            isDay = current.optInt("is_day", 1) == 1,
            fetchedAtMillis = fetchedAtMillis,
        )
    }

    /** Parse a geocoding search response. A search with no matches has no `results` key. */
    fun parseGeocoding(json: String): List<WeatherLocation> {
        val results = JSONObject(json).optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).map { i ->
            val r = results.getJSONObject(i)
            val name = r.getString("name")
            val detail = listOf(name, r.optString("admin1"), r.optString("country"))
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")
            WeatherLocation(name, detail, r.getDouble("latitude"), r.getDouble("longitude"))
        }
    }

    // Two decimals is ~1 km: plenty for weather, and doesn't send a precise location.
    private fun coord(value: Double): String = String.format(java.util.Locale.ROOT, "%.2f", value)

    private const val GEOCODING_RESULTS = 8
}
