package app.sunalarm.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.sunalarm.R
import app.sunalarm.data.AppSettings
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import kotlin.math.roundToInt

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
) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val now by currentTime()
    val forTime = if (alarm.days.isEmpty()) alarm.copy(days = DayOfWeek.entries.toSet()) else alarm
    val ring = remember(forTime, settings, now, zone) {
        AlarmCalculator.upcoming(forTime, now, settings.place, zone, settings.fallbackTime, 1).first()
    }
    // The sun and the sky show the hour at which the alarm would ring.
    val colors = SunColors.at(alarm.offsetMinutes.toFloat())
    val latest by rememberUpdatedState(alarm)
    val setOffset = { minutes: Float ->
        val value = ((minutes / Alarm.OFFSET_STEP).roundToInt() * Alarm.OFFSET_STEP).coerceIn(-Alarm.MAX_OFFSET, Alarm.MAX_OFFSET)
        if (value != latest.offsetMinutes) onChange(latest.copy(offsetMinutes = value))
    }

    TwoParts(
        scene = { modifier ->
            val label = stringResource(R.string.offset_slider)
            val value = offsetText(context, alarm.offsetMinutes)
            SunScene(
                SunPath.MORNING, { (alarm.offsetMinutes + 120) / 240f }, { colors },
                // Screen readers and keyboards get the sun as a slider with 5-minute steps.
                modifier.testTag("offset").semantics {
                    contentDescription = label
                    stateDescription = value
                    progressBarRangeInfo = ProgressBarRangeInfo(alarm.offsetMinutes.toFloat(), -120f..120f, 47)
                    setProgress {
                        setOffset(it)
                        true
                    }
                },
            ) { part -> if (part != null) setOffset(part * 240 - 120) }
        },
        header = { clockSize ->
            Row {
                WordButton(stringResource(R.string.back), onBack, colors.ink, Modifier.weight(1f))
                WordButton(stringResource(R.string.preview), onPreview, colors.ink)
            }
            BigClock(formatTime(context, ring.trigger, zone), colors.ink, clockSize, Modifier.testTag("edit_time"))
            SunriseLine(
                alarm, ring, zone, colors.ink, Modifier.padding(horizontal = Look.Margin).testTag("edit_line"), large = true,
            )
        },
        button = {
            BottomButton(
                stringResource(R.string.save), onSave, colors, enabled = !alarm.limitsConflict && alarm.days.isNotEmpty(),
            )
        },
    ) {
        Column(Modifier.padding(horizontal = Look.Margin).padding(top = 10.dp, bottom = 24.dp)) {
            Text(stringResource(R.string.slide_sun), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleSmall)
            OffsetButtons(alarm) { setOffset(it.toFloat()) }
            Days(alarm, onChange)
            LimitRow(R.string.not_before, alarm.notBefore, LocalTime.of(6, 0), colors) { onChange(alarm.copy(notBefore = it)) }
            LimitRow(R.string.not_after, alarm.notAfter, LocalTime.of(8, 0), colors) { onChange(alarm.copy(notAfter = it)) }
            if (alarm.limitsConflict) Text(stringResource(R.string.limits_conflict), Modifier.padding(bottom = 12.dp), Look.Bad)
            SoundRows(alarm, onChange, onMessage)
            val vibrate = stringResource(R.string.vibrate)
            FormRow(vibrate) { SunSwitch(alarm.vibrate, { onChange(alarm.copy(vibrate = it)) }, vibrate, colors) }
            FormRow(stringResource(R.string.snooze)) { }
            Row(Modifier.padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Alarm.SNOOZE_CHOICES.forEach { minutes ->
                    Pill(
                        stringResource(R.string.minutes_short, minutes), alarm.snoozeMinutes == minutes,
                        { onChange(alarm.copy(snoozeMinutes = minutes)) }, Modifier.weight(1f),
                    )
                }
            }
            SwitchRow(
                stringResource(R.string.wake_check), stringResource(R.string.wake_check_why), alarm.wakeCheck,
                { onChange(alarm.copy(wakeCheck = it)) }, colors,
            )
            if (alarm.id != 0) {
                val skipped = alarm.skippedDay(now.atZone(zone).toLocalDate())
                SwitchRow(
                    stringResource(R.string.skip_ring, shortDate(context, skipped ?: ring.date)),
                    stringResource(R.string.skip_ring_why), skipped != null,
                    { onChange(alarm.copy(skipDate = if (it) ring.date else null)) }, colors,
                )
            }
            if (onDelete != null) {
                Rule()
                SideButton(stringResource(R.string.delete), onDelete, Modifier.fillMaxWidth().padding(top = 16.dp))
            }
        }
    }
}

/** The same choice as sliding the sun, for exact taps. */
@Composable
private fun OffsetButtons(alarm: Alarm, onOffset: (Int) -> Unit) = Row(
    Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    val earlier = stringResource(R.string.earlier)
    val later = stringResource(R.string.later)
    SideButton("− 5", { onOffset(alarm.offsetMinutes - 5) }, Modifier.semantics { contentDescription = earlier }, alarm.offsetMinutes > -120)
    Text(
        offsetText(LocalContext.current, alarm.offsetMinutes), Modifier.weight(1f), textAlign = TextAlign.Center,
        style = MaterialTheme.typography.titleSmall,
    )
    SideButton("+ 5", { onOffset(alarm.offsetMinutes + 5) }, Modifier.semantics { contentDescription = later }, alarm.offsetMinutes < 120)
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
    if (alarm.days.isEmpty()) Text(stringResource(R.string.choose_a_day), Modifier.padding(bottom = 10.dp), Look.Bad)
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
private fun SoundRows(alarm: Alarm, onChange: (Alarm) -> Unit, onMessage: (Int) -> Unit) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        // The answer comes from another app, so it is checked before it is used.
        val uri = pickedSound(result.data)
        if (uri != null && canOpen(context, uri)) onChange(alarm.copy(soundUri = uri.toString())) else onMessage(R.string.sound_unreadable)
    }
    val title by produceState<String?>(null, alarm.soundUri) {
        value = alarm.soundUri?.let { withContext(Dispatchers.IO) { soundTitle(context, it) } }
    }
    val pick = {
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, alarm.soundUri?.let(Uri::parse))
        runCatching { picker.launch(intent) }.onFailure { onMessage(R.string.no_screen) }
        Unit
    }
    FormRow(
        stringResource(R.string.sound),
        Modifier.clickable(onClickLabel = stringResource(R.string.choose_sound), role = Role.Button, onClick = pick),
    ) {
        Text(
            if (alarm.soundUri == null) stringResource(R.string.bundled_sound) else title ?: stringResource(R.string.phone_sound),
            textAlign = TextAlign.End,
        )
    }
    if (alarm.soundUri != null) {
        SideButton(
            stringResource(R.string.use_bundled), { onChange(alarm.copy(soundUri = null)) },
            Modifier.fillMaxWidth().padding(bottom = 12.dp),
        )
    }
    val fade = if (alarm.fadeSeconds == 0) stringResource(R.string.fade_off) else stringResource(R.string.fade_in, alarm.fadeSeconds)
    Rule()
    Text(fade, Modifier.padding(top = 14.dp), style = MaterialTheme.typography.titleSmall)
    Slider(
        alarm.fadeSeconds.toFloat(), { onChange(alarm.copy(fadeSeconds = (it / 10).roundToInt() * 10)) },
        Modifier.heightIn(min = 48.dp).semantics { contentDescription = fade }, valueRange = 0f..Alarm.MAX_FADE.toFloat(), steps = 11,
    )
}

private fun pickedSound(data: Intent?): Uri? = runCatching {
    data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
}.getOrNull()?.takeIf { Alarm.isAllowedSound(it.toString()) }

private fun canOpen(context: Context, uri: Uri): Boolean = runCatching {
    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
}.getOrDefault(false)

private fun soundTitle(context: Context, uri: String): String? =
    runCatching { RingtoneManager.getRingtone(context, Uri.parse(uri))?.getTitle(context)?.take(80) }.getOrNull()
