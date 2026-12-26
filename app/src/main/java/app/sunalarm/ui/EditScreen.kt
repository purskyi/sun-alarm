package app.sunalarm.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sunalarm.R
import app.sunalarm.data.AppSettings
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.AlarmEdits
import app.sunalarm.domain.SolarCalculator
import app.sunalarm.domain.SunDay
import app.sunalarm.domain.SunEvent
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun EditScreen(
    alarm: Alarm,
    settings: AppSettings,
    onChange: (Alarm) -> Unit,
    onMessage: (Int) -> Unit,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    onPreview: () -> Unit,
    onBack: () -> Unit,
    /** True when Back would lose something. */
    changed: Boolean = false,
) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val now by currentTime()
    val forTime = when {
        alarm.fixedTime != null -> AlarmEdits.prepared(alarm, now, zone)
        alarm.days.isEmpty() -> alarm.copy(days = DayOfWeek.entries.toSet())
        else -> alarm
    }
    val ring = remember(forTime, settings, now, zone) {
        AlarmCalculator.upcoming(forTime, now, settings.place, zone, settings.fallbackTime, 1, pause = settings.pause).first()
    }
    // The sun and the sky show the hour at which the alarm would ring.
    val colors = SunColors.at(editSky(alarm, settings, now, zone), Look.dark)
    var askingTime by rememberSaveable { mutableStateOf(false) }
    var askingSave by rememberSaveable { mutableStateOf(false) }
    // One group of settings at a time, so the form stays short.
    var open by rememberSaveable { mutableStateOf("") }
    val fold = { name: String -> open = if (open == name) "" else name }
    val canSave = !alarm.limitsConflict && (alarm.days.isNotEmpty() || alarm.isOnce)
    val leave = { if (changed) askingSave = true else onBack() }
    BackHandler(onBack = leave)
    if (askingSave) SaveQuestion(canSave, onSave, onBack) { askingSave = false }
    val latest by rememberUpdatedState(alarm)
    val setOffset = { minutes: Float ->
        val value = ((minutes / Alarm.OFFSET_STEP).roundToInt() * Alarm.OFFSET_STEP).coerceIn(-Alarm.MAX_OFFSET, Alarm.MAX_OFFSET)
        if (value != latest.offsetMinutes) onChange(latest.copy(offsetMinutes = value))
    }

    TwoParts(
        scene = { modifier ->
            if (alarm.fixedTime != null) {
                val part = remember(ring, settings.place, zone) { toPath(SunDay(ring.date, settings.place, zone).partAt(ring.trigger)) }
                SunScene(SunPath.DAY, { part }, { colors }, modifier)
                return@TwoParts
            }
            val label = stringResource(R.string.offset_slider)
            val value = offsetText(context, alarm.offsetMinutes)
            Box(modifier) {
                SunScene(
                    SunPath.MORNING, { (alarm.offsetMinutes + 120) / 240f }, { colors },
                    // Screen readers and keyboards get the sun as a slider with 5-minute steps.
                    Modifier.matchParentSize().testTag("offset").semantics {
                        contentDescription = label
                        stateDescription = value
                        progressBarRangeInfo = ProgressBarRangeInfo(alarm.offsetMinutes.toFloat(), -120f..120f, 47)
                        setProgress {
                            setOffset(it)
                            true
                        }
                    },
                ) { part -> if (part != null) setOffset(part * 240 - 120) }
                // Screen readers already know the sun as a slider.
                Text(
                    stringResource(R.string.slide_sun), Modifier.align(Alignment.BottomCenter).padding(12.dp).clearAndSetSemantics { }, colors.ink,
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall,
                )
            }
        },
        header = { clockSize ->
            Row {
                WordButton(stringResource(R.string.back), leave, colors.ink, Modifier.weight(1f))
                WordButton(stringResource(R.string.preview), onPreview, colors.ink)
            }
            if (alarm.fixedTime != null) {
                Text(
                    stringResource(R.string.tap_time, dayText(context, ring.trigger, zone)), Modifier.padding(horizontal = Look.Margin), colors.ink,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            val change = stringResource(R.string.change_alarm_time)
            BigClock(
                formatTime(context, alarm.fixedTime ?: ring.trigger.atZone(zone).toLocalTime()), colors.ink, clockSize,
                Modifier.testTag("edit_time").then(
                    if (alarm.fixedTime == null) Modifier else Modifier.clickable(onClickLabel = change, role = Role.Button) { askingTime = true },
                ),
            )
            SunriseLine(
                alarm, ring, zone, colors.ink, Modifier.padding(horizontal = Look.Margin).testTag("edit_line"),
            )
            if (alarm.fixedTime != null) {
                val sunrise = remember(ring.date, settings.place, zone) {
                    settings.place?.let { SolarCalculator.sunrise(ring.date, it.latitude, it.longitude, zone) as? SunEvent.At }
                }
                if (sunrise != null) {
                    Text(
                        stringResource(R.string.sunrise_is_at, formatTime(context, sunrise.instant, zone)),
                        Modifier.padding(horizontal = Look.Margin), colors.ink, style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (askingTime) TimeDialog(alarm.fixedTime, { askingTime = false; onChange(alarm.copy(fixedTime = it)) }, { askingTime = false })
            }
        },
        button = {
            BottomButton(
                stringResource(R.string.save), onSave, colors, enabled = canSave,
            )
        },
    ) {
        Column(Modifier.padding(horizontal = Look.Margin).padding(top = 10.dp, bottom = 24.dp)) {
            val withSun: @Composable (Modifier) -> Unit = {
                Pill(stringResource(R.string.with_the_sun), alarm.fixedTime == null, { onChange(alarm.copy(fixedTime = null)) }, it)
            }
            val atTime: @Composable (Modifier) -> Unit = {
                Pill(
                    stringResource(R.string.at_a_time), alarm.fixedTime != null,
                    { if (alarm.fixedTime == null) onChange(alarm.copy(fixedTime = LocalTime.of(7, 0))) }, it.testTag("at_a_time"),
                )
            }
            // Large text gets the full width, one below the other.
            if (LocalDensity.current.fontScale > 1.3f) {
                Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    withSun(Modifier.fillMaxWidth())
                    atTime(Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    withSun(Modifier.weight(1f))
                    atTime(Modifier.weight(1f))
                }
            }
            if (alarm.fixedTime == null) {
                OffsetButtons(alarm) { setOffset(it.toFloat()) }
            }
            Days(alarm, onChange)
            if (alarm.isOnce) {
                Text(
                    stringResource(R.string.rings_once, formatDayAndTime(context, ring.trigger, zone)), Modifier.padding(bottom = 14.dp).testTag("rings_once"),
                    Look.SoftInk, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (alarm.fixedTime == null) {
                FoldRow(stringResource(R.string.limits), limitsText(context, alarm), open == "limits", { fold("limits") }, Modifier.testTag("limits")) {
                    LimitRow(R.string.not_before, alarm.notBefore, LocalTime.of(6, 0), colors) { onChange(alarm.copy(notBefore = it)) }
                    LimitRow(R.string.not_after, alarm.notAfter, LocalTime.of(8, 0), colors) { onChange(alarm.copy(notAfter = it)) }
                }
            }
            if (alarm.limitsConflict) Text(stringResource(R.string.limits_conflict), Modifier.padding(bottom = 12.dp), Look.Bad)
            LabelRow(alarm, onChange)
            SoundRow(alarm, open == "sound", { fold("sound") }, onChange, onMessage)
            val vibrate = stringResource(R.string.vibrate)
            FormRow(vibrate) { SunSwitch(alarm.vibrate, { onChange(alarm.copy(vibrate = it)) }, vibrate, colors) }
            FoldRow(
                stringResource(R.string.snooze), stringResource(R.string.minutes_short, alarm.snoozeMinutes), open == "snooze", { fold("snooze") },
                Modifier.testTag("snooze_row"),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Alarm.SNOOZE_CHOICES.forEach { minutes ->
                        Pill(
                            stringResource(R.string.minutes_short, minutes), alarm.snoozeMinutes == minutes,
                            { onChange(alarm.copy(snoozeMinutes = minutes)) }, Modifier.weight(1f),
                        )
                    }
                }
            }
            Text(stringResource(R.string.ring_limit), Modifier.padding(bottom = 14.dp), Look.SoftInk, style = MaterialTheme.typography.bodySmall)
            SwitchRow(
                stringResource(R.string.wake_check), stringResource(R.string.wake_check_why), alarm.wakeCheck,
                { onChange(alarm.copy(wakeCheck = it)) }, colors,
            )
            if (onDelete != null) {
                Rule()
                SideButton(stringResource(R.string.delete), onDelete, Modifier.fillMaxWidth().padding(top = 16.dp))
            }
        }
    }
}

/** The sun was moved but not saved, and the large time already looks as if it were. */
@Composable
private fun SaveQuestion(canSave: Boolean, onSave: () -> Unit, onDrop: () -> Unit, onStay: () -> Unit) = AlertDialog(
    onDismissRequest = onStay,
    title = { Text(stringResource(R.string.save_question)) },
    confirmButton = { if (canSave) TextButton({ onStay(); onSave() }) { Text(stringResource(R.string.save)) } },
    dismissButton = { TextButton({ onStay(); onDrop() }) { Text(stringResource(R.string.do_not_save)) } },
)

private fun limitsText(context: Context, alarm: Alarm): String {
    val from = alarm.notBefore?.let { formatTime(context, it) }
    val until = alarm.notAfter?.let { formatTime(context, it) }
    return when {
        from != null && until != null -> context.getString(R.string.limits_between, from, until)
        from != null -> context.getString(R.string.limited_not_before, from)
        until != null -> context.getString(R.string.limited_not_after, until)
        else -> context.getString(R.string.limits_none)
    }
}

/** The same choice as sliding the sun, for exact taps. */
@Composable
private fun OffsetButtons(alarm: Alarm, onOffset: (Int) -> Unit) {
    val earlierSpoken = stringResource(R.string.earlier)
    val laterSpoken = stringResource(R.string.later)
    val earlier: @Composable (Modifier) -> Unit = {
        SideButton(stringResource(R.string.earlier_word), { onOffset(alarm.offsetMinutes - 5) }, it.semantics { contentDescription = earlierSpoken }, alarm.offsetMinutes > -120)
    }
    val later: @Composable (Modifier) -> Unit = {
        SideButton(stringResource(R.string.later_word), { onOffset(alarm.offsetMinutes + 5) }, it.semantics { contentDescription = laterSpoken }, alarm.offsetMinutes < 120)
    }
    val offset: @Composable (Modifier) -> Unit = {
        Text(offsetText(LocalContext.current, alarm.offsetMinutes), it, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall)
    }
    // Large text gets the full width, one part below the other.
    if (LocalDensity.current.fontScale > 1.3f) {
        Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            offset(Modifier.fillMaxWidth())
            earlier(Modifier.fillMaxWidth())
            later(Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            earlier(Modifier)
            offset(Modifier.weight(1f))
            later(Modifier)
        }
    }
}

@Composable
private fun Days(alarm: Alarm, onChange: (Alarm) -> Unit) {
    val locale = locale(LocalContext.current)
    Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DayOfWeek.entries.forEach { day ->
            val on = day in alarm.days
            Pill(
                day.getDisplayName(TextStyle.NARROW, locale), on,
                { onChange(alarm.copy(days = if (on) alarm.days - day else alarm.days + day)) },
                Modifier.weight(1f), day.getDisplayName(TextStyle.FULL, locale),
            )
        }
    }
    if (alarm.days.isEmpty() && !alarm.isOnce) Text(stringResource(R.string.choose_a_day), Modifier.padding(bottom = 10.dp), Look.Bad)
}

/** Minutes from the horizon at the moment the alarm would ring, which gives the edit screen its colors. */
fun editSky(alarm: Alarm, settings: AppSettings, now: Instant, zone: ZoneId): Float {
    val time = alarm.fixedTime ?: return alarm.offsetMinutes.toFloat()
    val date = AlarmEdits.nextDate(time, now, zone)
    return SunDay(date, settings.place, zone).minutesFromHorizon(date.atTime(time).atZone(zone).toInstant())
}

@Composable
private fun LabelRow(alarm: Alarm, onChange: (Alarm) -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    val name = stringResource(R.string.label)
    FormRow(name, Modifier.testTag("label").clickable(onClickLabel = stringResource(R.string.edit_label), role = Role.Button) { asking = true }) {
        Text(
            alarm.label ?: stringResource(R.string.no_label), Modifier.widthIn(max = 200.dp),
            if (alarm.label == null) Look.SoftInk else Look.Ink, textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
    if (!asking) return
    var text by rememberSaveable { mutableStateOf(alarm.label.orEmpty()) }
    AlertDialog(
        onDismissRequest = { asking = false },
        confirmButton = {
            TextButton({ asking = false; onChange(alarm.copy(label = Alarm.cleanLabel(text))) }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.cancel)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    text, { text = it.take(Alarm.MAX_LABEL) }, Modifier.fillMaxWidth().testTag("label_text"),
                    label = { Text(name) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                Text(stringResource(R.string.label_why), Modifier.padding(top = 8.dp), Look.SoftInk, style = MaterialTheme.typography.bodySmall)
            }
        },
    )
}

@Composable
private fun LimitRow(label: Int, value: LocalTime?, start: LocalTime, colors: SunColors, onChange: (LocalTime?) -> Unit) {
    val context = LocalContext.current
    var asking by rememberSaveable { mutableStateOf(false) }
    val name = stringResource(label)
    FormRow(name) {
        if (value != null) {
            val change = stringResource(R.string.change_time, name)
            WordButton(formatTime(context, value), { asking = true }, Look.Ink, Modifier.semantics { contentDescription = change })
        }
        SunSwitch(value != null, { onChange(if (it) start else null) }, name, colors)
    }
    if (asking && value != null) {
        TimeDialog(value, { asking = false; onChange(it) }, { asking = false })
    }
}

@Composable
private fun SoundRow(alarm: Alarm, open: Boolean, onOpen: () -> Unit, onChange: (Alarm) -> Unit, onMessage: (Int) -> Unit) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        // The answer comes from another app, so it is checked before it is used.
        val uri = pickedSound(result.data)
        if (uri != null && canOpen(context, uri)) onChange(alarm.copy(soundUri = uri.toString())) else onMessage(R.string.sound_unreadable)
    }
    val title by produceState<String?>(null, alarm.soundUri) {
        value = alarm.soundUri?.takeIf { it != Alarm.CHIMES }?.let { withContext(Dispatchers.IO) { soundTitle(context, it) } }
    }
    val pick = {
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, alarm.soundUri?.takeIf { it != Alarm.CHIMES }?.let(Uri::parse))
        runCatching { picker.launch(intent) }.onFailure { onMessage(R.string.no_screen) }
        Unit
    }
    val name = when (alarm.soundUri) {
        null -> stringResource(R.string.music)
        Alarm.CHIMES -> stringResource(R.string.bundled_sound)
        else -> title ?: stringResource(R.string.phone_sound)
    }
    val short = if (alarm.fadeSeconds == 0) stringResource(R.string.fade_off_short) else stringResource(R.string.fade_short, alarm.fadeSeconds)
    FoldRow(stringResource(R.string.sound), "$name, $short", open, onOpen, Modifier.testTag("sound")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (alarm.soundUri != null) {
                SideButton(stringResource(R.string.use_music), { onChange(alarm.copy(soundUri = null)) }, Modifier.fillMaxWidth().testTag("use_music"))
            }
            if (alarm.soundUri != Alarm.CHIMES) {
                SideButton(
                    stringResource(R.string.use_bundled), { onChange(alarm.copy(soundUri = Alarm.CHIMES)) }, Modifier.fillMaxWidth().testTag("use_chimes"),
                )
            }
            SideButton(stringResource(R.string.choose_sound), pick, Modifier.fillMaxWidth())
        }
        val fade = if (alarm.fadeSeconds == 0) stringResource(R.string.fade_off) else stringResource(R.string.fade_in, alarm.fadeSeconds)
        Text(fade, Modifier.padding(top = 14.dp), style = MaterialTheme.typography.titleSmall)
        Slider(
            alarm.fadeSeconds.toFloat(), { onChange(alarm.copy(fadeSeconds = (it / 10).roundToInt() * 10)) },
            Modifier.heightIn(min = 48.dp).semantics { contentDescription = fade }, valueRange = 0f..Alarm.MAX_FADE.toFloat(), steps = 11,
        )
    }
}

private fun pickedSound(data: Intent?): Uri? = runCatching {
    data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
}.getOrNull()?.takeIf { Alarm.isAllowedSound(it.toString()) }

private fun canOpen(context: Context, uri: Uri): Boolean = runCatching {
    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
}.getOrDefault(false)

private fun soundTitle(context: Context, uri: String): String? =
    runCatching { RingtoneManager.getRingtone(context, Uri.parse(uri))?.getTitle(context)?.take(80) }.getOrNull()
