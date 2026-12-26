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
import java.time.format.TextStyle
import java.util.Locale

fun locale(context: Context): Locale = context.resources.configuration.locales[0]

/** Follows the 12 or 24 hour setting of the phone. */
fun formatTime(context: Context, time: LocalTime): String = DateTimeFormatter
    .ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", locale(context)).format(time)

fun formatTime(context: Context, at: Instant, zone: ZoneId): String = formatTime(context, at.atZone(zone).toLocalTime())

fun formatDayAndTime(context: Context, at: Instant, zone: ZoneId): String {
    val date = at.atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    val day = when (date) {
        today -> context.getString(R.string.today)
        today.plusDays(1) -> context.getString(R.string.tomorrow)
        else -> date.dayOfWeek.getDisplayName(TextStyle.FULL, locale(context))
    }
    return context.getString(R.string.day_and_time, day, formatTime(context, at, zone))
}

/** A weekday with its date, such as "Fri, Dec 25", in the order that the language uses. */
fun shortDate(context: Context, date: LocalDate): String = DateTimeFormatter
    .ofPattern(DateFormat.getBestDateTimePattern(locale(context), "EEEdMMM"), locale(context)).format(date)

/** "Sunrise 07:50 → Alarm 07:20 (30 min before)", or a spoken version without the arrow. */
fun sunriseLine(context: Context, alarm: Alarm, next: Occurrence, zone: ZoneId, spoken: Boolean = false): String {
    val ring = formatTime(context, next.trigger, zone)
    val sunrise = next.sunrise
    val kept = context.getString(R.string.kept_time).takeIf { next.kept }
    if (alarm.fixedTime != null) return listOfNotNull(context.getString(R.string.fixed_line), kept).joinToString(", ")
    if (sunrise == null) {
        val reason = context.getString(
            when (next.noSunrise) {
                NoSunrise.POLAR_DAY -> R.string.polar_day
                NoSunrise.POLAR_NIGHT -> R.string.polar_night
                else -> R.string.no_place
            },
        )
        val detail = kept ?: limitText(context, next, ring) ?: context.getString(R.string.fallback_used)
        return context.getString(if (spoken) R.string.no_sunrise_line_spoken else R.string.no_sunrise_line, reason, ring, detail)
    }
    val detail = kept ?: limitText(context, next, ring) ?: offsetText(context, alarm.offsetMinutes)
    return context.getString(
        if (spoken) R.string.sunrise_line_spoken else R.string.sunrise_line,
        formatTime(context, sunrise, zone), ring, detail,
    )
}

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
