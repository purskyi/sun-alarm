package app.sunalarm.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Days on which no repeating alarm rings, such as a holiday. Both days belong to the pause.
 *
 * Nothing has to happen for a pause to end. It is only a pair of dates that every calculation looks at, so a restart,
 * a changed clock or another time zone cannot keep it running. A pause without a last day does not exist.
 */
@ConsistentCopyVisibility
data class Pause private constructor(val from: LocalDate, val until: LocalDate) {
    val days: Int get() = (ChronoUnit.DAYS.between(from, until) + 1).toInt()

    operator fun contains(date: LocalDate): Boolean = date >= from && date <= until

    /** A one-time alarm rings during a pause too, because the person chose that day. */
    fun silences(alarm: Alarm, date: LocalDate): Boolean = !alarm.isOnce && date in this

    fun isOver(today: LocalDate): Boolean = today > until

    companion object {
        /**
         * Android puts an app to sleep, together with its alarms, when nobody has used it for "a few months".
         * A pause stays well below that, so that the first alarm after it still comes.
         */
        const val MAX_DAYS = 60

        /** Returns null when the days are in the wrong order or too many. The alarms then ring as usual. */
        fun create(from: LocalDate, until: LocalDate): Pause? =
            if (ChronoUnit.DAYS.between(from, until) in 0..<MAX_DAYS.toLong()) Pause(from, until) else null

        /** What the pickers show at first: one week from tomorrow. */
        fun suggested(today: LocalDate): Pause = Pause(today.plusDays(1), today.plusDays(7))
    }

    /** The same pause with another first day. The last day moves along when the two would not fit together. */
    fun startingOn(day: LocalDate): Pause = create(day, until) ?: Pause(day, if (until < day) day else day.plusDays(MAX_DAYS - 1L))

    /** The same pause with another last day. The first day moves along when the two would not fit together. */
    fun endingOn(day: LocalDate): Pause = create(from, day) ?: Pause(if (day < from) day else day.minusDays(MAX_DAYS - 1L), day)
}

/**
 * The days on which an alarm could ring, from yesterday on. Paused days do not count towards [span], so the search
 * always reaches the days after the pause and never ends without a ring.
 */
fun openDays(today: LocalDate, span: Int, pause: Pause?): Sequence<LocalDate> {
    // A pause cuts one week into two parts, so one more week is needed to meet every weekday as often as without it.
    val wanted = if (pause == null) span else span + 7
    return generateSequence(today.minusDays(1)) { it.plusDays(1) }.filter { pause == null || it !in pause }.take(wanted)
}

/** One week after [date], or as many weeks later as the pause needs. */
fun nextOpenWeek(date: LocalDate, pause: Pause?): LocalDate =
    generateSequence(date.plusWeeks(1)) { it.plusWeeks(1) }.first { pause == null || it !in pause }

/** The first ring of any alarm after [pause], for "First alarm after the pause". Null when no alarm is on. */
fun firstRingAfter(pause: Pause, alarms: List<Alarm>, now: Instant, place: Place?, zone: ZoneId, fallback: LocalTime): Occurrence? {
    // An early alarm can ring on the evening before its day, so the search starts one day before the pause ends.
    val start = maxOf(now, pause.until.minusDays(1).atStartOfDay(zone).toInstant())
    return alarms.filter { it.enabled }
        .mapNotNull { AlarmCalculator.upcoming(it, start, place, zone, fallback, 1, pause = pause).firstOrNull { ring -> ring.date > pause.until } }
        .minByOrNull { it.trigger }
}
