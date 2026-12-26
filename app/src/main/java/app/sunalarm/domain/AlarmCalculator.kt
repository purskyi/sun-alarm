package app.sunalarm.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Turns alarm settings into ring times. Pure code with no Android classes. */
object AlarmCalculator {
    /** Weekdays always refer to the day of the sunrise, even when an early alarm rings before midnight. */
    fun occurrence(alarm: Alarm, date: LocalDate, place: Place?, zone: ZoneId, fallback: LocalTime): Occurrence {
        if (alarm.fixedTime != null) return Occurrence(date, date.at(alarm.fixedTime, zone), sunrise = null)
        val event = place?.let { SolarCalculator.sunrise(date, it.latitude, it.longitude, zone) }
        if (event !is SunEvent.At) {
            val reason = when (event) {
                SunEvent.PolarDay -> NoSunrise.POLAR_DAY
                SunEvent.PolarNight -> NoSunrise.POLAR_NIGHT
                else -> NoSunrise.NO_LOCATION
            }
            return limited(alarm, date, zone, date.at(fallback, zone), null, reason)
        }

        // Whole minutes, so the shown sunrise, offset and alarm time always add up.
        val sunrise = event.instant.truncatedTo(ChronoUnit.MINUTES)
        return limited(alarm, date, zone, sunrise.plusSeconds(alarm.offsetMinutes * 60L), sunrise, null)
    }

    private fun limited(alarm: Alarm, date: LocalDate, zone: ZoneId, wanted: Instant, sunrise: Instant?, reason: NoSunrise?): Occurrence {
        val earliest = alarm.notBefore?.let { date.at(it, zone) }
        val latest = alarm.notAfter?.let { date.at(it, zone) }
        return when {
            earliest != null && wanted < earliest -> Occurrence(date, earliest, sunrise, reason, LimitHit.NOT_BEFORE)
            latest != null && wanted > latest -> Occurrence(date, latest, sunrise, reason, LimitHit.NOT_AFTER)
            else -> Occurrence(date, wanted, sunrise, reason)
        }
    }

    /** Moves a time that daylight saving skips forward to the next valid time. */
    internal fun LocalDate.at(time: LocalTime, zone: ZoneId): Instant = atTime(time).atZone(zone).toInstant()

    /**
     * The next [count] rings strictly after [after], in time order, leaving out a day that already rang and every paused day.
     * A one-time alarm rings during a pause too, because the person chose that day.
     */
    fun upcoming(
        alarm: Alarm,
        after: Instant,
        place: Place?,
        zone: ZoneId,
        fallback: LocalTime,
        count: Int,
        handledDate: LocalDate? = null,
        /** Without a default, so that no caller forgets it. */
        pause: Pause?,
    ): List<Occurrence> {
        if (count <= 0) return emptyList()
        if (alarm.isOnce) {
            return listOfNotNull(alarm.onceDate?.takeIf { alarm.ringsOn(it) && it != handledDate })
                .map { occurrence(alarm, it, place, zone, fallback) }.filter { it.trigger > after }
        }
        if (alarm.days.isEmpty()) return emptyList()
        val today = after.atZone(zone).toLocalDate()
        return openDays(today, 7 * count + 9, pause)
            .filter { alarm.ringsOn(it) && it != handledDate }
            .map { occurrence(alarm, it, place, zone, fallback) }
            .filter { it.trigger > after }
            .take(count)
            .toList()
            .sortedBy { it.trigger }
    }
}
