package art.calebstew.launcher.data.glance

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "WeatherClient"

/** Talks to Open-Meteo over HTTPS. Only coordinates (rounded) and search text are sent. */
class WeatherClient {
    /** Current weather and the forecast at [location] (one request), or null if it failed. */
    suspend fun reading(location: WeatherLocation, nowMillis: Long = System.currentTimeMillis()): WeatherReading? =
        try {
            OpenMeteo.parseReading(get(OpenMeteo.forecastUrl(location)), nowMillis)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "forecast failed: ${e.message}")
            null
        }

    /** Places matching [query]. Throws on network or server errors so the UI can say so. */
    suspend fun search(query: String, language: String): List<WeatherLocation> =
        OpenMeteo.parseGeocoding(get(OpenMeteo.geocodingUrl(query, language)))

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000
    }
}

/**
 * Keeps the cached weather fresh while the home screen is visible: [refreshIfStale] is called
 * on resume and then whenever [nextCheckDelay] says the cache could have gone stale.
 */
class WeatherRepository(
    private val settings: GlanceSettings,
    private val client: WeatherClient = WeatherClient(),
) {
    /** The forecast of the reading fetched at [forecastFor], once decoded (or saved). */
    private var forecast: WeatherForecast? = null
    private var forecastFor: Long? = null

    /**
     * Fetch if the cache is stale. With [rainSoon] (that line is switched on), it goes stale
     * sooner while rain or snow may start or stop soon ([WeatherCachePolicy.REFRESH_SOON_AFTER_MS]).
     */
    suspend fun refreshIfStale(nowMillis: Long = System.currentTimeMillis(), rainSoon: Boolean = false) {
        val location = settings.location.value ?: return
        if (!WeatherCachePolicy.shouldFetch(settings.weather.value, settings.lastAttemptMillis, nowMillis, refreshAfter(nowMillis, rainSoon))) return
        settings.lastAttemptMillis = nowMillis
        val reading = client.reading(location, nowMillis) ?: return
        // The location may have changed while we were waiting; that reading is for the old one.
        if (settings.location.value == location) {
            settings.saveWeather(reading.current, reading.forecast)
            forecast = reading.forecast
            forecastFor = reading.current.fetchedAtMillis
        }
    }

    suspend fun nextCheckDelay(nowMillis: Long = System.currentTimeMillis(), rainSoon: Boolean = false): Long =
        WeatherCachePolicy.nextCheckDelay(settings.weather.value, settings.lastAttemptMillis, nowMillis, refreshAfter(nowMillis, rainSoon))

    /** The forecast saved with [weather] (null if none), decoded once per reading and off the main thread. */
    suspend fun forecast(weather: CurrentWeather): WeatherForecast? {
        if (forecastFor != weather.fetchedAtMillis) {
            val decoded = withContext(Dispatchers.Default) { settings.forecast() }
            // Another reading may have been saved meanwhile: only keep this for the one asked about.
            if (settings.weather.value?.fetchedAtMillis != weather.fetchedAtMillis) return decoded
            forecast = decoded
            forecastFor = weather.fetchedAtMillis
        }
        return forecast
    }

    private suspend fun refreshAfter(nowMillis: Long, rainSoon: Boolean): Long {
        val weather = settings.weather.value
        if (!rainSoon || weather == null) return WeatherCachePolicy.REFRESH_AFTER_MS
        val soon = forecast(weather)?.let { RainSoonRule.changesSoon(it, nowMillis) } == true
        return if (soon) WeatherCachePolicy.REFRESH_SOON_AFTER_MS else WeatherCachePolicy.REFRESH_AFTER_MS
    }
}
