package app.sunalarm.ui

import android.content.Context
import android.text.format.DateFormat
import app.sunalarm.R
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.LimitHit
import app.sunalarm.domain.NoSunrise
import app.sunalarm.domain.Occurrence
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

fun locale(context: Context): Locale = context.resources.configuration.locales[0]

/** Follows the 12 or 24 hour setting of the phone. */
/** With the digits of the language, as in all other texts. Java alone always uses 0 to 9. */
fun dateFormat(pattern: String, locale: Locale): DateTimeFormatter = DateTimeFormatter.ofPattern(pattern, locale).withDecimalStyle(DecimalStyle.of(locale))

fun formatTime(context: Context, time: LocalTime): String =
    dateFormat(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", locale(context)).format(time)

fun formatTime(context: Context, at: Instant, zone: ZoneId): String = formatTime(context, at.atZone(zone).toLocalTime())

fun formatDayAndTime(context: Context, at: Instant, zone: ZoneId): String {
    return context.getString(R.string.day_and_time, dayText(context, at, zone), formatTime(context, at, zone))
}

/** "Today", "Tomorrow" or a weekday. From one week on the date is added, because "Monday" would be read as the next one. */
fun dayText(context: Context, at: Instant, zone: ZoneId): String {
    val date = at.atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when {
        date == today -> context.getString(R.string.today)
        date == today.plusDays(1) -> context.getString(R.string.tomorrow)
        date > today && date < today.plusWeeks(1) -> date.dayOfWeek.getDisplayName(TextStyle.FULL, locale(context))
        else -> shortDate(context, date)
    }
}

/** A weekday with its date, such as "Fri, Dec 25", in the order that the language uses. */
fun shortDate(context: Context, date: LocalDate): String =
    dateFormat(DateFormat.getBestDateTimePattern(locale(context), "EEEdMMM"), locale(context)).format(date)

/** "Next alarm, tomorrow". The words belong together, because other languages change them. */
fun nextText(context: Context, at: Instant, zone: ZoneId): String = byDay(
    at, zone, { context.getString(R.string.next_today) }, { context.getString(R.string.next_tomorrow) },
) { context.getString(R.string.next_on, dayText(context, at, zone)) }

/** "Rings tomorrow at 06:18", after an alarm was saved. */
fun ringsText(context: Context, at: Instant, zone: ZoneId): String {
    val time = formatTime(context, at, zone)
    return byDay(
        at, zone, { context.getString(R.string.rings_today, time) }, { context.getString(R.string.rings_tomorrow, time) },
    ) { context.getString(R.string.rings_on, dayText(context, at, zone), time) }
}

private fun byDay(at: Instant, zone: ZoneId, today: () -> String, tomorrow: () -> String, other: () -> String): String =
    when (ChronoUnit.DAYS.between(LocalDate.now(zone), at.atZone(zone).toLocalDate())) {
        0L -> today()
        1L -> tomorrow()
        else -> other()
    }

/** "Sunrise 07:50 → Alarm 07:20", or "Fixed time". */
fun sunriseLine(context: Context, alarm: Alarm, next: Occurrence, zone: ZoneId): String {
    if (alarm.fixedTime != null) return context.getString(R.string.fixed_line)
    val ring = formatTime(context, next.trigger, zone)
    val sunrise = next.sunrise ?: return context.getString(R.string.no_sunrise_line, noSunriseText(context, next), ring)
    return context.getString(R.string.sunrise_line, formatTime(context, sunrise, zone), ring)
}

/** The line below it: "30 min before", or whatever else decided the time. */
fun reasonLine(context: Context, alarm: Alarm, next: Occurrence, zone: ZoneId): String? {
    val reason = when {
        next.kept -> context.getString(R.string.kept_time)
        alarm.fixedTime != null -> return null
        else -> limitText(context, next, formatTime(context, next.trigger, zone))
            ?: if (next.sunrise == null) context.getString(R.string.fallback_used) else offsetText(context, alarm.offsetMinutes)
    }
    return reason.replaceFirstChar { it.titlecase(locale(context)) }
}

/** Both lines without the arrow, for a screen reader. */
fun spokenLine(context: Context, alarm: Alarm, next: Occurrence, zone: ZoneId): String {
    val reason = reasonLine(context, alarm, next, zone)
    if (alarm.fixedTime != null) return listOfNotNull(sunriseLine(context, alarm, next, zone), reason).joinToString(", ")
    val ring = formatTime(context, next.trigger, zone)
    val sunrise = next.sunrise ?: return context.getString(R.string.no_sunrise_line_spoken, noSunriseText(context, next), ring, reason)
    return context.getString(R.string.sunrise_line_spoken, formatTime(context, sunrise, zone), ring, reason)
}

/** The small line of an alarm on Home, which already shows the time: "30 min before sunrise". */
fun rowText(context: Context, alarm: Alarm, next: Occurrence?, zone: ZoneId): String {
    val kept = next?.takeIf { it.kept }?.let { context.getString(R.string.kept_time) }
    if (alarm.fixedTime != null) return listOfNotNull(context.getString(R.string.fixed_line), kept).joinToString(", ")
    if (next != null && next.sunrise == null) return noSunriseText(context, next)
    val minutes = alarm.offsetMinutes
    val offset = when {
        minutes < 0 -> context.getString(R.string.min_before_sunrise, -minutes)
        minutes > 0 -> context.getString(R.string.min_after_sunrise, minutes)
        else -> context.getString(R.string.at_sunrise)
    }
    val limit = next?.let { limitText(context, it, formatTime(context, it.trigger, zone)) }
    return listOfNotNull(offset, kept ?: limit).joinToString(", ")
}

private fun noSunriseText(context: Context, next: Occurrence): String = context.getString(
    when (next.noSunrise) {
        NoSunrise.POLAR_DAY -> R.string.polar_day
        NoSunrise.POLAR_NIGHT -> R.string.polar_night
        else -> R.string.no_place
    },
)

private fun limitText(context: Context, next: Occurrence, ring: String): String? = when (next.limitHit) {
    LimitHit.NOT_BEFORE -> context.getString(R.string.limited_not_before, ring)
    LimitHit.NOT_AFTER -> context.getString(R.string.limited_not_after, ring)
    null -> null
}

fun offsetText(context: Context, minutes: Int): String = when {
    minutes < 0 -> context.getString(R.string.min_before, -minutes)
    minutes > 0 -> context.getString(R.string.min_after, minutes)
    else -> context.getString(R.string.at_sunrise)
}

/** The repeat days, or the date of a one-time alarm that is still [on]. */
fun daysText(context: Context, alarm: Alarm, on: Boolean, today: LocalDate): String {
    if (!alarm.isOnce) return daysText(context, alarm.days)
    val date = alarm.onceDate?.takeIf { on } ?: return context.getString(R.string.once)
    val day = when (date) {
        today -> context.getString(R.string.today)
        today.plusDays(1) -> context.getString(R.string.tomorrow)
        else -> shortDate(context, date)
    }
    return context.getString(R.string.once_on, day)
}

fun daysText(context: Context, days: Set<DayOfWeek>): String {
    val weekend = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    return when (days) {
        DayOfWeek.entries.toSet() -> context.getString(R.string.every_day)
        weekend -> context.getString(R.string.weekends)
        DayOfWeek.entries.toSet() - weekend -> context.getString(R.string.weekdays)
        else -> days.sorted().joinToString(" ") { it.getDisplayName(TextStyle.SHORT, locale(context)) }
    }
}
