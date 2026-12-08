package art.calebstew.launcher.ui

import android.content.ContentResolver
import android.database.ContentObserver
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.util.Log
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import art.calebstew.launcher.R
import art.calebstew.launcher.data.glance.CalendarEvents
import art.calebstew.launcher.data.glance.CalendarIntents
import art.calebstew.launcher.data.glance.CurrentWeather
import art.calebstew.launcher.data.glance.EventInstance
import art.calebstew.launcher.data.glance.EventLineText
import art.calebstew.launcher.data.glance.EventSelection
import art.calebstew.launcher.data.glance.GlanceSettings
import art.calebstew.launcher.data.glance.WeatherCachePolicy
import art.calebstew.launcher.data.glance.WeatherRepository
import art.calebstew.launcher.data.glance.displayTemperature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

/**
 * At a Glance: the next calendar event (if any, and calendar access is granted), then the
 * date and the weather (if a location is set in settings).
 *
 * Tapping the date opens the calendar app; tapping the event opens it. Long-pressing either
 * calls [onLongPress] (the home menu): as tap targets they'd otherwise swallow the
 * background's long-press. Everything refreshes
 * while home is visible: a once-a-minute tick (date, event countdown), calendar changes, and
 * the weather whenever its cache goes stale.
 */
@Composable
fun AtAGlance(onLongPress: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val glance = remember(context) { GlanceSettings(context) }
    val weatherRepo = remember(glance) { WeatherRepository(glance) }
    val calendar = remember(context) { CalendarEvents(context) }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var event by remember { mutableStateOf<EventInstance?>(null) }
    val location by glance.location.collectAsStateWithLifecycle()
    val weather by glance.weather.collectAsStateWithLifecycle()
    val unit by glance.unit.collectAsStateWithLifecycle()

    LaunchedEffect(lifecycleOwner, calendar, weatherRepo) {
        // STARTED rather than RESUMED so it stays current in multi-window. Coming back to
        // home re-runs this, which also picks up a calendar permission granted meanwhile.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                glance.location.collectLatest { loc ->
                    if (loc == null) return@collectLatest
                    while (true) {
                        weatherRepo.refreshIfStale()
                        delay(weatherRepo.nextCheckDelay())
                    }
                }
            }
            merge(minuteTicks(), calendarChanges(context.contentResolver, calendar))
                .onStart { emit(Unit) }
                .conflate()
                .collect {
                    now = System.currentTimeMillis()
                    event = withContext(Dispatchers.IO) { calendar.next(now) }
                }
        }
    }

    // Pull left by the tap targets' padding so the text lines up as before.
    Column(modifier.offset(x = -TAP_PADDING)) {
        event?.let { e ->
            EventLine(e, now, onClick = { CalendarIntents.openEvent(context, e) }, onLongPress = onLongPress)
            Spacer(Modifier.size(2.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val style = if (event == null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium
            val locale = LocalConfiguration.current.locales[0]
            val formatter = remember(locale) {
                DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEMMMd"), locale)
            }
            val date = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            Text(
                text = date.format(formatter),
                style = style.onWallpaper(),
                modifier = Modifier.tappable(stringResource(R.string.open_calendar), stringResource(R.string.home_options), onLongPress) { CalendarIntents.openCalendar(context) },
            )
            weather?.takeIf { location != null && WeatherCachePolicy.isDisplayable(it, now) }?.let { w ->
                Spacer(Modifier.size(12.dp))
                WeatherChip(w, fahrenheit = glance.useFahrenheit(unit), style = style)
            }
        }
    }
}

@Composable
private fun EventLine(event: EventInstance, now: Long, onClick: () -> Unit, onLongPress: () -> Unit) {
    val context = LocalContext.current
    val style = MaterialTheme.typography.titleLarge.onWallpaper()
    val title = EventLineText.TITLE_MARKER
    val line = when (val w = EventSelection.describe(event, now)) {
        EventSelection.When.Now -> stringResource(R.string.event_now, title)
        is EventSelection.When.InMinutes -> pluralStringResource(R.plurals.event_in_minutes, w.minutes, title, w.minutes)
        is EventSelection.When.At -> stringResource(R.string.event_at, title, DateFormat.getTimeFormat(context).format(Date(w.beginMillis)))
    }
    val parts = EventLineText.split(line, event.title)
    // The title is its own Text so that it gives way (ellipsis) before the time does; the
    // translation decides what goes before and after it.
    Row(Modifier.tappable(stringResource(R.string.open_event), stringResource(R.string.home_options), onLongPress, onClick)) {
        if (parts == null) {
            // A translation without the title: show what it has.
            Text(line, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            return@Row
        }
        if (parts.before.isNotEmpty()) Text(parts.before, style = style, maxLines = 1)
        Text(event.title, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (parts.after.isNotEmpty()) Text(parts.after, style = style, maxLines = 1)
    }
}

@Composable
private fun WeatherChip(weather: CurrentWeather, fahrenheit: Boolean, style: TextStyle) {
    val temperature = displayTemperature(weather.temperatureC, fahrenheit).let { stringResource(it.format, it.degrees) }
    val description = stringResource(R.string.weather_description, stringResource(weather.condition.label), temperature)
    Row(
        Modifier.clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WeatherGlyph(weather.condition, weather.isDay, Modifier.size(22.dp))
        Spacer(Modifier.size(6.dp))
        Text(temperature, style = style.onWallpaper())
    }
}

/**
 * A tap target with a small rounded ripple around text. Long-press goes to [onLongPress],
 * which gives its own haptic (as the background long-press does), so ours is off.
 */
private fun Modifier.tappable(label: String, longPressLabel: String, onLongPress: () -> Unit, onClick: () -> Unit): Modifier =
    clip(RoundedCornerShape(8.dp))
        .combinedClickable(
            onClickLabel = label,
            role = Role.Button,
            onLongClickLabel = longPressLabel,
            onLongClick = onLongPress,
            hapticFeedbackEnabled = false,
            onClick = onClick,
        )
        .padding(horizontal = TAP_PADDING, vertical = 2.dp)

private val TAP_PADDING = 4.dp

/** Emits at the start of every minute. */
private fun minuteTicks(): Flow<Unit> = flow {
    while (true) {
        delay(EventSelection.nextUpdateDelay(System.currentTimeMillis()))
        emit(Unit)
    }
}

/**
 * Emits whenever the calendar provider's data changes (events added, moved, synced...).
 *
 * Observing the calendar provider needs READ_CALENDAR (registering without it throws a
 * SecurityException on current Android), so without the permission this emits nothing.
 * The caller re-subscribes every time home is started, which picks up a permission granted
 * meanwhile.
 */
private fun calendarChanges(resolver: ContentResolver, calendar: CalendarEvents): Flow<Unit> = callbackFlow {
    val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean) {
            trySend(Unit)
        }
    }
    val registered = calendar.hasPermission() && runCatching {
        resolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
    }.onFailure { Log.w("AtAGlance", "can't observe the calendar", it) }.isSuccess
    awaitClose { if (registered) resolver.unregisterContentObserver(observer) }
}
