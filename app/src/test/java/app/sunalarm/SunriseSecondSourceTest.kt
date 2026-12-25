package app.sunalarm

import app.sunalarm.domain.Place
import app.sunalarm.domain.SolarCalculator
import app.sunalarm.domain.SunDay
import app.sunalarm.domain.SunEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Checks sunrise against other formulas than the app uses: the low-precision sun position of the Astronomical Almanac
 * (0.01 degrees, 1950 to 2050) with sidereal time. It shares no code and no equation of time with SolarCalculator.
 */
class SunriseSecondSourceTest {
    private val zones = ZoneId.getAvailableZoneIds().sorted().map(ZoneId::of)

    private fun height(at: Instant, latitude: Double, longitude: Double): Double {
        val n = at.epochSecond / 86_400.0 + 2_440_587.5 - 2_451_545.0
        val g = Math.toRadians((357.528 + 0.9856003 * n).mod(360.0))
        val ecliptic = Math.toRadians((280.460 + 0.9856474 * n).mod(360.0) + 1.915 * sin(g) + 0.020 * sin(2 * g))
        val tilt = Math.toRadians(23.439 - 0.0000004 * n)
        val ascension = atan2(cos(tilt) * sin(ecliptic), cos(ecliptic))
        val declination = asin(sin(tilt) * sin(ecliptic))
        val sidereal = Math.toRadians((280.46061837 + 360.98564736629 * n).mod(360.0) + longitude)
        val lat = Math.toRadians(latitude)
        return Math.toDegrees(asin(sin(lat) * sin(declination) + cos(lat) * cos(declination) * cos(sidereal - ascension)))
    }

    private fun Random.date() = LocalDate.ofEpochDay(nextLong(20_454, 25_932)) // 2026 to 2040

    @Test
    fun randomSunrisesAndSunsetsAreAtTheHorizon() {
        val random = Random(90_833)
        var found = 0
        repeat(50_000) { case ->
            val lat = random.nextDouble(-90.0, 90.0)
            val lon = random.nextDouble(-180.0, 180.0)
            val zone = zones.random(random)
            val date = random.date()
            for (rising in listOf(true, false)) {
                val event = if (rising) SolarCalculator.sunrise(date, lat, lon, zone) else SolarCalculator.sunset(date, lat, lon, zone)
                val at = (event as? SunEvent.At)?.instant ?: continue
                found++
                val name = "case $case: $date at $lat, $lon in $zone, rising $rising, $at"
                assertEquals(name, date, at.atZone(zone).toLocalDate())
                // Within two degrees of a pole the sun moves along the horizon for days, and the NOAA method is coarser there.
                assertEquals(name, -0.833, height(at, lat, lon), if (lat in -88.0..88.0) 0.05 else 0.4)
                if (lat in -88.0..88.0) assertEquals(name, rising, height(at.plusSeconds(60), lat, lon) > height(at.minusSeconds(60), lat, lon))
            }
        }
        assertTrue("$found", found > 80_000)
    }

    /** Walks through whole local days, also in time zones far from the place, as after a flight. */
    @Test
    fun noSunriseIsOverlooked() {
        val random = Random(66)
        repeat(20_000) { case ->
            val lat = random.nextDouble(-90.0, 90.0)
            val lon = random.nextDouble(-180.0, 180.0)
            val zone = zones.random(random)
            val date = random.date()
            val start = date.atStartOfDay(zone).toInstant()
            val end = date.plusDays(1).atStartOfDay(zone).toInstant()
            val heights = generateSequence(start) { it.plusSeconds(600) }.takeWhile { it < end }.map { height(it, lat, lon) }.toList()
            // Clearly down and then clearly up. On the first and last day of a polar night or day the sun only touches the
            // horizon. The NOAA method can call that a day without sunrise, and then the fallback time is used.
            val down = heights.indexOfFirst { it < -1.30 }
            val rises = down >= 0 && heights.drop(down).any { it > -0.40 }
            val event = SolarCalculator.sunrise(date, lat, lon, zone)
            val name = "case $case: $date at $lat, $lon in $zone"
            if (rises) assertTrue("$name: $event", event is SunEvent.At)
            if (heights.all { it > -0.70 } && lat in -88.0..88.0) assertEquals(name, SunEvent.PolarDay, event)
            if (heights.all { it < -0.95 } && lat in -88.0..88.0) assertEquals(name, SunEvent.PolarNight, event)
        }
    }

    /** In Reykjavik in June the sun sets after midnight. The day on the Home screen must still be the real one. */
    @Test
    fun aSunsetAfterMidnightStillBelongsToTheDay() {
        val zone = ZoneId.of("Atlantic/Reykjavik")
        val place = Place.create(64.15, -21.94, "Reykjavik", Place.Source.CITY, Instant.EPOCH, 0)!!
        for (day in 1..365) {
            val date = LocalDate.ofYearDay(2026, day)
            val rise = (SolarCalculator.sunrise(date, place.latitude, place.longitude, zone) as SunEvent.At).instant
            val sun = SunDay(date, place, zone)
            assertEquals("$date", 0f, sun.partAt(rise), 0.001f)
            val set = sun.timeAt(1f)
            assertEquals("$date", -0.833, height(set, place.latitude, place.longitude), 0.05)
            assertTrue("$date", Duration.between(rise, set).toHours() in 3..22)
        }
    }
}
