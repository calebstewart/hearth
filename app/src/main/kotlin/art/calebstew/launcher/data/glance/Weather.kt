package art.calebstew.launcher.data.glance

import androidx.annotation.StringRes
import art.calebstew.launcher.R
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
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

/** What one forecast request returns: the current conditions and, normally, the forecast. */
data class WeatherReading(val current: CurrentWeather, val forecast: WeatherForecast?)

/** One hour of forecast, starting at [time] (local to the place). */
data class HourForecast(
    val time: LocalDateTime,
    val temperatureC: Double,
    val condition: WeatherCondition,
    val isDay: Boolean,
    /** Chance of precipitation in percent, if the model gives one. */
    val precipitationChance: Int?,
)

/** One day of forecast, [date] local to the place. */
data class DayForecast(
    val date: LocalDate,
    val minC: Double,
    val maxC: Double,
    val condition: WeatherCondition,
    val precipitationChance: Int?,
)

/**
 * Precipitation over one 15 minutes, the quarter hour *ending* at [end] (local to the place):
 * Open-Meteo's `minutely_15` amounts are sums over the preceding 15 minutes.
 */
data class QuarterHour(
    val end: LocalDateTime,
    /** Rain, showers and snow (as water), in mm. */
    val precipitationMm: Double,
    /** Snow, in cm (Open-Meteo: 7 cm of snow is about 10 mm of water). */
    val snowfallCm: Double,
)

/**
 * The hourly and daily forecast that comes with each reading (same request, same cache), for
 * the forecast sheet and the evening's "Tomorrow" chip, and the next few hours of 15-minute
 * precipitation ([quarterHours]) for "Rain starting in ~15 min" ([RainSoonRule]). Times are
 * the place's local times; [utcOffsetSeconds] is the place's offset when fetched, to tell
 * which of them have passed.
 */
data class WeatherForecast(
    val utcOffsetSeconds: Int,
    val hours: List<HourForecast>,
    val days: List<DayForecast>,
    val quarterHours: List<QuarterHour> = emptyList(),
) {
    init {
        // Fail here, inside the parse or decode (which then give no forecast), not in the sheet.
        ZoneOffset.ofTotalSeconds(utcOffsetSeconds)
    }

    internal val offset: ZoneOffset get() = ZoneOffset.ofTotalSeconds(utcOffsetSeconds)

    /**
     * Hours not yet over at [nowMillis], at most [limit], each time once: the sheet keys its
     * row by time, and a repeated key would crash it.
     */
    fun upcomingHours(nowMillis: Long, limit: Int = OpenMeteo.FORECAST_HOURS): List<HourForecast> {
        val now = Instant.ofEpochMilli(nowMillis)
        return hours.filter { it.time.plusHours(1).toInstant(offset) > now }.distinctBy { it.time }.take(limit)
    }

    /** The place's date at [nowMillis]. */
    fun today(nowMillis: Long): LocalDate = Instant.ofEpochMilli(nowMillis).atOffset(offset).toLocalDate()

    /** Today (at the place) and the days after it. */
    fun upcomingDays(nowMillis: Long): List<DayForecast> {
        val today = today(nowMillis)
        return days.filter { it.date >= today }
    }

    /** For the cache: a compact JSON form that [decode] reads back. */
    fun encode(): String {
        val h = JSONArray()
        hours.forEach { x ->
            h.put(
                JSONObject().put("t", x.time.toString()).put("c", x.temperatureC).put("w", x.condition.name).put("d", x.isDay)
                    .apply { x.precipitationChance?.let { put("p", it) } },
            )
        }
        val d = JSONArray()
        days.forEach { x ->
            d.put(
                JSONObject().put("t", x.date.toString()).put("lo", x.minC).put("hi", x.maxC).put("w", x.condition.name)
                    .apply { x.precipitationChance?.let { put("p", it) } },
            )
        }
        val m = JSONArray()
        quarterHours.forEach { x -> m.put(JSONObject().put("t", x.end.toString()).put("p", x.precipitationMm).put("s", x.snowfallCm)) }
        return JSONObject().put("v", CODEC_VERSION).put("o", utcOffsetSeconds).put("h", h).put("d", d).put("m", m).toString()
    }

    companion object {
        // "m" (the quarter hours) came later without a new version: it's optional both ways
        // (a cache without it decodes with none, and older builds ignore it).
        private const val CODEC_VERSION = 1

        /** Read back [encode]'s form; null for anything else (another version, corruption). */
        fun decode(text: String?): WeatherForecast? {
            if (text == null) return null
            return runCatching {
                val o = JSONObject(text)
                if (o.optInt("v") != CODEC_VERSION) return null
                val h = o.getJSONArray("h")
                val hours = (0 until h.length()).map { i ->
                    val x = h.getJSONObject(i)
                    HourForecast(
                        time = LocalDateTime.parse(x.getString("t")),
                        temperatureC = x.getDouble("c"),
                        condition = WeatherCondition.valueOf(x.getString("w")),
                        isDay = x.getBoolean("d"),
                        precipitationChance = if (x.has("p")) x.getInt("p") else null,
                    )
                }
                val d = o.getJSONArray("d")
                val days = (0 until d.length()).map { i ->
                    val x = d.getJSONObject(i)
                    DayForecast(
                        date = LocalDate.parse(x.getString("t")),
                        minC = x.getDouble("lo"),
                        maxC = x.getDouble("hi"),
                        condition = WeatherCondition.valueOf(x.getString("w")),
                        precipitationChance = if (x.has("p")) x.getInt("p") else null,
                    )
                }
                val m = o.optJSONArray("m")
                val quarterHours = if (m == null) emptyList() else (0 until m.length()).map { i ->
                    val x = m.getJSONObject(i)
                    QuarterHour(LocalDateTime.parse(x.getString("t")), x.getDouble("p"), x.getDouble("s"))
                }
                WeatherForecast(o.getInt("o"), hours, days, quarterHours)
            }.getOrNull()
        }

        /** The chance of precipitation worth showing, or null: under 10% says nothing, as in Google's forecast. */
        fun shownChance(percent: Int?): Int? = percent?.takeIf { it in MIN_SHOWN_CHANCE..100 }

        private const val MIN_SHOWN_CHANCE = 10
    }
}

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

    /**
     * ...or once it's this old while rain or snow may start or stop within the next couple of
     * hours ([RainSoonRule.changesSoon]): the countdown is only as good as the latest model
     * run, Open-Meteo's 15-minute data changes about this often, and at 30 minutes a reading
     * would be a whole "~30 min" out. Still only while home is visible, and only then.
     */
    const val REFRESH_SOON_AFTER_MS = 15 * 60_000L

    /** After a failed fetch, wait this long before trying again. */
    const val RETRY_AFTER_MS = 10 * 60_000L

    /** Older readings are hidden rather than shown as if current. */
    const val MAX_AGE_MS = 3 * 60 * 60_000L

    fun isStale(weather: CurrentWeather?, nowMillis: Long, refreshAfter: Long = REFRESH_AFTER_MS): Boolean =
        weather == null || age(weather, nowMillis) >= refreshAfter

    fun isDisplayable(weather: CurrentWeather?, nowMillis: Long): Boolean =
        weather != null && age(weather, nowMillis) < MAX_AGE_MS

    /** Whether to fetch now, given the cache and the last attempt (successful or not). */
    fun shouldFetch(weather: CurrentWeather?, lastAttemptMillis: Long, nowMillis: Long, refreshAfter: Long = REFRESH_AFTER_MS): Boolean =
        isStale(weather, nowMillis, refreshAfter) && !recently(lastAttemptMillis, nowMillis, RETRY_AFTER_MS)

    /** Millis until [shouldFetch] could next become true. */
    fun nextCheckDelay(weather: CurrentWeather?, lastAttemptMillis: Long, nowMillis: Long, refreshAfter: Long = REFRESH_AFTER_MS): Long {
        val untilStale = if (weather == null) 0L else refreshAfter - age(weather, nowMillis)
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
            "&current=temperature_2m,weather_code,is_day" +
            "&hourly=temperature_2m,weather_code,is_day,precipitation_probability" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&minutely_15=precipitation,snowfall&forecast_minutely_15=$FORECAST_QUARTER_HOURS" +
            "&forecast_days=$FORECAST_DAYS&timezone=auto"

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

    /**
     * Parse a `/v1/forecast` response requested with [forecastUrl]: the current conditions
     * (required: throws without them) and the forecast, which is left out (null) if missing or
     * malformed rather than costing the current reading.
     */
    fun parseReading(json: String, fetchedAtMillis: Long): WeatherReading {
        val current = parseForecast(json, fetchedAtMillis)
        return WeatherReading(current, runCatching { parseHoursAndDays(JSONObject(json)) }.getOrNull())
    }

    /**
     * The hourly and daily forecast. Times are local to the place (`timezone=auto`); hours
     * before the current one are dropped, and at most [FORECAST_HOURS] kept. Entries with a
     * missing temperature or code are skipped.
     */
    internal fun parseHoursAndDays(root: JSONObject): WeatherForecast {
        val offset = root.optInt("utc_offset_seconds", 0)
        val thisHour = root.optJSONObject("current")?.optString("time")
            ?.let { runCatching { LocalDateTime.parse(it).truncatedTo(ChronoUnit.HOURS) }.getOrNull() }
        val hourly = root.getJSONObject("hourly")
        val hourTimes = hourly.getJSONArray("time")
        val hours = (0 until hourTimes.length()).mapNotNull { i ->
            val time = LocalDateTime.parse(hourTimes.getString(i))
            if (thisHour != null && time < thisHour) return@mapNotNull null
            HourForecast(
                time = time,
                temperatureC = hourly.doubleAt("temperature_2m", i) ?: return@mapNotNull null,
                condition = WeatherCondition.fromWmoCode(hourly.intAt("weather_code", i) ?: return@mapNotNull null),
                isDay = (hourly.intAt("is_day", i) ?: 1) == 1,
                precipitationChance = hourly.intAt("precipitation_probability", i),
            )
        }.distinctBy { it.time }.take(FORECAST_HOURS)
        val daily = root.getJSONObject("daily")
        val dayTimes = daily.getJSONArray("time")
        val days = (0 until dayTimes.length()).mapNotNull { i ->
            DayForecast(
                date = LocalDate.parse(dayTimes.getString(i)),
                minC = daily.doubleAt("temperature_2m_min", i) ?: return@mapNotNull null,
                maxC = daily.doubleAt("temperature_2m_max", i) ?: return@mapNotNull null,
                condition = WeatherCondition.fromWmoCode(daily.intAt("weather_code", i) ?: return@mapNotNull null),
                precipitationChance = daily.intAt("precipitation_probability_max", i),
            )
        }
        // Optional, and on its own: without it there's just no "Rain starting in ~15 min".
        val quarterHours = runCatching { parseQuarterHours(root) }.getOrNull().orEmpty()
        return WeatherForecast(offset, hours, days, quarterHours)
    }

    /**
     * The 15-minute precipitation (`minutely_15`; the first is the quarter hour just past), in
     * time order, each quarter hour once. Entries without a time or an amount are skipped; a
     * missing snowfall counts as none.
     */
    internal fun parseQuarterHours(root: JSONObject): List<QuarterHour> {
        val m = root.optJSONObject("minutely_15") ?: return emptyList()
        val times = m.optJSONArray("time") ?: return emptyList()
        return (0 until times.length()).mapNotNull { i ->
            val end = runCatching { LocalDateTime.parse(times.getString(i)) }.getOrNull() ?: return@mapNotNull null
            val mm = m.doubleAt("precipitation", i)?.takeIf { it >= 0.0 } ?: return@mapNotNull null
            QuarterHour(end, mm, m.doubleAt("snowfall", i)?.takeIf { it >= 0.0 } ?: 0.0)
        }.distinctBy { it.end }.sortedBy { it.end }
    }

    /** Item [i] of the array [key], or null when it's missing, null or not a number. */
    private fun JSONObject.doubleAt(key: String, i: Int): Double? =
        optJSONArray(key)?.takeIf { i < it.length() && !it.isNull(i) }?.optDouble(i)?.takeIf { !it.isNaN() }

    private fun JSONObject.intAt(key: String, i: Int): Int? = doubleAt(key, i)?.roundToInt()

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

    /** Days of daily forecast asked for, today included. */
    const val FORECAST_DAYS = 7

    /** Hours of hourly forecast kept, from the current one. */
    const val FORECAST_HOURS = 24

    /**
     * Quarter hours of precipitation asked for: 4 hours from the one just past, enough to
     * look [RainSoonRule.KEEP_HORIZON_MIN] ahead from a reading [RainSoonRule.MAX_AGE_MS] old.
     */
    const val FORECAST_QUARTER_HOURS = 16
}
