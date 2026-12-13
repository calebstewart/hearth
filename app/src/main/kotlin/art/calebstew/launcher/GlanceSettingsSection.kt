package art.calebstew.launcher

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import art.calebstew.launcher.system.startFirstOrToast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.data.glance.CalendarEvents
import androidx.annotation.StringRes
import androidx.compose.material3.Switch
import art.calebstew.launcher.data.glance.GlanceItem
import art.calebstew.launcher.data.glance.GlanceSettings
import art.calebstew.launcher.data.glance.TemperatureUnit
import art.calebstew.launcher.data.glance.WeatherClient
import art.calebstew.launcher.data.glance.WeatherLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Home settings' At a Glance section: a link to its own page ([GlanceSettingsActivity]). */
internal fun LazyListScope.glanceSection() {
    section(R.string.settings_glance)
    item(key = "glance") {
        val context = LocalContext.current
        val glance = rememberGlanceSettings()
        val enabled by glance.enabled.collectAsStateWithLifecycle()
        LinkItem(
            title = stringResource(R.string.customise_glance),
            summary = stringResource(if (enabled) R.string.settings_glance_on else R.string.settings_glance_off),
            onClick = { context.startActivity(Intent(context, GlanceSettingsActivity::class.java)) },
        )
    }
}

/**
 * At a Glance's page: on or off, then a switch for each item, with the item's own settings
 * under it while it's on (calendar access; the weather's location, units, rain-soon line and
 * evening forecast for tomorrow; notification
 * access for the timer and now playing). The date always shows.
 */
internal fun LazyListScope.glancePage(
    glance: GlanceSettings,
    enabled: Boolean,
    items: Set<GlanceItem>,
    hasNotificationAccess: Boolean,
    openNotificationAccess: () -> Unit,
) {
    item(key = "glance-enabled") {
        GlanceSwitchItem(R.string.settings_glance_show, R.string.settings_glance_show_summary, checked = enabled, onChange = glance::setEnabled)
    }
    section(R.string.settings_glance_items)
    fun itemSwitch(item: GlanceItem, @StringRes title: Int, @StringRes summary: Int) {
        item(key = "glance-item-${item.name}") {
            GlanceSwitchItem(title, summary, checked = item in items, enabled = enabled) { glance.setItem(item, it) }
        }
    }
    // An item's own settings, while it's shown.
    fun shows(item: GlanceItem) = enabled && item in items

    itemSwitch(GlanceItem.Calendar, R.string.settings_glance_calendar, R.string.settings_glance_calendar_summary)
    if (shows(GlanceItem.Calendar)) item(key = "calendar-access") { CalendarAccessItem() }
    itemSwitch(GlanceItem.Weather, R.string.settings_glance_weather, R.string.settings_glance_weather_summary)
    if (shows(GlanceItem.Weather)) {
        item(key = "weather-location") { WeatherLocationItem() }
        item(key = "temperature-unit") { TemperatureUnitItem() }
        // Parts of the weather (the same reading): only offered with it on.
        itemSwitch(GlanceItem.RainSoon, R.string.settings_glance_rain_soon, R.string.settings_glance_rain_soon_summary)
        itemSwitch(GlanceItem.Tomorrow, R.string.settings_glance_tomorrow, R.string.settings_glance_tomorrow_summary)
    }
    itemSwitch(GlanceItem.Alarm, R.string.settings_glance_alarm, R.string.settings_glance_alarm_summary)
    itemSwitch(GlanceItem.Timer, R.string.settings_glance_timer, R.string.settings_glance_timer_summary)
    itemSwitch(GlanceItem.DoNotDisturb, R.string.settings_glance_dnd, R.string.settings_glance_dnd_summary)
    itemSwitch(GlanceItem.Battery, R.string.settings_glance_battery, R.string.settings_glance_battery_summary)
    itemSwitch(GlanceItem.NowPlaying, R.string.settings_glance_now_playing, R.string.settings_glance_now_playing_summary)
    if (shows(GlanceItem.Timer) || shows(GlanceItem.NowPlaying)) {
        item(key = "notification-access") {
            LinkItem(
                title = stringResource(R.string.settings_notification_access),
                summary = stringResource(if (hasNotificationAccess) R.string.settings_notification_access_allowed else R.string.settings_notification_access_not_allowed),
                onClick = openNotificationAccess,
            )
        }
    }
}

@Composable
private fun GlanceSwitchItem(@StringRes title: Int, @StringRes summary: Int, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    // Toggleable list item: the whole row flips the switch, with switch semantics.
    ListItem(
        checked = checked,
        onCheckedChange = onChange,
        enabled = enabled,
        supportingContent = { Text(stringResource(summary)) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
    ) { Text(stringResource(title)) }
}

@Composable
private fun rememberGlanceSettings(): GlanceSettings {
    val context = LocalContext.current
    return remember(context) { GlanceSettings(context) }
}

@Composable
private fun CalendarAccessItem() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val calendar = remember(context) { CalendarEvents(context) }
    val glance = rememberGlanceSettings()

    // Calendar access can also change in system Settings; re-check whenever we come back.
    var granted by remember { mutableStateOf(calendar.hasPermission()) }
    LifecycleResumeEffect(Unit) {
        granted = calendar.hasPermission()
        onPauseOrDispose { }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    LinkItem(
        title = stringResource(R.string.settings_calendar),
        summary = if (granted) {
            stringResource(R.string.settings_calendar_allowed)
        } else {
            stringResource(R.string.settings_calendar_not_allowed)
        },
        onClick = {
            when {
                // Already granted: App info is where it can be revoked.
                granted -> openAppDetails(context)
                // Denied for good: the system won't show the dialog again, so send them to App info.
                activity != null && glance.calendarPermissionAsked && !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.READ_CALENDAR) ->
                    openAppDetails(context)
                else -> {
                    glance.calendarPermissionAsked = true
                    request.launch(Manifest.permission.READ_CALENDAR)
                }
            }
        },
    )
}

internal fun openAppDetails(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startFirstOrToast(listOf(intent), R.string.open_settings_failed)
}

@Composable
private fun WeatherLocationItem() {
    val glance = rememberGlanceSettings()
    val location by glance.location.collectAsStateWithLifecycle()
    var dialogOpen by remember { mutableStateOf(false) }

    LinkItem(
        title = stringResource(R.string.settings_weather_location),
        summary = location?.detail ?: stringResource(R.string.settings_weather_location_off),
        onClick = { dialogOpen = true },
    )
    if (dialogOpen) {
        LocationDialog(
            current = location,
            onPick = {
                glance.setLocation(it)
                dialogOpen = false
            },
            onDismiss = { dialogOpen = false },
        )
    }
}

@Composable
private fun TemperatureUnitItem() {
    val glance = rememberGlanceSettings()
    val unit by glance.unit.collectAsStateWithLifecycle()
    // Automatic follows the locale (and Android 14+ regional preferences).
    val autoFahrenheit = remember(LocalConfiguration.current) { glance.useFahrenheit(TemperatureUnit.Auto) }

    ListItem { Text(stringResource(R.string.settings_temperature_units)) }
    FlowRow(Modifier.padding(horizontal = 16.dp)) {
        TemperatureUnit.entries.forEach { option ->
            val label = if (option == TemperatureUnit.Auto) {
                val auto = if (autoFahrenheit) TemperatureUnit.Fahrenheit else TemperatureUnit.Celsius
                stringResource(R.string.temperature_unit_auto_with, stringResource(auto.label))
            } else {
                stringResource(option.label)
            }
            FilterChip(
                selected = option == unit,
                onClick = { glance.setUnit(option) },
                label = { Text(label) },
                modifier = Modifier.padding(end = 8.dp),
            )
        }
    }
}

private sealed interface SearchState {
    data object Idle : SearchState
    data object Searching : SearchState
    data class Results(val places: List<WeatherLocation>) : SearchState
    data object Failed : SearchState
}

/** City search (Open-Meteo geocoding). Picking a result sets it; "Turn off" clears it. */
@Composable
private fun LocationDialog(current: WeatherLocation?, onPick: (WeatherLocation?) -> Unit, onDismiss: () -> Unit) {
    val client = remember { WeatherClient() }
    val language = LocalConfiguration.current.locales[0].language
    var query by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<SearchState>(SearchState.Idle) }
    val focus = remember { FocusRequester() }

    // Search as you type, after a short pause.
    LaunchedEffect(query, retry) {
        if (query.trim().length < MIN_QUERY) {
            state = SearchState.Idle
            return@LaunchedEffect
        }
        delay(SEARCH_DEBOUNCE_MS)
        state = SearchState.Searching
        state = try {
            SearchState.Results(client.search(query, language))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SearchState.Failed
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_weather_location)) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.weather_search_city)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { retry++ }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                val message = when (val s = state) {
                    SearchState.Idle -> stringResource(R.string.weather_search_privacy)
                    SearchState.Searching -> stringResource(R.string.weather_searching)
                    SearchState.Failed -> stringResource(R.string.weather_search_failed)
                    is SearchState.Results -> if (s.places.isEmpty()) stringResource(R.string.weather_search_no_results) else null
                }
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                (state as? SearchState.Results)?.places?.takeIf { it.isNotEmpty() }?.let { places ->
                    LazyColumn(Modifier.heightIn(max = 280.dp).padding(top = 8.dp)) {
                        items(places) { place ->
                            ListItem(onClick = { onPick(place) }) { Text(place.detail) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        dismissButton = if (current != null) {
            { TextButton(onClick = { onPick(null) }) { Text(stringResource(R.string.weather_turn_off)) } }
        } else {
            null
        },
    )
}

private const val MIN_QUERY = 2
private const val SEARCH_DEBOUNCE_MS = 400L
