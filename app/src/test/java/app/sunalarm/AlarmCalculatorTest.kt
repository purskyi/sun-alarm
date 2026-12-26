package app.sunalarm

import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.LimitHit
import app.sunalarm.domain.NoSunrise
import app.sunalarm.domain.Occurrence
import app.sunalarm.domain.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class AlarmCalculatorTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val fallback = LocalTime.of(7, 0)
    private val alarm = Alarm(id = 1, offsetMinutes = -30)

    private fun place(lat: Double, lon: Double) =
        Place.create(lat, lon, null, Place.Source.MANUAL, Instant.EPOCH, 0)!!

    private val berlinPlace = place(52.52, 13.41)

    private fun at(alarm: Alarm, date: String, place: Place? = berlinPlace, zone: ZoneId = berlin): Occurrence =
        AlarmCalculator.occurrence(alarm, LocalDate.parse(date), place, zone, fallback)

    private fun Occurrence.local(zone: ZoneId = berlin): LocalDateTime = trigger.atZone(zone).toLocalDateTime()

    private fun next(alarm: Alarm, after: String, zone: ZoneId = berlin, place: Place? = berlinPlace, handled: String? = null) =
        AlarmCalculator.upcoming(
            alarm, LocalDateTime.parse(after).atZone(zone).toInstant(), place, zone, fallback, 7, handled?.let(LocalDate::parse), pause = null
        )

    @Test
    fun skippingLeavesOutOneDayOnly() {
        // Thursday 24 December 2026, in the evening. Friday is left out, Saturday stays.
        val friday = LocalDate.parse("2026-12-25")
        val days = next(alarm.copy(skipDate = friday), "2026-12-24T20:00").map { it.date }
        assertEquals((1L..7L).map(friday::plusDays), days)
        // A weekly alarm moves on by a whole week.
        val weekly = next(alarm.copy(days = setOf(DayOfWeek.FRIDAY), skipDate = friday), "2026-12-24T20:00")
        assertEquals(friday.plusWeeks(1), weekly.first().date)
        // Once the day has passed it changes nothing.
        assertEquals(next(alarm, "2026-12-28T20:00"), next(alarm.copy(skipDate = friday), "2026-12-28T20:00"))
        assertEquals(friday, alarm.copy(skipDate = friday).skippedDay(friday))
        assertNull(alarm.copy(skipDate = friday).skippedDay(friday.plusDays(1)))
        assertNull(alarm.copy(skipDate = friday, days = setOf(DayOfWeek.MONDAY)).skippedDay(friday))
    }

    @Test
    fun everyOffsetIsKeptExactly() {
        for (offset in -120..120 step 5) {
            val ring = at(alarm.copy(offsetMinutes = offset), "2026-03-10")
            assertEquals(Duration.ofMinutes(offset.toLong()), Duration.between(ring.sunrise, ring.trigger))
            assertEquals(0, ring.trigger.epochSecond % 60)
        }
    }

    @Test
    fun alarmMovesWithSunriseWhileOffsetStays() {
        val march = at(alarm, "2026-03-10")
        val june = at(alarm, "2026-06-10")
        assertEquals(Duration.ofMinutes(-30), Duration.between(march.sunrise, march.trigger))
        assertEquals(Duration.ofMinutes(-30), Duration.between(june.sunrise, june.trigger))
        assertNotEquals(march.local().toLocalTime(), june.local().toLocalTime())
    }

    @Test
    fun offsetsOutsideTheRangeAreInvalid() {
        assertTrue(alarm.copy(offsetMinutes = -120).isValid)
        assertTrue(alarm.copy(offsetMinutes = 120).isValid)
        listOf(-125, 125, 7, Int.MIN_VALUE, Int.MAX_VALUE).forEach {
            assertEquals(false, alarm.copy(offsetMinutes = it).isValid)
        }
    }

    @Test
    fun limitsHoldInBothDirections() {
        val june = at(alarm.copy(notBefore = LocalTime.of(6, 30)), "2026-06-21")
        assertEquals(LocalTime.of(6, 30), june.local().toLocalTime())
        assertEquals(LimitHit.NOT_BEFORE, june.limitHit)

        val december = at(alarm.copy(notAfter = LocalTime.of(7, 0)), "2026-12-21")
        assertEquals(LocalTime.of(7, 0), december.local().toLocalTime())
        assertEquals(LimitHit.NOT_AFTER, december.limitHit)

        assertNull(at(alarm.copy(notBefore = LocalTime.of(4, 0), notAfter = LocalTime.of(9, 0)), "2026-03-10").limitHit)
        assertEquals(false, alarm.copy(notBefore = LocalTime.of(8, 0), notAfter = LocalTime.of(7, 0)).isValid)
    }

    @Test
    fun onlyChosenWeekdaysRing() {
        val days = setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)
        val rings = next(alarm.copy(days = days), "2026-03-10T12:00")
        assertEquals(7, rings.size)
        assertTrue(rings.all { it.date.dayOfWeek in days })
        assertEquals(LocalDate.parse("2026-03-12"), rings.first().date)
        assertEquals(emptyList<Occurrence>(), next(alarm.copy(days = emptySet()), "2026-03-10T12:00"))
    }

    @Test
    fun oneWeekdayStillGivesSevenRings() {
        assertEquals(7, next(alarm.copy(days = setOf(DayOfWeek.SUNDAY)), "2026-03-10T12:00").size)
    }

    @Test
    fun alarmBeforeMidnightBelongsToTheSunriseDay() {
        // Tromsø on 18 May 2026 has a sunrise shortly after midnight, so two hours before is the day before.
        val oslo = ZoneId.of("Europe/Oslo")
        val north = place(69.65, 18.96)
        val monday = Alarm(id = 1, offsetMinutes = -120, days = setOf(DayOfWeek.MONDAY))
        val ring = at(monday, "2026-05-18", north, oslo)
        assertEquals(LocalDate.parse("2026-05-18"), ring.date)
        assertEquals(LocalDate.parse("2026-05-17"), ring.local(oslo).toLocalDate())
        assertEquals(ring, next(monday, "2026-05-17T12:00", oslo, north).first())
    }

    @Test
    fun daylightSavingStartsAndEnds() {
        // Clocks go forward on 29 March and back on 25 October 2026. Sunrise itself hardly moves in real time.
        listOf("2026-03-28" to "2026-03-29", "2026-10-24" to "2026-10-25").forEach { (before, after) ->
            val gap = Duration.between(at(alarm, before).trigger, at(alarm, after).trigger)
            assertTrue("$gap", gap.toMinutes() in 1436..1444)
        }
        val spring = at(alarm, "2026-03-29").local().toLocalTime().toSecondOfDay() -
            at(alarm, "2026-03-28").local().toLocalTime().toSecondOfDay()
        assertTrue(spring / 60 in 56..59)
    }

    @Test
    fun limitInsideTheSkippedHourMovesForward() {
        // 02:30 does not exist on 29 March 2026 in Berlin.
        val ring = at(alarm.copy(notAfter = LocalTime.of(2, 30)), "2026-03-29")
        assertEquals(LocalTime.of(3, 30), ring.local().toLocalTime())
    }

    @Test
    fun fallbackIsUsedWithoutSunrise() {
        val oslo = ZoneId.of("Europe/Oslo")
        val north = place(69.65, 18.96)
        val summer = at(alarm, "2026-06-21", north, oslo)
        assertEquals(NoSunrise.POLAR_DAY, summer.noSunrise)
        assertEquals(LocalTime.of(7, 0), summer.local(oslo).toLocalTime())
        assertEquals(NoSunrise.POLAR_NIGHT, at(alarm, "2026-12-21", north, oslo).noSunrise)
        assertEquals(NoSunrise.NO_LOCATION, at(alarm, "2026-03-10", place = null).noSunrise)
        assertEquals(7, next(alarm, "2026-06-10T12:00", oslo, north).size)
    }

    @Test
    fun travelKeepsTheRealSunriseMoment() {
        val inBerlin = at(alarm, "2026-03-10")
        val inNewYork = at(alarm, "2026-03-10", zone = ZoneId.of("America/New_York"))
        assertEquals(inBerlin.trigger, inNewYork.trigger)
        val home = place(40.71, -74.01)
        val afterUpdate = at(alarm, "2026-03-10", home, ZoneId.of("America/New_York"))
        assertTrue(afterUpdate.local(ZoneId.of("America/New_York")).hour in 5..7)
    }

    @Test
    fun aDayThatAlreadyRangIsSkippedEvenAfterTheClockGoesBack() {
        val today = "2026-03-10"
        assertEquals(LocalDate.parse(today), next(alarm, "${today}T01:00").first().date)
        assertEquals(LocalDate.parse("2026-03-11"), next(alarm, "${today}T01:00", handled = today).first().date)
        // Setting the clock back by days must not silence those days.
        assertEquals(LocalDate.parse("2026-03-05"), next(alarm, "2026-03-05T01:00", handled = today).first().date)
    }

    @Test
    fun ringsAreAlwaysInTheFutureAndInOrder() {
        listOf("2026-02-28T23:59", "2028-02-28T12:00", "2026-12-31T23:30").forEach { start ->
            val rings = next(alarm, start)
            val now = LocalDateTime.parse(start).atZone(berlin).toInstant()
            assertTrue(rings.all { it.trigger > now })
            assertEquals(rings.sortedBy { it.trigger }, rings)
            assertEquals(rings.size, rings.distinctBy { it.date }.size)
        }
        assertTrue(next(alarm, "2028-02-28T12:00").any { it.date == LocalDate.parse("2028-02-29") })
    }

    @Test
    fun coordinatesAreCheckedAndRounded() {
        val saved = place(52.520008, 13.404954)
        assertEquals(52.52, saved.latitude, 0.0)
        assertEquals(13.4, saved.longitude, 0.0)
        listOf(91.0 to 0.0, -91.0 to 0.0, 0.0 to 181.0, Double.NaN to 0.0, 0.0 to Double.POSITIVE_INFINITY).forEach { (lat, lon) ->
            assertNull(Place.create(lat, lon, null, Place.Source.MANUAL, Instant.EPOCH, 0))
        }
    }

    @Test
    fun placeIsOldAfterSevenDays() {
        val saved = Instant.parse("2026-03-01T00:00:00Z")
        val place = Place.create(1.0, 1.0, null, Place.Source.DEVICE, saved, 0)!!
        assertEquals(false, place.isOlderThanAWeek(saved.plusSeconds(7 * 86_400)))
        assertEquals(true, place.isOlderThanAWeek(saved.plusSeconds(7 * 86_400 + 1)))
    }
}
