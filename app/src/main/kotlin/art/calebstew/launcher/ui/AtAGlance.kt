package art.calebstew.launcher.ui

import android.content.ContentResolver
import android.database.ContentObserver
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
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
import art.calebstew.launcher.data.glance.Agenda
import art.calebstew.launcher.data.glance.AlarmSelection
import art.calebstew.launcher.data.glance.BatteryRule
import art.calebstew.launcher.data.glance.BatteryShown
import art.calebstew.launcher.data.glance.BatteryState
import art.calebstew.launcher.data.glance.GlanceBattery
import art.calebstew.launcher.data.glance.CalendarEvents
import art.calebstew.launcher.data.glance.Countdown
import art.calebstew.launcher.data.glance.GlanceSystem
import art.calebstew.launcher.data.glance.Headline
import art.calebstew.launcher.data.glance.NextAlarm
import art.calebstew.launcher.data.glance.NowPlaying
import art.calebstew.launcher.data.glance.TimerDetection
import art.calebstew.launcher.data.glance.TimerState
import art.calebstew.launcher.data.glance.nextSecondDelay
import art.calebstew.launcher.notifications.NotificationDotsService
import art.calebstew.launcher.data.glance.CalendarIntents
import art.calebstew.launcher.data.glance.CurrentWeather
import art.calebstew.launcher.data.glance.EventInstance
import art.calebstew.launcher.data.glance.EventLineText
import art.calebstew.launcher.data.glance.EventSelection
import art.calebstew.launcher.data.glance.GlanceItem
import art.calebstew.launcher.data.glance.GlanceSettings
import art.calebstew.launcher.data.glance.DayForecast
import art.calebstew.launcher.data.glance.RainSoon
import art.calebstew.launcher.data.glance.RainSoonRule
import art.calebstew.launcher.data.glance.TomorrowRule
import art.calebstew.launcher.data.glance.WeatherCachePolicy
import art.calebstew.launcher.data.glance.WeatherCondition
import art.calebstew.launcher.data.glance.WeatherForecast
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
 * At a Glance: an optional headline, then the date line.
 *
 * The headline is at most one of: the next calendar event (calendar access), a running or
 * paused timer, rain or snow starting or stopping soon ([RainSoonRule]), or what's playing (the timer and
 * now playing need notification access), or failing those the calendar's agenda (today's
 * all-day events, or tomorrow's first event in the evening, [AgendaSelection]), in the order
 * [Headline.pick] decides. The date line carries chips: the weather (once a location is set),
 * tomorrow's forecast in the evening ([TomorrowRule]), the next alarm within 12 hours, Do Not
 * Disturb when it's on, and the battery while charging or low ([BatteryRule]; its receiver is
 * registered only while home is visible). Each item is hidden when it doesn't apply or isn't
 * permitted.
 *
 * Each item opens its app or settings when tapped; the weather opens [ForecastSheet], built
 * from the cached reading (there's no standard intent for "the weather app"). Long-pressing any of them calls
 * [onLongPress] (the home menu): as tap targets they'd otherwise swallow the background's
 * long-press. Everything refreshes only while home is visible (STARTED): a once-a-minute
 * tick (date, event countdown, alarm window), calendar changes, alarm and Do Not Disturb
 * broadcasts, media session changes, a per-second tick while a timer runs, and the weather
 * whenever its cache goes stale.
 *
 * Each item can be switched off in settings ([GlanceItem]): it's hidden, and none of the
 * above runs for it. The date always shows; switching At a Glance off altogether is home's
 * business (it doesn't compose this then).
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
    var agenda by remember { mutableStateOf<Agenda?>(null) }
    var battery by remember { mutableStateOf<BatteryState?>(null) }
    val location by glance.location.collectAsStateWithLifecycle()
    val weather by glance.weather.collectAsStateWithLifecycle()
    val unit by glance.unit.collectAsStateWithLifecycle()
    // The items switched on. Home doesn't show At a Glance at all while it's off.
    val items by glance.items.collectAsStateWithLifecycle()
    // Empty unless notification access is granted (the listener isn't bound otherwise).
    val allTimers by NotificationDotsService.timers.collectAsStateWithLifecycle()
    var nowPlaying by remember { mutableStateOf<NowPlaying?>(null) }
    var alarm by remember { mutableStateOf<NextAlarm?>(null) }
    var doNotDisturb by remember { mutableStateOf(false) }
    var forecastOpen by remember { mutableStateOf(false) }

    // Restarted whenever an item is switched on or off: only the items that are on have
    // listeners, queries or fetches; the others' last values are dropped.
    LaunchedEffect(lifecycleOwner, calendar, weatherRepo, items) {
        val showEvent = GlanceItem.Calendar in items
        val showPlaying = GlanceItem.NowPlaying in items
        val showDnd = GlanceItem.DoNotDisturb in items
        // The timer needs the next alarm too, to tell a ringing alarm's notification from a timer.
        val readAlarm = GlanceItem.Alarm in items || GlanceItem.Timer in items
        val showBattery = GlanceItem.Battery in items
        if (!showEvent) {
            event = null
            agenda = null
        }
        if (!showBattery) battery = null
        if (!showPlaying) nowPlaying = null
        if (!showDnd) doNotDisturb = false
        if (!readAlarm) alarm = null
        // STARTED rather than RESUMED so it stays current in multi-window. Coming back to
        // home re-runs this, which also picks up a calendar permission or notification
        // access granted meanwhile.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (showPlaying) launch { GlanceSystem.nowPlaying(context).collect { nowPlaying = it } }
            // Registered only while home is visible and the item is on; unregistered on stop.
            if (showBattery) launch { GlanceBattery.changes(context).collect { battery = it } }
            if (readAlarm || showDnd) {
                launch {
                    listOfNotNull(
                        GlanceSystem.alarmChanges(context).takeIf { readAlarm },
                        GlanceSystem.doNotDisturbChanges(context).takeIf { showDnd },
                    ).merge()
                        .onStart { emit(Unit) }
                        .conflate()
                        .collect {
                            if (readAlarm) alarm = GlanceSystem.nextAlarm(context)
                            if (showDnd) doNotDisturb = GlanceSystem.doNotDisturbOn(context)
                        }
                }
            }
            if (GlanceItem.Weather in items) {
                // With the rain-soon line on, the reading refreshes sooner while it may show.
                val rainSoon = GlanceItem.RainSoon in items
                launch {
                    glance.location.collectLatest { loc ->
                        if (loc == null) return@collectLatest
                        while (true) {
                            weatherRepo.refreshIfStale(rainSoon = rainSoon)
                            delay(weatherRepo.nextCheckDelay(rainSoon = rainSoon))
                        }
                    }
                }
            }
            // The minute tick keeps the date (and the alarm's 12-hour window) current either way.
            val changes = if (showEvent) merge(minuteTicks(), calendarChanges(context.contentResolver, calendar)) else minuteTicks()
            changes
                .onStart { emit(Unit) }
                .conflate()
                .collect {
                    now = System.currentTimeMillis()
                    if (showEvent) {
                        // Null without calendar access (or if the query failed): nothing shown.
                        val read = withContext(Dispatchers.IO) { calendar.glance(now) }
                        event = read?.next
                        agenda = read?.agenda
                    }
                }
        }
    }

    // A running timer ticks every second, but only while it's running and home is visible; a
    // paused one doesn't. (With the timer off the listener service doesn't look for them, so
    // there are none.)
    val timers = if (GlanceItem.Timer in items) allTimers else emptyList()
    val timerRunning = timers.any { (it.state as? TimerState.Running)?.let { r -> r.endsAtMillis > now } == true }
    LaunchedEffect(lifecycleOwner, timerRunning) {
        if (!timerRunning) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(nextSecondDelay(now))
            }
        }
    }

    // The forecast saved with the reading, decoded off the main thread once per reading. Not
    // cleared while the next one decodes, so the lines from it don't blink at each refresh.
    val weatherOn = GlanceItem.Weather in items
    var forecast by remember { mutableStateOf<WeatherForecast?>(null) }
    LaunchedEffect(weatherRepo, weather, weatherOn) {
        val w = weather
        forecast = if (weatherOn && w != null) weatherRepo.forecast(w) else null
    }
    val shownWeather = weather?.takeIf { weatherOn && location != null && WeatherCachePolicy.isDisplayable(it, now) }
    val shownForecast = forecast.takeIf { shownWeather != null }
    // The rain line shown last time, for RainSoonRule's hysteresis. Read in composition but
    // only written after it (SideEffect), so it's no state of its own.
    val rainShown = remember { arrayOfNulls<RainSoon.Change>(1) }
    val rain = if (shownWeather != null && shownForecast != null && GlanceItem.RainSoon in items) {
        RainSoonRule.pick(shownForecast, shownWeather.fetchedAtMillis, now, rainShown[0])
    } else {
        null
    }
    SideEffect { rainShown[0] = rain?.change }
    val tomorrow = shownForecast?.takeIf { GlanceItem.Tomorrow in items }?.let { TomorrowRule.pick(it, now) }

    val timer = TimerDetection.pickAny(timers, now, alarm?.triggerAtMillis) { it.state }
    val shownEvent = event.takeIf { GlanceItem.Calendar in items }
    val shownPlaying = nowPlaying.takeIf { GlanceItem.NowPlaying in items }
    val shownAgenda = agenda.takeIf { GlanceItem.Calendar in items }
    val headline = Headline.pick(
        shownEvent?.let { EventSelection.describe(it, now) },
        timer != null,
        shownPlaying != null,
        hasRainSoon = rain != null,
        hasAgenda = shownAgenda != null,
    )
    val shownBattery = BatteryRule.pick(battery.takeIf { GlanceItem.Battery in items })

    // Pull left by the tap targets' padding so the text lines up as before.
    Column(modifier.offset(x = -TAP_PADDING)) {
        when (headline) {
            Headline.Event -> shownEvent?.let { e ->
                EventLine(e, now, onClick = { CalendarIntents.openEvent(context, e) }, onLongPress = onLongPress)
            }
            Headline.Timer -> timer?.let { t ->
                TimerLine(t.state, now, onLongPress) { GlanceSystem.openPendingOrApp(context, t.contentIntent, t.packageName) }
            }
            Headline.RainSoon -> rain?.let { r -> RainSoonLine(r, isDay = shownWeather?.isDay ?: true, onLongPress) { forecastOpen = true } }
            Headline.NowPlaying -> shownPlaying?.let { p ->
                NowPlayingLine(p, onLongPress) { GlanceSystem.openPendingOrApp(context, p.sessionActivity, p.packageName) }
            }
            Headline.Agenda -> shownAgenda?.let { a ->
                AgendaLine(a, onLongPress) {
                    val first = when (a) {
                        is Agenda.AllDay -> a.events.first()
                        is Agenda.Tomorrow -> a.event
                    }
                    CalendarIntents.openEvent(context, first)
                }
            }
            null -> Unit
        }
        if (headline != null) Spacer(Modifier.size(2.dp))
        FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
            val style = if (headline == null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium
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
            shownWeather?.let { w ->
                Spacer(Modifier.size(12.dp))
                WeatherChip(w, fahrenheit = glance.useFahrenheit(unit), style = style, onLongPress = onLongPress) { forecastOpen = true }
            }
            tomorrow?.let { day ->
                Spacer(Modifier.size(12.dp))
                TomorrowChip(day, fahrenheit = glance.useFahrenheit(unit), style = style, onLongPress = onLongPress) { forecastOpen = true }
            }
            alarm?.takeIf { GlanceItem.Alarm in items && AlarmSelection.shows(it.triggerAtMillis, now) }?.let { a ->
                Spacer(Modifier.size(12.dp))
                AlarmChip(a, style, onLongPress) { GlanceSystem.openAlarm(context, a) }
            }
            if (doNotDisturb && GlanceItem.DoNotDisturb in items) {
                Spacer(Modifier.size(8.dp))
                DoNotDisturbChip(style, onLongPress) { GlanceSystem.openDoNotDisturbSettings(context) }
            }
            shownBattery?.let { b ->
                Spacer(Modifier.size(12.dp))
                BatteryChip(b, style, onLongPress) { GlanceBattery.openBatterySettings(context) }
            }
        }
    }

    if (forecastOpen) {
        val loc = location
        val w = shownWeather
        if (loc == null || w == null) {
            // Weather turned off, or the reading went too old, while the sheet was open.
            SideEffect { forecastOpen = false }
        } else {
            ForecastSheet(loc, w, shownForecast, fahrenheit = glance.useFahrenheit(unit), now = now, onDismiss = { forecastOpen = false })
        }
    }
}

@Composable
private fun TimerLine(state: TimerState, now: Long, onLongPress: () -> Unit, onClick: () -> Unit) {
    val style = MaterialTheme.typography.titleLarge.onWallpaper()
    val c = when (state) {
        is TimerState.Running -> Countdown.until(state.endsAtMillis, now)
        is TimerState.Paused -> Countdown.of(state.leftMillis)
    }
    val left = if (c.hours > 0) {
        stringResource(R.string.glance_countdown_hms, c.hours, c.minutes, c.seconds)
    } else {
        stringResource(R.string.glance_countdown_ms, c.minutes, c.seconds)
    }
    val paused = state is TimerState.Paused
    val text = stringResource(if (paused) R.string.glance_timer_paused else R.string.glance_timer, left)
    val description = stringResource(if (paused) R.string.glance_timer_paused_description else R.string.glance_timer_description, left)
    Row(
        Modifier
            .tappable(stringResource(R.string.open_timer), stringResource(R.string.home_options), onLongPress, onClick)
            .clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlanceIcon(R.drawable.ic_timer, Modifier.size(24.dp))
        Spacer(Modifier.size(8.dp))
        Text(text, style = style, maxLines = 1)
    }
}

@Composable
private fun RainSoonLine(rain: RainSoon, isDay: Boolean, onLongPress: () -> Unit, onClick: () -> Unit) {
    val style = MaterialTheme.typography.titleLarge.onWallpaper()
    val snow = rain.kind == RainSoon.Kind.Snow
    val (line, spoken) = when (rain.change) {
        RainSoon.Change.Starting ->
            if (snow) R.plurals.glance_snow_starting to R.plurals.glance_snow_starting_description
            else R.plurals.glance_rain_starting to R.plurals.glance_rain_starting_description
        RainSoon.Change.Stopping ->
            if (snow) R.plurals.glance_snow_stopping to R.plurals.glance_snow_stopping_description
            else R.plurals.glance_rain_stopping to R.plurals.glance_rain_stopping_description
    }
    val description = pluralStringResource(spoken, rain.minutes, rain.minutes)
    Row(
        Modifier
            .tappable(stringResource(R.string.open_forecast), stringResource(R.string.home_options), onLongPress, onClick)
            .clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WeatherGlyph(if (snow) WeatherCondition.Snow else WeatherCondition.Rain, isDay, Modifier.size(24.dp))
        Spacer(Modifier.size(8.dp))
        Text(pluralStringResource(line, rain.minutes, rain.minutes), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TomorrowChip(day: DayForecast, fahrenheit: Boolean, style: TextStyle, onLongPress: () -> Unit, onClick: () -> Unit) {
    fun degrees(c: Double) = displayTemperature(c, fahrenheit)
    val high = degrees(day.maxC)
    val low = degrees(day.minC)
    val text = stringResource(
        R.string.glance_tomorrow,
        stringResource(R.string.forecast_high_low, stringResource(R.string.temperature_degrees, high.degrees), stringResource(R.string.temperature_degrees, low.degrees)),
    )
    val description = stringResource(
        R.string.glance_tomorrow_description,
        stringResource(day.condition.label),
        stringResource(R.string.forecast_high_low_description, stringResource(high.format, high.degrees), stringResource(low.format, low.degrees)),
    )
    Row(
        Modifier
            .tappable(stringResource(R.string.open_forecast), stringResource(R.string.home_options), onLongPress, onClick)
            .clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WeatherGlyph(day.condition, isDay = true, Modifier.size(22.dp))
        Spacer(Modifier.size(6.dp))
        Text(text, style = style.onWallpaper(), maxLines = 1)
    }
}

@Composable
private fun NowPlayingLine(track: NowPlaying, onLongPress: () -> Unit, onClick: () -> Unit) {
    val style = MaterialTheme.typography.titleLarge.onWallpaper()
    val text = track.artist?.let { stringResource(R.string.glance_now_playing, track.title, it) } ?: track.title
    val description = stringResource(R.string.glance_now_playing_description, text)
    Row(
        Modifier
            .tappable(stringResource(R.string.open_media_app), stringResource(R.string.home_options), onLongPress, onClick)
            .clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlanceIcon(R.drawable.ic_music_note, Modifier.size(24.dp))
        Spacer(Modifier.size(8.dp))
        Text(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AlarmChip(alarm: NextAlarm, style: TextStyle, onLongPress: () -> Unit, onClick: () -> Unit) {
    val context = LocalContext.current
    val time = DateFormat.getTimeFormat(context).format(Date(alarm.triggerAtMillis))
    val description = stringResource(R.string.glance_alarm_description, time)
    Row(
        Modifier
            .tappable(stringResource(R.string.open_alarm), stringResource(R.string.home_options), onLongPress, onClick)
            .clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlanceIcon(R.drawable.ic_alarm, Modifier.size(20.dp))
        Spacer(Modifier.size(4.dp))
        Text(time, style = style.onWallpaper(), maxLines = 1)
    }
}

@Composable
private fun DoNotDisturbChip(style: TextStyle, onLongPress: () -> Unit, onClick: () -> Unit) {
    val description = stringResource(R.string.glance_dnd_description)
    // As tall as the date line's text, so the icon sits centred in it.
    val height = with(LocalDensity.current) { style.lineHeight.toDp() }
    Box(
        Modifier
            .tappable(stringResource(R.string.open_dnd_settings), stringResource(R.string.home_options), onLongPress, onClick)
            .clearAndSetSemantics { contentDescription = description }
            .height(height),
        contentAlignment = Alignment.Center,
    ) {
        GlanceIcon(R.drawable.ic_do_not_disturb, Modifier.size(20.dp))
    }
}

/**
 * The calendar's agenda as the top line (#128), next to a calendar icon: today's all-day
 * events ("Holiday", "Holiday and 2 more") or, in the evening, tomorrow's first event
 * ("Standup tomorrow at 9:00 AM"). Only the title gives way when it's too long.
 */
@Composable
private fun AgendaLine(agenda: Agenda, onLongPress: () -> Unit, onClick: () -> Unit) {
    val context = LocalContext.current
    val style = MaterialTheme.typography.titleLarge.onWallpaper()
    val marker = EventLineText.TITLE_MARKER
    val (line, title) = when (agenda) {
        is Agenda.AllDay -> {
            val more = agenda.events.size - 1
            val line = if (more > 0) pluralStringResource(R.plurals.event_all_day_more, more, marker, more) else marker
            line to agenda.events.first().title
        }
        is Agenda.Tomorrow ->
            stringResource(R.string.event_tomorrow_at, marker, DateFormat.getTimeFormat(context).format(Date(agenda.event.beginMillis))) to agenda.event.title
    }
    val full = line.replace(marker, title)
    val description = if (agenda is Agenda.AllDay) stringResource(R.string.event_all_day_description, full) else full
    Row(
        Modifier
            .tappable(stringResource(R.string.open_event), stringResource(R.string.home_options), onLongPress, onClick)
            .clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlanceIcon(R.drawable.ic_event, Modifier.size(24.dp))
        Spacer(Modifier.size(8.dp))
        TitledText(line, title, style)
    }
}

/** [line] with the event's [title] in place of [EventLineText.TITLE_MARKER]; only the title is shortened. */
@Composable
private fun RowScope.TitledText(line: String, title: String, style: TextStyle) {
    val parts = EventLineText.split(line, title)
    if (parts == null) {
        // A translation without the title: show what it has.
        Text(line, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    if (parts.before.isNotEmpty()) Text(parts.before, style = style, maxLines = 1)
    Text(title, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
    if (parts.after.isNotEmpty()) Text(parts.after, style = style, maxLines = 1)
}

/**
 * Charging or a low battery (#128), on the date line: a battery icon and the percentage
 * ("Charged" when full). Opens the system's battery screen.
 */
@Composable
private fun BatteryChip(battery: BatteryShown, style: TextStyle, onLongPress: () -> Unit, onClick: () -> Unit) {
    val percent = stringResource(R.string.glance_battery_percent, battery.percent)
    val (icon, text, description) = when (battery) {
        is BatteryShown.Charging -> if (battery.full) {
            Triple(R.drawable.ic_battery_charging, stringResource(R.string.glance_battery_charged), stringResource(R.string.glance_battery_charged))
        } else {
            Triple(R.drawable.ic_battery_charging, percent, stringResource(R.string.glance_battery_charging_description, percent))
        }
        is BatteryShown.Low -> Triple(R.drawable.ic_battery_alert, percent, stringResource(R.string.glance_battery_low_description, percent))
    }
    Row(
        Modifier
            .tappable(stringResource(R.string.open_battery_settings), stringResource(R.string.home_options), onLongPress, onClick)
            .clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlanceIcon(icon, Modifier.size(20.dp))
        Spacer(Modifier.size(2.dp))
        Text(text, style = style.onWallpaper(), maxLines = 1)
    }
}

/** A white icon with the same soft shadow as the text over the wallpaper. */
@Composable
private fun GlanceIcon(@DrawableRes icon: Int, modifier: Modifier = Modifier) {
    val painter = painterResource(icon)
    Box(modifier) {
        Icon(painter, contentDescription = null, tint = OnWallpaperShadow.color, modifier = Modifier.matchParentSize().offset(y = 0.5.dp).blur(1.5.dp))
        Icon(painter, contentDescription = null, tint = Color.White, modifier = Modifier.matchParentSize())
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
    // The title is its own Text so that it gives way (ellipsis) before the time does; the
    // translation decides what goes before and after it.
    Row(Modifier.tappable(stringResource(R.string.open_event), stringResource(R.string.home_options), onLongPress, onClick)) {
        TitledText(line, event.title, style)
    }
}

@Composable
private fun WeatherChip(weather: CurrentWeather, fahrenheit: Boolean, style: TextStyle, onLongPress: () -> Unit, onClick: () -> Unit) {
    val temperature = displayTemperature(weather.temperatureC, fahrenheit).let { stringResource(it.format, it.degrees) }
    val description = stringResource(R.string.weather_description, stringResource(weather.condition.label), temperature)
    Row(
        Modifier
            .tappable(stringResource(R.string.open_forecast), stringResource(R.string.home_options), onLongPress, onClick)
            .clearAndSetSemantics { contentDescription = description },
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
