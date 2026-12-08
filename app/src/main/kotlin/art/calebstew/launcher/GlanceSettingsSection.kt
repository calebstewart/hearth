package art.calebstew.launcher

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.data.glance.CalendarEvents
import art.calebstew.launcher.data.glance.GlanceSettings
import art.calebstew.launcher.data.glance.TemperatureUnit
import art.calebstew.launcher.data.glance.WeatherClient
import art.calebstew.launcher.data.glance.WeatherLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Settings for At a Glance: calendar access, weather location and temperature units. */
internal fun LazyListScope.glanceSection() {
    section("At a Glance")
    item(key = "calendar-access") { CalendarAccessItem() }
    item(key = "weather-location") { WeatherLocationItem() }
    item(key = "temperature-unit") { TemperatureUnitItem() }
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
        title = "Calendar",
        summary = if (granted) {
            "Allowed: your next event in the next few hours appears on the home screen"
        } else {
            "Not allowed: tap to show your next event on the home screen"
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

private fun openAppDetails(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

@Composable
private fun WeatherLocationItem() {
    val glance = rememberGlanceSettings()
    val location by glance.location.collectAsStateWithLifecycle()
    var dialogOpen by remember { mutableStateOf(false) }

    LinkItem(
        title = "Weather location",
        summary = location?.detail ?: "Off. Set a location to show the weather on the home screen",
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

    ListItem { Text("Temperature units") }
    FlowRow(Modifier.padding(horizontal = 16.dp)) {
        TemperatureUnit.entries.forEach { option ->
            val label = if (option == TemperatureUnit.Auto) "${option.label} (${if (autoFahrenheit) "°F" else "°C"})" else option.label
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
        title = { Text("Weather location") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("City") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { retry++ }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                val message = when (val s = state) {
                    SearchState.Idle -> "Weather comes from Open-Meteo. Only the name you search for and the chosen place's approximate coordinates are sent."
                    SearchState.Searching -> "Searching…"
                    SearchState.Failed -> "Couldn't search. Check your connection and try again."
                    is SearchState.Results -> if (s.places.isEmpty()) "No places found." else null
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
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        dismissButton = if (current != null) {
            { TextButton(onClick = { onPick(null) }) { Text("Turn off weather") } }
        } else {
            null
        },
    )
}

private const val MIN_QUERY = 2
private const val SEARCH_DEBOUNCE_MS = 400L
