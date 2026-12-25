package app.sunalarm.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.tan

/** What the sun does on one local calendar day. */
sealed interface SunEvent {
    data class At(val instant: Instant) : SunEvent

    /** The sun stays up, so there is no sunrise or sunset. */
    data object PolarDay : SunEvent

    /** The sun stays down, so there is no sunrise or sunset. */
    data object PolarNight : SunEvent
}

/**
 * Sunrise, sunset and sun height from the NOAA solar calculator equations
 * (https://gml.noaa.gov/grad/solcalc/), which follow Jean Meeus, "Astronomical Algorithms".
 * Everything is calculated on the device.
 */
object SolarCalculator {
    /** 90 degrees, plus the sun's radius and average refraction at the horizon. */
    private const val ZENITH = 90.833
    private const val MINUTES_PER_DAY = 1440.0

    fun sunrise(date: LocalDate, latitude: Double, longitude: Double, zone: ZoneId): SunEvent =
        event(date, latitude, longitude, zone, rising = true)

    fun sunset(date: LocalDate, latitude: Double, longitude: Double, zone: ZoneId): SunEvent =
        event(date, latitude, longitude, zone, rising = false)

    /** The sunset that ends the day which began at [sunrise], even after midnight. Null if the sun does not set within a day. */
    fun sunsetAfter(sunrise: Instant, latitude: Double, longitude: Double): Instant? {
        val day = sunrise.atZone(ZoneOffset.UTC).toLocalDate()
        return (-1L..2L).mapNotNull { utcEvent(day.plusDays(it), latitude, longitude, rising = false) }
            .firstOrNull { it > sunrise && it < sunrise.plusSeconds(86_400) }
    }

    private fun event(date: LocalDate, latitude: Double, longitude: Double, zone: ZoneId, rising: Boolean): SunEvent {
        // The UTC day can differ from the local day by one in either direction, so look at the neighbours too.
        val candidates = (-1L..1L).mapNotNull { utcEvent(date.plusDays(it), latitude, longitude, rising) }
        candidates.firstOrNull { it.atZone(zone).toLocalDate() == date }?.let { return SunEvent.At(it) }

        val noon = date.atTime(12, 0).toInstant(ZoneOffset.UTC).minusSeconds((longitude * 240).toLong())
        val declination = sun(julianCentury(noon)).declination
        // The sun is up all day where the pole tilts towards it.
        return if (latitude * declination > 0) SunEvent.PolarDay else SunEvent.PolarNight
    }

    private fun utcEvent(date: LocalDate, latitude: Double, longitude: Double, rising: Boolean): Instant? {
        val midnight = date.atStartOfDay(ZoneOffset.UTC).toInstant()
        // Like NOAA: a first estimate from midnight, then a second pass at the estimated moment.
        val first = minutesUtc(midnight, latitude, longitude, rising) ?: return null
        val second = minutesUtc(midnight.plusMinutes(first), latitude, longitude, rising) ?: return null
        return midnight.plusMinutes(second)
    }

    private fun Instant.plusMinutes(minutes: Double): Instant = plusSeconds((minutes * 60).roundToLong())

    private fun minutesUtc(at: Instant, latitude: Double, longitude: Double, rising: Boolean): Double? {
        val sun = sun(julianCentury(at))
        val lat = Math.toRadians(latitude)
        val dec = Math.toRadians(sun.declination)
        val cosHour = cos(Math.toRadians(ZENITH)) / (cos(lat) * cos(dec)) - tan(lat) * tan(dec)
        if (cosHour.isNaN() || abs(cosHour) > 1) return null
        val hourAngle = Math.toDegrees(acos(cosHour)) * if (rising) 1 else -1
        return MINUTES_PER_DAY / 2 - 4 * (longitude + hourAngle) - sun.equationOfTime
    }

    /** Height of the sun's centre above the horizon, in degrees, without refraction. */
    fun elevation(at: Instant, latitude: Double, longitude: Double): Double {
        val sun = sun(julianCentury(at))
        val utcMinutes = Math.floorMod(at.epochSecond, 86_400L) / 60.0
        val solarMinutes = utcMinutes + sun.equationOfTime + 4 * longitude
        val hourAngle = Math.toRadians(solarMinutes / 4 - 180)
        val lat = Math.toRadians(latitude)
        val dec = Math.toRadians(sun.declination)
        val height = sin(lat) * sin(dec) + cos(lat) * cos(dec) * cos(hourAngle)
        return Math.toDegrees(asin(height.coerceIn(-1.0, 1.0)))
    }

    private class Sun(val declination: Double, val equationOfTime: Double)

    private fun julianCentury(at: Instant): Double {
        val julianDay = at.epochSecond / 86_400.0 + 2_440_587.5
        return (julianDay - 2_451_545.0) / 36_525.0
    }

    private fun sun(t: Double): Sun {
        val meanLongitude = (280.46646 + t * (36_000.76983 + t * 0.0003032)).mod(360.0)
        val meanAnomaly = 357.52911 + t * (35_999.05029 - 0.0001537 * t)
        val eccentricity = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val m = Math.toRadians(meanAnomaly)
        val centre = sin(m) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(2 * m) * (0.019993 - 0.000101 * t) + sin(3 * m) * 0.000289
        val node = Math.toRadians(125.04 - 1934.136 * t)
        val apparentLongitude = meanLongitude + centre - 0.00569 - 0.00478 * sin(node)
        val meanObliquity = 23 + (26 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60) / 60
        val obliquity = Math.toRadians(meanObliquity + 0.00256 * cos(node))
        val declination = Math.toDegrees(asin(sin(obliquity) * sin(Math.toRadians(apparentLongitude))))

        val y = tan(obliquity / 2).let { it * it }
        val l = Math.toRadians(meanLongitude)
        val equation = y * sin(2 * l) - 2 * eccentricity * sin(m) +
            4 * eccentricity * y * sin(m) * cos(2 * l) -
            0.5 * y * y * sin(4 * l) - 1.25 * eccentricity * eccentricity * sin(2 * m)
        return Sun(declination, Math.toDegrees(equation) * 4)
    }
}
