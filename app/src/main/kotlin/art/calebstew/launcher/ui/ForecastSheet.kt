package art.calebstew.launcher.ui

import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.R
import art.calebstew.launcher.data.glance.CurrentWeather
import art.calebstew.launcher.data.glance.DayForecast
import art.calebstew.launcher.data.glance.HourForecast
import art.calebstew.launcher.data.glance.WeatherForecast
import art.calebstew.launcher.data.glance.WeatherLocation
import art.calebstew.launcher.data.glance.displayTemperature
import art.calebstew.launcher.system.SystemActions
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date

/**
 * The weather chip's forecast: current conditions, the next hours and the next days, all from
 * the cached reading (no request of its own), and *More on Google*, a Google weather search
 * for the place. Closes when Home is pressed, like the other overlays on home.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForecastSheet(
    location: WeatherLocation,
    current: CurrentWeather,
    forecast: WeatherForecast?,
    fahrenheit: Boolean,
    now: Long,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    DismissOnHome(onDismiss)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(vertical = 8.dp),
        ) {
            Header(location, current, fahrenheit, Modifier.padding(horizontal = 24.dp))
            val hours = remember(forecast, now) { forecast?.upcomingHours(now).orEmpty() }
            val days = remember(forecast, now) { forecast?.upcomingDays(now).orEmpty() }
            if (hours.isEmpty() && days.isEmpty()) {
                Text(
                    stringResource(R.string.forecast_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                )
            }
            if (hours.isNotEmpty()) {
                SectionTitle(stringResource(R.string.forecast_hourly))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(hours, key = { it.time.toString() }) { hour ->
                        HourItem(hour, isFirst = hour === hours.first(), fahrenheit = fahrenheit)
                    }
                }
            }
            if (days.isNotEmpty()) {
                val today = remember(forecast, now) { forecast?.today(now) }
                SectionTitle(stringResource(R.string.forecast_daily))
                days.forEach { day -> DayRow(day, isToday = day.date == today, fahrenheit = fahrenheit) }
            }
            HorizontalDivider(Modifier.padding(top = 12.dp, bottom = 4.dp))
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.forecast_attribution),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                val query = stringResource(R.string.forecast_search_query, location.detail)
                TextButton(onClick = {
                    onDismiss()
                    if (!SystemActions(context).webSearch(query)) {
                        Toast.makeText(context, R.string.forecast_search_failed, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(stringResource(R.string.forecast_more)) }
            }
        }
    }
}

@Composable
private fun Header(location: WeatherLocation, current: CurrentWeather, fahrenheit: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val temperature = displayTemperature(current.temperatureC, fahrenheit).let { stringResource(it.format, it.degrees) }
    val condition = stringResource(current.condition.label)
    val description = stringResource(R.string.weather_description, condition, temperature)
    val updated = stringResource(R.string.forecast_updated, DateFormat.getTimeFormat(context).format(Date(current.fetchedAtMillis)))
    Column(modifier) {
        Text(
            location.name,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.clearAndSetSemantics { contentDescription = description },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WeatherGlyph(current.condition, current.isDay, MaterialTheme.colorScheme.onSurface, Modifier.size(48.dp))
            Spacer(Modifier.width(12.dp))
            Text(temperature, style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.width(16.dp))
            Text(condition, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(updated, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

@Composable
private fun degrees(celsius: Double, fahrenheit: Boolean): String =
    stringResource(R.string.temperature_degrees, displayTemperature(celsius, fahrenheit).degrees)

@Composable
private fun itemDescription(label: String, condition: String, temperature: String, chance: Int?): String =
    if (chance != null) {
        stringResource(R.string.forecast_item_description_chance, label, condition, temperature, chance)
    } else {
        stringResource(R.string.forecast_item_description, label, condition, temperature)
    }

@Composable
private fun HourItem(hour: HourForecast, isFirst: Boolean, fahrenheit: Boolean) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val is24 = DateFormat.is24HourFormat(context)
    val formatter = remember(locale, is24) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (is24) "Hm" else "ha"), locale)
    }
    // The place's local time, which is the phone's unless it's set to somewhere else.
    val label = if (isFirst) stringResource(R.string.forecast_now) else hour.time.format(formatter)
    val temperature = degrees(hour.temperatureC, fahrenheit)
    val chance = WeatherForecast.shownChance(hour.precipitationChance)
    val description = itemDescription(label, stringResource(hour.condition.label), temperature, chance)
    Column(
        Modifier
            .widthIn(min = 56.dp)
            .clearAndSetSemantics { contentDescription = description }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Spacer(Modifier.height(6.dp))
        WeatherGlyph(hour.condition, hour.isDay, MaterialTheme.colorScheme.onSurface, Modifier.size(28.dp))
        Spacer(Modifier.height(6.dp))
        Text(temperature, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        Text(
            chance?.let { stringResource(R.string.forecast_chance, it) }.orEmpty(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
    }
}

@Composable
private fun DayRow(day: DayForecast, isToday: Boolean, fahrenheit: Boolean) {
    val locale = LocalConfiguration.current.locales[0]
    val label = if (isToday) stringResource(R.string.forecast_today) else day.date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
    val high = degrees(day.maxC, fahrenheit)
    val low = degrees(day.minC, fahrenheit)
    val chance = WeatherForecast.shownChance(day.precipitationChance)
    val description = itemDescription(
        label,
        stringResource(day.condition.label),
        stringResource(R.string.forecast_high_low_description, high, low),
        chance,
    )
    Row(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = description }
            .padding(horizontal = 24.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(
            chance?.let { stringResource(R.string.forecast_chance, it) }.orEmpty(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 40.dp),
        )
        Spacer(Modifier.width(8.dp))
        WeatherGlyph(day.condition, isDay = true, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            stringResource(R.string.forecast_high_low, high, low),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 72.dp),
        )
    }
}
