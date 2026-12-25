package app.sunalarm.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Sunrise and sunset of one day, for the picture on the Home screen. */
class SunDay(date: LocalDate, place: Place?, zone: ZoneId) {
    private val rise: Instant
    private val set: Instant

    init {
        val first = place?.let { SolarCalculator.sunrise(date, it.latitude, it.longitude, zone) as? SunEvent.At }?.instant
        val last = first?.let { SolarCalculator.sunsetAfter(it, place.latitude, place.longitude) }
        if (first != null && last != null) {
            rise = first
            set = last
        } else {
            // No sunrise on this day, or no place yet. A day from 6 to 18 keeps the picture useful.
            rise = date.atTime(6, 0).atZone(zone).toInstant()
            set = date.atTime(18, 0).atZone(zone).toInstant()
        }
    }

    private val length = Duration.between(rise, set).toMillis()

    /** 0 at sunrise, 1 at sunset, below 0 and above 1 at night. */
    fun partAt(time: Instant): Float = Duration.between(rise, time).toMillis().toFloat() / length

    fun timeAt(part: Float): Instant = rise.plusMillis((part.toDouble() * length).toLong())

    /** Minutes from the horizon: negative at night, positive in the day. Evening mirrors the morning. */
    fun minutesFromHorizon(time: Instant): Float =
        minOf(Duration.between(rise, time).seconds, Duration.between(time, set).seconds) / 60f
}
