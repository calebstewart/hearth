package art.calebstew.launcher.data.glance

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.core.text.util.LocalePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.reflect.KClass

/**
 * What At a Glance can show besides the date, each with its own switch in settings (all on
 * by default). Nothing runs for an item that's off: no listener, receiver, observer, query
 * or fetch.
 */
enum class GlanceItem(internal val key: String) {
    Calendar("show_calendar"),
    Weather("show_weather"),

    /** Rain or snow starting or stopping soon. Part of the weather: shows only with [Weather] on. */
    RainSoon("show_rain_soon"),

    /** Tomorrow's forecast in the evening. Part of the weather: shows only with [Weather] on. */
    Tomorrow("show_tomorrow"),
    Alarm("show_alarm"),
    Timer("show_timer"),
    DoNotDisturb("show_dnd"),
    NowPlaying("show_now_playing"),

    /** Charging, or a low battery (#128): no permission needed (`ACTION_BATTERY_CHANGED`). */
    Battery("show_battery"),
}

/**
 * At a Glance preferences and the cached weather reading, in their own prefs file.
 *
 * Like LauncherSettings, every instance listens for changes, so a location set in the settings
 * activity shows up on the home screen straight away.
 */
class GlanceSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _location = MutableStateFlow(readLocation())

    /** Where to show weather for, or null to hide weather. */
    val location: StateFlow<WeatherLocation?> = _location.asStateFlow()

    private val _unit = MutableStateFlow(readUnit())
    val unit: StateFlow<TemperatureUnit> = _unit.asStateFlow()

    private val _enabled = MutableStateFlow(readEnabled())

    /** Whether At a Glance is shown at all. Off, home has no At a Glance (and runs none of it). */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _items = MutableStateFlow(readItems())

    /** The items switched on, whether or not At a Glance itself is ([enabled]). */
    val items: StateFlow<Set<GlanceItem>> = _items.asStateFlow()

    /** What At a Glance shows: [items], or nothing while it's off. */
    val shownItems: Flow<Set<GlanceItem>>
        get() = combine(enabled, items) { on, items -> if (on) items else emptySet() }.distinctUntilChanged()

    private val _weather = MutableStateFlow(readWeather())

    /** Last successful reading for [location], whatever its age. */
    val weather: StateFlow<CurrentWeather?> = _weather.asStateFlow()

    /** When a fetch was last attempted (epoch millis), successful or not. */
    var lastAttemptMillis: Long
        get() = prefs.getLong(KEY_LAST_ATTEMPT, 0L)
        set(value) = prefs.edit { putLong(KEY_LAST_ATTEMPT, value) }

    /**
     * Whether we have asked for calendar access. shouldShowRequestPermissionRationale is false
     * both before the first request and after a permanent denial; this tells the two apart.
     */
    var calendarPermissionAsked: Boolean
        get() = prefs.getBoolean(KEY_CALENDAR_ASKED, false)
        set(value) = prefs.edit { putBoolean(KEY_CALENDAR_ASKED, value) }

    // Held in a field: SharedPreferences only keeps weak references to listeners.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            // Any part: two places can share a name ("Springfield") but not coordinates.
            KEY_LOCATION_NAME, KEY_LOCATION_DETAIL, KEY_LAT, KEY_LON -> _location.value = readLocation()
            KEY_UNIT -> _unit.value = readUnit()
            KEY_WEATHER_AT -> _weather.value = readWeather()
            KEY_ENABLED -> _enabled.value = readEnabled()
            in ITEM_KEYS -> _items.value = readItems()
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    /** Set or clear the weather location. Clears the cached reading, which was for the old one. */
    fun setLocation(location: WeatherLocation?) = prefs.edit {
        // One commit: listeners run once every key is in memory, so they read a whole location.
        if (location == null) {
            remove(KEY_LOCATION_DETAIL)
            remove(KEY_LAT)
            remove(KEY_LON)
            remove(KEY_LOCATION_NAME)
        } else {
            putString(KEY_LOCATION_DETAIL, location.detail)
            putLong(KEY_LAT, location.latitude.toRawBits())
            putLong(KEY_LON, location.longitude.toRawBits())
            putString(KEY_LOCATION_NAME, location.name)
        }
        remove(KEY_LAST_ATTEMPT)
        remove(KEY_WEATHER_AT)
        remove(KEY_FORECAST)
    }

    fun setEnabled(on: Boolean) = prefs.edit { putBoolean(KEY_ENABLED, on) }

    fun setItem(item: GlanceItem, on: Boolean) = prefs.edit { putBoolean(item.key, on) }

    fun setUnit(unit: TemperatureUnit) = prefs.edit { putString(KEY_UNIT, unit.name) }

    /** Save a reading with its [forecast] (replacing the old one, or clearing it if null). */
    fun saveWeather(weather: CurrentWeather, forecast: WeatherForecast? = null) {
        // The reading matters more than the forecast: failing to encode only drops the latter.
        val encoded = forecast?.let { runCatching { it.encode() }.getOrNull() }
        prefs.edit {
            if (encoded != null) putString(KEY_FORECAST, encoded) else remove(KEY_FORECAST)
            putLong(KEY_TEMP, weather.temperatureC.toRawBits())
            putString(KEY_CONDITION, weather.condition.name)
            putBoolean(KEY_IS_DAY, weather.isDay)
            putLong(KEY_WEATHER_AT, weather.fetchedAtMillis)
        }
        // After the forecast is in: whoever sees the new reading and reads [forecast] gets its own.
        _weather.value = weather
    }

    /**
     * The forecast saved with [weather], or null (none yet, or unreadable). Decoded on each
     * call: use [WeatherRepository.forecast], which does it once per reading, off the main thread.
     */
    fun forecast(): WeatherForecast? =
        WeatherForecast.decode(runCatching { prefs.getString(KEY_FORECAST, null) }.getOrNull())

    /** Whether to show Fahrenheit: the setting, or the locale's preference (Android 14+ regional preferences) on Automatic. */
    fun useFahrenheit(unit: TemperatureUnit = this.unit.value): Boolean = when (unit) {
        TemperatureUnit.Celsius -> false
        TemperatureUnit.Fahrenheit -> true
        TemperatureUnit.Auto -> LocalePreferences.getTemperatureUnit() == LocalePreferences.TemperatureUnit.FAHRENHEIT
    }

    private fun readLocation(): WeatherLocation? {
        val name = prefs.getString(KEY_LOCATION_NAME, null) ?: return null
        if (!prefs.contains(KEY_LAT) || !prefs.contains(KEY_LON)) return null
        return WeatherLocation(
            name = name,
            detail = prefs.getString(KEY_LOCATION_DETAIL, null) ?: name,
            latitude = Double.fromBits(prefs.getLong(KEY_LAT, 0L)),
            longitude = Double.fromBits(prefs.getLong(KEY_LON, 0L)),
        )
    }

    // A stored value of another type (a hand-edited backup) reads as the default rather than throwing.
    private fun readBoolean(key: String): Boolean = runCatching { prefs.getBoolean(key, true) }.getOrDefault(true)

    private fun readEnabled(): Boolean = readBoolean(KEY_ENABLED)

    private fun readItems(): Set<GlanceItem> = GlanceItem.entries.filterTo(LinkedHashSet()) { readBoolean(it.key) }

    private fun readUnit(): TemperatureUnit =
        prefs.getString(KEY_UNIT, null)?.let { name -> TemperatureUnit.entries.firstOrNull { it.name == name } }
            ?: TemperatureUnit.Auto

    private fun readWeather(): CurrentWeather? {
        if (!prefs.contains(KEY_WEATHER_AT)) return null
        val condition = prefs.getString(KEY_CONDITION, null)
            ?.let { name -> WeatherCondition.entries.firstOrNull { it.name == name } }
            ?: return null
        return CurrentWeather(
            temperatureC = Double.fromBits(prefs.getLong(KEY_TEMP, 0L)),
            condition = condition,
            isDay = prefs.getBoolean(KEY_IS_DAY, true),
            fetchedAtMillis = prefs.getLong(KEY_WEATHER_AT, 0L),
        )
    }

    companion object {
        /**
         * Forget what was true of the device these settings came from (a restore) rather
         * than a choice of the user's: the cached weather reading and whether calendar
         * access was asked for. The location and unit stay.
         */
        fun forgetDeviceState(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) { DEVICE_KEYS.forEach(::remove) }

        /** The prefs file: backed up (`Backup`). */
        const val PREFS = "glance"

        /** The cached weather reading (for the location it was fetched for). */
        val CACHE_KEYS: Set<String> get() = setOf(KEY_TEMP, KEY_CONDITION, KEY_IS_DAY, KEY_WEATHER_AT, KEY_LAST_ATTEMPT, KEY_FORECAST)

        /** Keys that describe this device rather than the user's settings ([CACHE_KEYS] too): not exported or imported. */
        val DEVICE_KEYS: Set<String> get() = CACHE_KEYS + KEY_CALENDAR_ASKED

        /**
         * The user's settings, with the type each is stored as: what an exported file holds,
         * and all an import may write (a value of another type would throw when read).
         */
        val USER_KEYS: Map<String, KClass<*>>
            get() = mapOf(
                KEY_LOCATION_NAME to String::class,
                KEY_LOCATION_DETAIL to String::class,
                KEY_LAT to Long::class,
                KEY_LON to Long::class,
                KEY_UNIT to String::class,
                KEY_ENABLED to Boolean::class,
            ) + GlanceItem.entries.associate { it.key to Boolean::class }
        private val ITEM_KEYS: Set<String> = GlanceItem.entries.mapTo(HashSet()) { it.key }
        private const val KEY_ENABLED = "enabled"
        private const val KEY_LOCATION_NAME = "location_name"
        private const val KEY_LOCATION_DETAIL = "location_detail"
        private const val KEY_LAT = "location_lat"
        private const val KEY_LON = "location_lon"
        private const val KEY_UNIT = "temperature_unit"
        private const val KEY_TEMP = "weather_temp_c"
        private const val KEY_CONDITION = "weather_condition"
        private const val KEY_IS_DAY = "weather_is_day"
        private const val KEY_WEATHER_AT = "weather_fetched_at"
        private const val KEY_FORECAST = "weather_forecast"
        private const val KEY_LAST_ATTEMPT = "weather_last_attempt"
        private const val KEY_CALENDAR_ASKED = "calendar_permission_asked"
    }
}
