package app.sunalarm.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sunalarm.R
import app.sunalarm.alarm.Upcoming
import app.sunalarm.data.AppSettings
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.Countdown
import app.sunalarm.domain.Occurrence
import app.sunalarm.domain.SolarCalculator
import app.sunalarm.domain.SolsticeCalculator
import app.sunalarm.domain.SunDay
import app.sunalarm.domain.SunEvent
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle

enum class Banner(val text: Int, val action: Int) {
    PROBLEM(R.string.problem_banner, R.string.check),
    VOLUME(R.string.volume_banner, R.string.fix),
    TRAVEL(R.string.travel_banner, R.string.update),
    AWAKE(R.string.awake_question, R.string.awake_yes),
    LOST(R.string.lost_banner, R.string.check),
    STOPPED(R.string.stopped_banner, R.string.check),
    UPDATED(R.string.updated_banner, R.string.check),
}

@Composable
fun HomeScreen(
    settings: AppSettings,
    upcoming: Upcoming,
    banners: List<Banner>,
    onBanner: (Banner) -> Unit,
    onEdit: (Alarm?) -> Unit,
    onToggle: (Alarm) -> Unit,
    onSettings: () -> Unit,
    onSkipOrPause: () -> Unit,
    onSkip: (Alarm, LocalDate) -> Unit,
    onEndPause: () -> Unit,
    onTab: (Tab) -> Unit = { },
    countdown: Countdown? = null,
    onTimer: () -> Unit = { },
    onSpecialDays: () -> Unit = { },
    /** What [Banner.PROBLEM] is about. */
    problem: Int = R.string.problem_banner,
) {
    val context = LocalContext.current
    val now by currentTime()
    val zone = ZoneId.systemDefault()
    // What the scheduler has planned counts. Only an alarm that has no plan is calculated here.
    val rings = remember(settings, upcoming, now, zone) {
        settings.alarms.associateWith { alarm ->
            upcoming.rings[alarm.id]?.takeIf { alarm.enabled && it.trigger > now }?.let {
                val fresh = AlarmCalculator.occurrence(alarm, it.date, settings.place, zone, settings.fallbackTime)
                fresh.copy(trigger = it.trigger, kept = it.trigger != fresh.trigger)
            } ?: AlarmCalculator.upcoming(alarm, now, settings.place, zone, settings.fallbackTime, 1, pause = settings.pause).firstOrNull()
        }
    }
    val next = rings.entries.filter { it.key.enabled }.mapNotNull { (alarm, ring) -> ring?.let { alarm to it } }
        .minByOrNull { it.second.trigger }
    val again = upcoming.again?.takeIf { it > now && (next == null || it < next.second.trigger) }

    // The sun stands where it is now. Sliding it looks at another hour, and letting go brings it back.
    val today = now.atZone(zone).toLocalDate()
    val day = remember(settings.place, zone, today) { SunDay(today, settings.place, zone) }
    val solstice = remember(settings.place, zone, today) { settings.place?.let { SolsticeCalculator.next(today, it, zone) } }
    val present = toPath(day.partAt(now))
    val slide = remember { Animatable(0f) }
    var sliding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val part = if (sliding) slide.value else present
    val shownTime = if (sliding) day.timeAt(fromPath(part)) else now
    val colors = SunColors.at(day.minutesFromHorizon(shownTime), Look.dark)
    StatusIcons(white = colors.whiteInk)

    // Only the most urgent message. The others follow when it is dealt with.
    val status = statuses(settings, banners, next, now, zone, countdown).firstOrNull()
    val resources = LocalResources.current
    val noticeText: (Banner) -> String = { banner ->
        val name = settings.place?.name
        when {
            banner == Banner.PROBLEM -> resources.getString(problem)
            banner == Banner.TRAVEL && name != null -> resources.getString(R.string.travel_banner_place, name)
            else -> resources.getString(banner.text)
        }
    }

    TwoParts(
        scene = { modifier ->
            SunScene(SunPath.DAY, { part }, { colors }, modifier.testTag("sky"), solstice = solstice?.takeIf { it.date == today }?.kind) { target ->
                scope.launch {
                    if (target != null) {
                        sliding = true
                        slide.snapTo(target)
                    } else {
                        slide.animateTo(present, spring(stiffness = Spring.StiffnessMediumLow))
                        sliding = false
                    }
                }
            }
        },
        header = { clockSize ->
            Tabs(Tab.ALARM, colors.ink, onTab, onSettings)
            Text(
                when {
                    sliding -> stringResource(R.string.sun_at, formatTime(context, shownTime, zone))
                    again != null -> stringResource(R.string.rings_again)
                    else -> next?.let { (alarm, ring) -> listOfNotNull(nextText(context, ring.trigger, zone), alarm.label).joinToString(", ") }.orEmpty()
                },
                Modifier.padding(horizontal = Look.Margin), colors.ink, style = MaterialTheme.typography.labelLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (again != null) {
                val label = stringResource(R.string.next_alarm, formatDayAndTime(context, again, zone))
                BigClock(
                    formatTime(context, again, zone), colors.ink, clockSize,
                    Modifier.testTag("next_time").clearAndSetSemantics { contentDescription = label },
                )
                Text(
                    stringResource(if (upcoming.waitingForAnswer != null) R.string.again_no_answer else R.string.again_snoozed),
                    Modifier.padding(horizontal = Look.Margin), colors.ink, style = MaterialTheme.typography.titleMedium,
                )
            } else if (next == null) {
                Text(
                    stringResource(R.string.no_alarm_on), Modifier.fillMaxWidth().padding(horizontal = Look.Margin, vertical = 16.dp),
                    colors.ink, style = MaterialTheme.typography.headlineMedium,
                )
            } else {
                val (alarm, ring) = next
                val label = stringResource(R.string.next_alarm, formatDayAndTime(context, ring.trigger, zone))
                BigClock(
                    formatTime(context, ring.trigger, zone), colors.ink, clockSize,
                    Modifier.testTag("next_time").clearAndSetSemantics { contentDescription = label },
                )
                SunriseLine(alarm, ring, zone, colors.ink, Modifier.padding(horizontal = Look.Margin))
            }
        },
        button = {
            // The most important message never needs scrolling, not even on a small phone with large text.
            if (status != null) StatusRow(status, zone, noticeText, onBanner, onSkip, onEndPause, onTimer)
            BottomButton(stringResource(R.string.add_alarm), { onEdit(null) }, colors)
        },
    ) {
        val place = settings.place
        if (place != null && solstice != null && solstice.daysFrom(today) <= SOLSTICE_NOTICE_DAYS) {
            Column(Modifier.padding(horizontal = Look.Margin)) {
                SolsticeRow(solstice, today, place, onSpecialDays)
                Rule()
            }
        }
        settings.alarms.forEachIndexed { index, alarm ->
            if (index > 0) Column(Modifier.padding(horizontal = Look.Margin)) { Rule() }
            val on = upcoming.showsOn(alarm, now, zone)
            AlarmRow(alarm, rings[alarm], on, today, zone, colors, onClick = { onEdit(alarm) }, onToggle = { onToggle(alarm) })
        }
        Column(Modifier.padding(horizontal = Look.Margin)) {
            Rule()
            NextDaysTitle(settings, next?.second, today, onSkipOrPause)
            FiveDays(settings, now, zone)
        }
    }
}

/** From 0 at sunrise and 1 at sunset to a place on [SunPath.DAY], and back. */
fun toPath(part: Float): Float = (SunPath.NIGHT + part * (1 - 2 * SunPath.NIGHT)).coerceIn(0f, 1f)

private fun fromPath(place: Float): Float = (place - SunPath.NIGHT) / (1 - 2 * SunPath.NIGHT)

/** "Sunrise 05:53 → Alarm 05:23" and "30 min before" on its own line. */
@Composable
fun SunriseLine(alarm: Alarm, ring: Occurrence, zone: ZoneId, color: Color, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val spoken = spokenLine(context, alarm, ring, zone)
    Column(modifier.clearAndSetSemantics { contentDescription = spoken }) {
        Text(sunriseLine(context, alarm, ring, zone), color = color, style = MaterialTheme.typography.titleMedium)
        reasonLine(context, alarm, ring, zone)?.let { Text(it, color = color, style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
fun BannerRow(banner: Banner, text: String, onClick: () -> Unit) = MessageRow(
    text, stringResource(banner.action), warning = banner != Banner.AWAKE && banner != Banner.UPDATED, onClick = onClick,
)

@Composable
internal fun TimerStatus(countdown: Countdown, onClick: () -> Unit) {
    val now by currentMoment(countdown.end != null, stepMs = 200)
    val left = formatLeft(locale(LocalContext.current), countdown.leftMs(now))
    MessageRow(stringResource(R.string.timer_left, left), stringResource(R.string.open), onClick = onClick)
}

/** A message on a dark row with one button. */
@Composable
fun MessageRow(text: String, action: String, warning: Boolean = false, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().background(if (warning) Look.Warning else Look.Notice).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f).padding(start = Look.Margin), Look.White, style = MaterialTheme.typography.titleSmall)
    WordButton(action, onClick, Look.White)
}

/** The next five mornings in five equal columns: day, first alarm, sunrise. */
@Composable
private fun FiveDays(settings: AppSettings, now: Instant, zone: ZoneId) {
    val context = LocalContext.current
    val today = now.atZone(zone).toLocalDate()
    // Large text gets the full width, one day below the other.
    val large = LocalDensity.current.fontScale > 1.3f
    FiveParts(large) { part ->
        repeat(5) { index ->
            val date = today.plusDays(index + 1L)
            val sunrise = remember(settings.place, date, zone) {
                settings.place?.let { SolarCalculator.sunrise(date, it.latitude, it.longitude, zone) as? SunEvent.At }
            }
            val off = stringResource(if (settings.pause?.contains(date) == true) R.string.paused else R.string.off)
            val rings = ringsOn(settings, date, zone)
            val first = rings.firstOrNull()?.let { formatTime(context, it.trigger, zone) } ?: off
            val more = rings.size - 1
            val alarm = if (more > 0) stringResource(R.string.and_more, first, more) else first
            val alarmSpoken = if (more > 0) stringResource(R.string.and_more_spoken, first, more) else first
            val rise = sunrise?.let { formatTime(context, it.instant, zone) } ?: "–"
            val spoken = stringResource(
                R.string.day_spoken, date.dayOfWeek.getDisplayName(TextStyle.FULL, locale(context)), alarmSpoken, rise,
            )
            val day = date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale(context))
            if (large) {
                Column(part.padding(vertical = 6.dp).clearAndSetSemantics { contentDescription = spoken }) {
                    Text(day, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(alarm)
                    Text("↑ $rise", color = Look.SoftInk, style = MaterialTheme.typography.bodySmall)
                }
                return@repeat
            }
            Column(part.padding(end = 6.dp).clearAndSetSemantics { contentDescription = spoken }) {
                val size = TextAutoSize.StepBased(6.sp, 16.sp, 0.5.sp)
                Text(day, fontWeight = FontWeight.Bold, maxLines = 1, autoSize = size)
                Text(alarm, maxLines = 1, autoSize = size)
                Text("↑ $rise", color = Look.SoftInk, maxLines = 1, autoSize = TextAutoSize.StepBased(6.sp, 13.sp, 0.5.sp))
            }
        }
    }
}

@Composable
private fun FiveParts(large: Boolean, content: @Composable (Modifier) -> Unit) {
    val modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp)
    if (large) Column(modifier) { content(Modifier.fillMaxWidth()) } else Row(modifier) { content(Modifier.weight(1f)) }
}

private fun ringsOn(settings: AppSettings, date: LocalDate, zone: ZoneId): List<Occurrence> = settings.alarms
    .filter { it.enabled && it.ringsOn(date) && settings.pause?.silences(it, date) != true }
    .map { AlarmCalculator.occurrence(it, date, settings.place, zone, settings.fallbackTime) }
    .sortedBy { it.trigger }

@Composable
private fun AlarmRow(
    alarm: Alarm,
    ring: Occurrence?,
    on: Boolean,
    today: LocalDate,
    zone: ZoneId,
    colors: SunColors,
    onClick: () -> Unit,
    onToggle: () -> Unit,
) {
    val context = LocalContext.current
    val time = ring?.let { formatTime(context, it.trigger, zone) } ?: alarm.fixedTime?.let { formatTime(context, it) } ?: "–"
    val ink = if (on) Look.Ink else Look.SoftInk
    val clock: @Composable (Modifier) -> Unit = {
        Text(time, it, ink, style = Look.Clock, maxLines = 1, autoSize = TextAutoSize.StepBased(16.sp, 30.sp, 1.sp))
    }
    val words: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            Text(daysText(context, alarm, on, today), color = ink, style = MaterialTheme.typography.titleSmall)
            alarm.label?.let { Text(it, color = ink, style = MaterialTheme.typography.bodySmall) }
            Text(rowText(context, alarm, ring, zone), color = Look.SoftInk, style = MaterialTheme.typography.bodySmall)
            alarm.skippedDay(LocalDate.now(zone))?.let {
                Text(stringResource(R.string.skips, shortDate(context, it)), color = ink, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    Column(Modifier.padding(horizontal = Look.Margin)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val open = Modifier.weight(1f).testTag("alarm_${alarm.id}")
                .clickable(onClickLabel = stringResource(R.string.edit_alarm), onClick = onClick).padding(vertical = 14.dp)
            // Large text gets the full width, one part below the other.
            if (LocalDensity.current.fontScale > 1.3f) {
                Column(open) {
                    clock(Modifier)
                    words(Modifier)
                }
            } else {
                Row(open, verticalAlignment = Alignment.CenterVertically) {
                    clock(Modifier.width(98.dp).padding(end = 8.dp))
                    words(Modifier.weight(1f).padding(end = 12.dp))
                }
            }
            SunSwitch(on, { onToggle() }, stringResource(R.string.alarm_switch, listOfNotNull(time, alarm.label).joinToString(", ")), colors)
        }
    }
}
