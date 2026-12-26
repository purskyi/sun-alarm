package app.sunalarm.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.sunalarm.R
import app.sunalarm.alarm.Upcoming
import app.sunalarm.data.AppSettings
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.Countdown
import app.sunalarm.domain.EarlyNotice
import app.sunalarm.domain.Occurrence
import app.sunalarm.domain.Pause
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.firstRingAfter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** Leaves out one ring, or every ring between two days. */
@Composable
fun PauseScreen(
    settings: AppSettings,
    upcoming: Upcoming,
    onSkip: (Int, LocalDate?) -> Unit,
    onPause: (Pause?) -> Unit,
    onBack: () -> Unit,
) {
    val now by currentTime()
    val zone = ZoneId.systemDefault()
    Sheet(stringResource(R.string.skip_or_pause), onBack) {
        Section(stringResource(R.string.skip_title)) { SkipRows(settings, upcoming, now, zone, onSkip) }
        Section(stringResource(R.string.pause_title)) {
            PauseForm(settings, now, zone) {
                onPause(it)
                onBack()
            }
        }
    }
}

@Composable
private fun SkipRows(settings: AppSettings, upcoming: Upcoming, now: Instant, zone: ZoneId, onSkip: (Int, LocalDate?) -> Unit) {
    val context = LocalContext.current
    // A one-time alarm that has rung has nothing left to skip. One that is skipped can still be brought back.
    val alarms = settings.alarms.filter { upcoming.showsOn(it, now, zone) || it.enabled && skippedRing(settings, upcoming, it, now, zone) != null }
    Text(
        stringResource(if (alarms.isEmpty()) R.string.no_alarm_on else R.string.skip_why),
        Modifier.padding(bottom = 12.dp), Look.SoftInk,
    )
    alarms.forEach { alarm ->
        val skipped = skippedRing(settings, upcoming, alarm, now, zone)
        // The planned ring counts, as on Home. It can differ from a new calculation right after a change of place or time zone.
        val ring = skipped
            ?: upcoming.rings[alarm.id]?.takeIf { it.trigger > now }
            ?: AlarmCalculator.upcoming(alarm, now, settings.place, zone, settings.fallbackTime, 1, pause = settings.pause).firstOrNull()
                ?.let { PlannedRing(it.date, it.trigger) }
            ?: return@forEach
        val day = stringResource(R.string.day_and_time, shortDate(context, ring.date), formatTime(context, ring.trigger, zone))
        SwitchRow(stringResource(R.string.skip_ring, day), daysText(context, alarm, on = true, now.atZone(zone).toLocalDate()), skipped != null, { onSkip(alarm.id, if (it) ring.date else null) })
    }
}

/** The ring that is left out, as long as it would still be ahead. After a change of time zone that can be the moment that was planned. */
private fun skippedRing(settings: AppSettings, upcoming: Upcoming, alarm: Alarm, now: Instant, zone: ZoneId): PlannedRing? = alarm.skipDate
    ?.takeIf { alarm.copy(skipDate = null).ringsOn(it) && settings.pause?.silences(alarm, it) != true }
    ?.let { date ->
        val fresh = AlarmCalculator.occurrence(alarm, date, settings.place, zone, settings.fallbackTime)
        PlannedRing(date, fresh.trigger).takeIf { it.trigger > now } ?: upcoming.silenced[alarm.id]?.takeIf { it.date == date && it.trigger > now }
    }

private val pauseSaver = listSaver<Pause, Long>({ listOf(it.from.toEpochDay(), it.until.toEpochDay()) }) { (from, until) ->
    Pause.create(LocalDate.ofEpochDay(from), LocalDate.ofEpochDay(until))
}

@Composable
private fun PauseForm(settings: AppSettings, now: Instant, zone: ZoneId, onPause: (Pause?) -> Unit) {
    val context = LocalContext.current
    val today = now.atZone(zone).toLocalDate()
    val saved = settings.pause?.takeUnless { it.isOver(today) }
    var draft by rememberSaveable(saved, stateSaver = pauseSaver) { mutableStateOf(saved ?: Pause.suggested(today)) }

    Text(stringResource(R.string.pause_why, Pause.MAX_DAYS), Modifier.padding(bottom = 12.dp), Look.SoftInk)
    // A pause that has begun keeps its first day. A new one cannot begin in the past.
    val earliest = minOf(today, saved?.from ?: today)
    DayRow(R.string.pause_from, draft.from, earliest..today.plusYears(1)) { draft = draft.startingOn(it) }
    DayRow(R.string.pause_until, draft.until, maxOf(today, earliest)..today.plusYears(1)) { draft = draft.endingOn(it).notBefore(earliest) }
    Rule()
    val first = remember(settings, draft, now, zone) { firstRingAfter(draft, settings.alarms, now, settings.place, zone, settings.fallbackTime) }
    Text(
        if (first == null) {
            stringResource(R.string.no_alarm_on)
        } else {
            val day = shortDate(context, first.trigger.atZone(zone).toLocalDate())
            stringResource(R.string.pause_first_ring, stringResource(R.string.day_and_time, day, formatTime(context, first.trigger, zone)))
        },
        Modifier.padding(vertical = 14.dp).testTag("first_ring"), style = MaterialTheme.typography.titleSmall,
    )
    if (draft != saved && !draft.isOver(today)) {
        MainButton(stringResource(R.string.pause_start, shortDate(context, draft.until)), { onPause(draft) })
    }
    if (saved != null) SideButton(stringResource(R.string.pause_end), { onPause(null) }, Modifier.fillMaxWidth().padding(top = 8.dp))
}

/** Moving the last day can pull the first day along, but never into the past. */
private fun Pause.notBefore(day: LocalDate): Pause = if (from >= day) this else Pause.create(day, until) ?: this

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayRow(label: Int, value: LocalDate, allowed: ClosedRange<LocalDate>, onChange: (LocalDate) -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    val name = stringResource(label)
    val change = stringResource(R.string.change_time, name)
    val day = shortDate(LocalContext.current, value)
    val spoken = Modifier.semantics { contentDescription = "$day. $change" }
    // Large text gets the full width, one part below the other.
    if (LocalDensity.current.fontScale > 1.3f) {
        Rule()
        Text(name, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
        InlineButton(day, { asking = true }, spoken.fillMaxWidth())
    } else {
        FormRow(name) { InlineButton(day, { asking = true }, spoken) }
    }
    if (asking) {
        val state = rememberDatePickerState(
            value.toPickerMillis(), yearRange = allowed.start.year..allowed.endInclusive.year,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = pickedDay(utcTimeMillis) in allowed
                override fun isSelectableYear(year: Int) = year in allowed.start.year..allowed.endInclusive.year
            },
        )
        DatePickerDialog(
            onDismissRequest = { asking = false },
            confirmButton = {
                TextButton(
                    {
                        asking = false
                        state.selectedDateMillis?.let(::pickedDay)?.takeIf { it in allowed }?.let(onChange)
                    },
                ) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.cancel)) } },
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DatePicker(state, title = { Text(name, Modifier.padding(start = 24.dp, top = 16.dp)) })
            }
        }
    }
}

/** The picker counts days in UTC, whatever the time zone of the phone is. */
internal fun LocalDate.toPickerMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

internal fun pickedDay(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

/** A message on Home. Only the most urgent one is shown, above the bottom button. */
internal sealed interface Status {
    data class Notice(val banner: Banner) : Status
    data class Early(val alarm: Alarm, val ring: Occurrence) : Status
    data class Timer(val countdown: Countdown) : Status
    data class Paused(val until: LocalDate) : Status
}

internal fun mostUrgent(settings: AppSettings, banners: List<Banner>, next: Pair<Alarm, Occurrence>?, now: Instant, zone: ZoneId): Status? =
    statuses(settings, banners, next, now, zone).firstOrNull()

/**
 * All messages, the most urgent first: awake question, problem, early notice, timer, pause, travel.
 * A running timer comes after everything that concerns an alarm that could ring now.
 */
internal fun statuses(
    settings: AppSettings,
    banners: List<Banner>,
    next: Pair<Alarm, Occurrence>?,
    now: Instant,
    zone: ZoneId,
    countdown: Countdown? = null,
): List<Status> {
    val today = now.atZone(zone).toLocalDate()
    val (later, urgent) = banners.partition { it == Banner.TRAVEL }
    val early = next?.takeIf { settings.earlyNotice && EarlyNotice.isOpen(it.second.trigger, now) }?.let { Status.Early(it.first, it.second) }
    val paused = settings.pause?.takeIf { it.isQuietNow(today, next?.second) }?.let { Status.Paused(it.until) }
    return urgent.map(Status::Notice) + listOfNotNull(early, countdown?.let(Status::Timer), paused) + later.map(Status::Notice)
}

/** True from the last ring before the pause until its last day ends, also on the evening before it begins. */
internal fun Pause.isQuietNow(today: LocalDate, next: Occurrence?): Boolean =
    !isOver(today) && (today in this || next != null && next.date > until)

@Composable
internal fun StatusRow(
    status: Status,
    zone: ZoneId,
    noticeText: (Banner) -> String,
    onBanner: (Banner) -> Unit,
    onSkip: (Alarm, LocalDate) -> Unit,
    onEndPause: () -> Unit,
    onTimer: () -> Unit,
) {
    val context = LocalContext.current
    when (status) {
        is Status.Notice -> BannerRow(status.banner, noticeText(status.banner)) { onBanner(status.banner) }
        is Status.Early -> MessageRow(
            stringResource(R.string.early_status, formatTime(context, status.ring.trigger, zone)), stringResource(R.string.skip),
        ) { onSkip(status.alarm, status.ring.date) }
        is Status.Timer -> TimerStatus(status.countdown, onTimer)
        is Status.Paused -> MessageRow(
            stringResource(R.string.paused_until, shortDate(context, status.until)), stringResource(R.string.pause_end), onClick = onEndPause,
        )
    }
}

/** "Next 5 days" with the way to skip or pause, and a pause that is planned but has not begun. */
@Composable
internal fun NextDaysTitle(settings: AppSettings, next: Occurrence?, today: LocalDate, onSkipOrPause: () -> Unit) {
    val context = LocalContext.current
    val title: @Composable (Modifier) -> Unit = {
        Text(stringResource(R.string.next_days), it.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    }
    // Large text gets the full width, one below the other.
    if (LocalDensity.current.fontScale > 1.3f) {
        title(Modifier.padding(top = 12.dp))
        SideButton(stringResource(R.string.skip_or_pause), onSkipOrPause, Modifier.fillMaxWidth().padding(vertical = 8.dp))
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            title(Modifier.weight(1f))
            InlineButton(stringResource(R.string.skip_or_pause), onSkipOrPause)
        }
    }
    // Explains the arrow in front of the small times once.
    Text(stringResource(R.string.sunrise_key), Modifier.clearAndSetSemantics { }, Look.SoftInk, style = MaterialTheme.typography.bodySmall)
    val planned = settings.pause?.takeIf { !it.isOver(today) && !it.isQuietNow(today, next) } ?: return
    Text(
        stringResource(R.string.pause_planned, shortDate(context, planned.from), shortDate(context, planned.until)),
        style = MaterialTheme.typography.bodySmall, color = Look.SoftInk,
    )
}
