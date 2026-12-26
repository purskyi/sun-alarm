package app.sunalarm.widget

import app.sunalarm.alarm.Upcoming
import app.sunalarm.data.AppSettings
import app.sunalarm.data.Loaded
import app.sunalarm.data.valueOrNull
import app.sunalarm.domain.Place
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.SolarCalculator
import app.sunalarm.domain.SunEvent
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

sealed interface NextRing {
    /** [again] is true for a snooze, and for the ring that comes without an answer to "Are you awake?". */
    data class At(val time: Instant, val again: Boolean = false) : NextRing

    /** No alarm is switched on. */
    data object Off : NextRing

    /** An alarm should be on, but no ring time can be read. Never shown as "off", because that could be wrong. */
    data object Unknown : NextRing
}

sealed interface NextSunrise {
    data class At(val time: Instant) : NextSunrise

    /** The sun stays up or stays down. */
    data object None : NextSunrise
    data object NoPlace : NextSunrise

    /** The settings cannot be read now, so nothing is said about the sunrise. */
    data object Hidden : NextSunrise
}

/**
 * What the widget says. Pure code with no Android classes. The ring time comes from the scheduler and is not
 * calculated here, so the widget and Home cannot show different times. It holds no place name and no coordinates.
 */
data class WidgetFacts(
    val ring: NextRing,
    val sunrise: NextSunrise,
    /** Minutes between the sunrise and the ring. Gives the picture its colors, as on the Edit screen. */
    val fromSunrise: Float,
    /** When one of these facts is over. */
    val outdatedAt: Instant,
) {
    companion object {
        /** By then the ring itself has made the app calculate again. This is only for a ring that got lost. */
        private val AFTER_RING: Duration = Duration.ofMinutes(2)

        /** [upcoming] is what the scheduler has set, the same that Home shows. */
        fun of(upcoming: Upcoming, settings: Loaded<AppSettings>, now: Instant, zone: ZoneId): WidgetFacts {
            val place = settings.valueOrNull()?.place
            val times = upcoming.rings.values.map { NextRing.At(it.trigger) } + listOfNotNull(upcoming.again?.let { NextRing.At(it, again = true) })
            // Without a later one, a ring that is due now still counts. An older one means that nothing has been set since.
            val at = times.filter { it.time > now }.minByOrNull { it.time }
                ?: times.filter { PlanRules.due(it.time, now) == PlanRules.Due.RING }.maxByOrNull { it.time }
            val next = at?.time
            val ring = when {
                at != null -> at
                settings is Loaded.Unavailable -> NextRing.Unknown
                settings.valueOrNull()?.alarms.orEmpty().any { upcoming.showsOn(it, now, zone) } -> NextRing.Unknown
                else -> NextRing.Off
            }
            val sunrise = when {
                settings is Loaded.Unavailable -> NextSunrise.Hidden
                place == null -> NextSunrise.NoPlace
                else -> nextSunrise(place, now, zone)?.let(NextSunrise::At) ?: NextSunrise.None
            }
            return WidgetFacts(
                ring, sunrise, if (next == null || place == null) 0f else fromSunrise(next, place, zone),
                listOfNotNull(
                    next?.let { maxOf(it, now) + AFTER_RING },
                    (sunrise as? NextSunrise.At)?.time,
                    // In the far north and south the sun can come back on any day.
                    now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
                        .takeIf { sunrise == NextSunrise.None },
                    now.plus(1, ChronoUnit.DAYS),
                ).min(),
            )
        }

        private fun nextSunrise(place: Place, now: Instant, zone: ZoneId): Instant? {
            val today = now.atZone(zone).toLocalDate()
            // Whole minutes, as everywhere else in the app.
            return (-1L..2L).mapNotNull { sunrise(today.plusDays(it), place, zone).instant() }.filter { it > now }.minOrNull()
        }

        /** Counted from the closest sunrise, because an early alarm can ring before midnight. */
        private fun fromSunrise(ring: Instant, place: Place, zone: ZoneId): Float {
            val day = ring.atZone(zone).toLocalDate()
            val closest = (-1L..1L).mapNotNull { sunrise(day.plusDays(it), place, zone).instant() }
                .minByOrNull { Duration.between(it, ring).abs() }
            return when {
                closest != null -> Duration.between(closest, ring).seconds / 60f
                sunrise(day, place, zone) == SunEvent.PolarDay -> 120f
                else -> -120f
            }
        }

        private fun sunrise(date: LocalDate, place: Place, zone: ZoneId) =
            SolarCalculator.sunrise(date, place.latitude, place.longitude, zone)

        private fun SunEvent.instant(): Instant? = (this as? SunEvent.At)?.instant?.truncatedTo(ChronoUnit.MINUTES)
    }
}
