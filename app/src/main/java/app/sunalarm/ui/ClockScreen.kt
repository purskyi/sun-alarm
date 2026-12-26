package app.sunalarm.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sunalarm.R
import app.sunalarm.domain.Countdown
import app.sunalarm.domain.Daylight
import app.sunalarm.domain.Place
import app.sunalarm.domain.SolarCalculator
import app.sunalarm.domain.SolsticeCalculator
import app.sunalarm.domain.Stopwatch
import app.sunalarm.domain.SunDay
import app.sunalarm.domain.SunEvent
import app.sunalarm.location.City
import app.sunalarm.location.CityZones
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** The time now, the timer, the stopwatch, today's daylight and the time in other cities. */
@Composable
fun ClockScreen(
    place: Place?,
    cities: List<City>,
    countdown: Countdown?,
    lastTyped: Long,
    watch: Stopwatch,
    onTab: (Tab) -> Unit,
    onSettings: () -> Unit,
    onTimer: () -> Unit,
    onStartTimer: () -> Unit,
    onStopwatch: () -> Unit,
    onStartStopwatch: () -> Unit,
    onAdd: (City) -> Unit,
    onRemove: (City) -> Unit,
    onSpecialDays: () -> Unit = { },
) {
    val context = LocalContext.current
    val now by currentTime()
    val zone = ZoneId.systemDefault()
    val today = now.atZone(zone).toLocalDate()
    val day = remember(place, zone, today) { SunDay(today, place, zone) }
    val solstice = remember(place, zone, today) { place?.let { SolsticeCalculator.next(today, it, zone) } }
    val colors = SunColors.at(day.minutesFromHorizon(now))
    StatusIcons(white = colors.ink == Look.Paper)
    var searching by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<City?>(null) }

    TwoParts(
        scene = { modifier ->
            SunScene(SunPath.DAY, { toPath(day.partAt(now)) }, { colors }, modifier, solstice = solstice?.takeIf { it.date == today }?.kind)
        },
        header = { clockSize ->
            Tabs(Tab.CLOCK, colors.ink, onTab, onSettings)
            Text(
                stringResource(R.string.now_and_date, longDate(context, today)), Modifier.padding(horizontal = Look.Margin), colors.ink,
                style = MaterialTheme.typography.labelLarge,
            )
            BigClock(formatTime(context, now, zone), colors.ink, clockSize, Modifier.testTag("clock_time"))
            val sun = remember(place, zone, today) { place?.let { sunText(context, today, it, zone) } }
            if (sun != null) Text(sun, Modifier.padding(horizontal = Look.Margin), colors.ink, style = MaterialTheme.typography.titleMedium)
        },
        button = { BottomButton(stringResource(R.string.add_city), { searching = true }, colors) },
    ) {
        Column(Modifier.padding(horizontal = Look.Margin)) {
            TimerRow(countdown, lastTyped, onTimer, onStartTimer)
            Rule()
            StopwatchRow(watch, onStopwatch, onStartStopwatch)
            if (place != null) {
                Rule()
                val (light, change) = remember(place, today) { daylightToday(context, today, place) }
                Column(Modifier.padding(vertical = 14.dp).semantics(mergeDescendants = true) { }.testTag("daylight")) {
                    Text(light, style = MaterialTheme.typography.titleSmall)
                    if (change != null) Text(change, color = Look.SoftInk, style = MaterialTheme.typography.bodySmall)
                }
                if (solstice != null) {
                    Rule()
                    SolsticeRow(solstice, today, place, onSpecialDays)
                }
            }
            cities.forEach { city -> CityRow(city, now, zone) { removing = city } }
        }
    }
    if (searching) {
        CitySearch({ searching = false }) {
            searching = false
            onAdd(it)
        }
    }
    removing?.let { city ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.remove_city, city.name)) },
            confirmButton = {
                TextButton({ removing = null; onRemove(city) }) { Text(stringResource(R.string.remove), color = Look.Bad) }
            },
            dismissButton = { TextButton({ removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** The word at the right starts it at once with the time from last time. The name at the left opens it to choose another. */
@Composable
private fun TimerRow(countdown: Countdown?, lastTyped: Long, onOpen: () -> Unit, onStart: () -> Unit) {
    val locale = locale(LocalContext.current)
    val now by currentMoment(countdown?.end != null, stepMs = 200)
    if (countdown == null) {
        ToolRow(R.string.timer, stringResource(R.string.timer_start_with, formatDuration(locale, lastTyped)), onOpen, onStart)
    } else {
        ToolRow(R.string.timer, formatLeft(locale, countdown.leftMs(now)), onOpen, onOpen)
    }
}

@Composable
private fun StopwatchRow(watch: Stopwatch, onOpen: () -> Unit, onStart: () -> Unit) {
    val now by currentMoment(watch.isRunning, stepMs = 200)
    val elapsed = watch.elapsedMs(now)
    if (elapsed == 0L && !watch.isRunning) {
        ToolRow(R.string.stopwatch, stringResource(R.string.start), onOpen, onStart)
    } else {
        ToolRow(R.string.stopwatch, formatDuration(locale(LocalContext.current), elapsed), onOpen, onOpen)
    }
}

@Composable
private fun ToolRow(name: Int, value: String, onOpen: () -> Unit, onValue: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(
        Modifier.weight(1f).clickable(role = Role.Button, onClick = onOpen).heightIn(min = 60.dp).testTag("open_${stringResource(name)}"),
        contentAlignment = Alignment.CenterStart,
    ) { Text(stringResource(name), style = MaterialTheme.typography.titleSmall) }
    val spoken = stringResource(R.string.tool_and_value, stringResource(name), value)
    Box(
        Modifier.clickable(role = Role.Button, onClick = onValue).semantics { contentDescription = spoken }.heightIn(min = 60.dp).padding(start = 16.dp),
        contentAlignment = Alignment.CenterEnd,
    ) { Text(value, textDecoration = TextDecoration.Underline, style = MaterialTheme.typography.titleSmall) }
}

@Composable
private fun CityRow(city: City, now: Instant, here: ZoneId, onRemove: () -> Unit) {
    val context = LocalContext.current
    val there = remember(city) { CityZones.of(city) } ?: return
    // Large text gets the full width, one part below the other.
    val large = LocalDensity.current.fontScale > 1.3f
    val time = @Composable { Text(formatTime(context, now, there), style = Look.Clock.copy(fontSize = 24.sp), maxLines = 1) }
    Rule()
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.remove), onClick = onRemove).heightIn(min = 60.dp)
            .padding(vertical = 10.dp).testTag("city_${city.name}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(city.name, style = MaterialTheme.typography.titleSmall)
            Text(differenceText(context, now, here, there), color = Look.SoftInk, style = MaterialTheme.typography.bodySmall)
            if (large) time()
        }
        if (!large) time()
    }
}

/** "Tomorrow, 9 h ahead". */
private fun differenceText(context: Context, now: Instant, here: ZoneId, there: ZoneId): String {
    val minutes = CityZones.minutesAhead(now, here, there)
    val size = hoursText(context, abs(minutes).toLong())
    val difference = when {
        minutes > 0 -> context.getString(R.string.time_ahead, size)
        minutes < 0 -> context.getString(R.string.time_behind, size)
        else -> context.getString(R.string.same_time)
    }
    val day = when (CityZones.daysAhead(now, here, there)) {
        1 -> R.string.tomorrow
        -1 -> R.string.yesterday
        else -> return difference
    }
    return context.getString(R.string.day_and_time, context.getString(day), difference)
}

private fun longDate(context: Context, date: LocalDate): String = DateTimeFormatter
    .ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale(context), "EEEEdMMMM"), locale(context)).format(date)

private fun sunText(context: Context, date: LocalDate, place: Place, zone: ZoneId): String? {
    val rise = (SolarCalculator.sunrise(date, place.latitude, place.longitude, zone) as? SunEvent.At)?.instant ?: return null
    val set = SolarCalculator.sunsetAfter(rise, place.latitude, place.longitude) ?: return null
    return context.getString(R.string.sunrise_and_sunset, formatTime(context, rise, zone), formatTime(context, set, zone))
}

/** "7 h 59 min of daylight." and "2 min 5 s longer than yesterday." */
private fun daylightToday(context: Context, today: LocalDate, place: Place): Pair<String, String?> {
    val now = SolsticeCalculator.daylight(today, place)
    val before = SolsticeCalculator.daylight(today.minusDays(1), place)
    val text = daylightText(context, now)
    if (now !is Daylight.Lasts || before !is Daylight.Lasts) return text to null
    val seconds = now.length.seconds - before.length.seconds
    val change = when {
        // Sunrise and sunset are rounded to a second, so one second means nothing.
        abs(seconds) < 2 -> context.getString(R.string.same_as_yesterday)
        seconds > 0 -> context.getString(R.string.longer_than_yesterday, secondsText(context, seconds))
        else -> context.getString(R.string.shorter_than_yesterday, secondsText(context, -seconds))
    }
    return text to change
}
