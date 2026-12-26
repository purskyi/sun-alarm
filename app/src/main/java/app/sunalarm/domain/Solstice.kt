package app.sunalarm.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** The four special days of the sun's year, as people at one place see them. */
enum class Solstice {
    LONGEST,
    SHORTEST,

    /** Day and night are about equal, and the days are becoming longer than the nights. */
    EQUAL_GETTING_LONGER,

    /** Day and night are about equal, and the nights are becoming longer than the days. */
    EQUAL_GETTING_SHORTER,
}

data class SolsticeDay(val kind: Solstice, val date: LocalDate) {
    fun daysFrom(today: LocalDate): Long = ChronoUnit.DAYS.between(today, date)
}

/** How long the sun is up on one day. */
sealed interface Daylight {
    data class Lasts(val length: Duration) : Daylight

    /** The sun does not set. */
    data object AllDay : Daylight

    /** The sun does not rise. */
    data object None : Daylight
}

/**
 * Finds the longest day, the shortest day and the two equal days of the year. This is only for showing: no alarm time depends on it.
 */
object SolsticeCalculator {
    /** Closer to the equator than this, all days of the year have the same length to within half an hour. */
    const val SMALLEST_LATITUDE = 4.5

    /** Height of the centre of the sun when its upper edge touches the horizon. */
    private const val HORIZON = -0.833

    /** What is special about [date], or null on an ordinary day. */
    fun on(date: LocalDate, place: Place, zone: ZoneId): Solstice? = next(date, place, zone)?.takeIf { it.date == date }?.kind

    /** The next special day, which can be [today]. Null near the equator, where no day stands out. */
    fun next(today: LocalDate, place: Place, zone: ZoneId): SolsticeDay? = following(today, place, zone).firstOrNull()

    /** The next four special days, one of each kind. Empty near the equator. */
    fun following(today: LocalDate, place: Place, zone: ZoneId): List<SolsticeDay> {
        if (abs(place.latitude) < SMALLEST_LATITUDE) return emptyList()
        val north = place.latitude > 0
        return (today.year..today.year + 1).flatMap { year ->
            listOf(
                SolsticeDay(if (north) Solstice.EQUAL_GETTING_LONGER else Solstice.EQUAL_GETTING_SHORTER, march(year).atZone(zone).toLocalDate()),
                SolsticeDay(if (north) Solstice.LONGEST else Solstice.SHORTEST, june(year).atZone(zone).toLocalDate()),
                SolsticeDay(if (north) Solstice.EQUAL_GETTING_SHORTER else Solstice.EQUAL_GETTING_LONGER, september(year).atZone(zone).toLocalDate()),
                SolsticeDay(if (north) Solstice.SHORTEST else Solstice.LONGEST, december(year).atZone(zone).toLocalDate()),
            )
        }.filter { it.date >= today }.take(4)
    }

    /** The sun crosses the equator. This is the date in calendars. The length of day and night is closest a few days beside it. */
    fun march(year: Int): Instant = crossing(LocalDate.of(year, 3, 14))

    fun september(year: Int): Instant = crossing(LocalDate.of(year, 9, 16))

    fun june(year: Int): Instant = turningPoint(LocalDate.of(year, 6, 14))

    fun december(year: Int): Instant = turningPoint(LocalDate.of(year, 12, 14))

    /** Counts by the sun of the place itself, so it is also right when the phone is set to the time of a far country. */
    fun daylight(date: LocalDate, place: Place): Daylight {
        val sunTime = ZoneOffset.ofTotalSeconds((place.longitude * 240).toInt())
        val rise = when (val event = SolarCalculator.sunrise(date, place.latitude, place.longitude, sunTime)) {
            is SunEvent.At -> event.instant
            SunEvent.PolarDay -> return Daylight.AllDay
            SunEvent.PolarNight -> return Daylight.None
        }
        val set = SolarCalculator.sunsetAfter(rise, place.latitude, place.longitude)
        if (set == null) {
            // Next to the weeks without a sunset or without a sunrise. Where the sun stands half a day later tells which.
            val later = SolarCalculator.elevation(rise.plusSeconds(43_200), place.latitude, place.longitude)
            return if (later > HORIZON) Daylight.AllDay else Daylight.None
        }
        return Daylight.Lasts(Duration.between(rise, set))
    }

    /** The moment in the two weeks after [from] at which the sun stands over the equator. */
    private fun crossing(from: LocalDate): Instant {
        var early = from.atTime(LocalTime.MIN).toEpochSecond(ZoneOffset.UTC)
        var late = early + 14 * 86_400L
        val startsNorth = north(early)
        while (late - early > 1) {
            val half = (early + late) / 2
            if (north(half) == startsNorth) early = half else late = half
        }
        return Instant.ofEpochSecond(late)
    }

    private fun north(epochSecond: Long) = SolarCalculator.elevation(Instant.ofEpochSecond(epochSecond), 90.0, 0.0) > 0

    /** The moment in the two weeks after [from] at which the sun stands furthest from the equator. */
    private fun turningPoint(from: LocalDate): Instant {
        var early = from.atTime(LocalTime.MIN).toEpochSecond(ZoneOffset.UTC)
        var late = early + 14 * 86_400L
        while (late - early > 2) {
            val third = (late - early) / 3
            if (distance(early + third) < distance(late - third)) early += third else late -= third
        }
        return Instant.ofEpochSecond((early + late) / 2)
    }

    /** Seen from the North Pole, the height of the sun is its distance from the equator in degrees. */
    private fun distance(epochSecond: Long): Double = abs(SolarCalculator.elevation(Instant.ofEpochSecond(epochSecond), 90.0, 0.0))
}
