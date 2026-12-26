package app.sunalarm

import app.sunalarm.domain.Daylight
import app.sunalarm.domain.Place
import app.sunalarm.domain.Solstice
import app.sunalarm.domain.SolsticeCalculator
import app.sunalarm.domain.SolsticeDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class SolsticeTest {
    private fun place(latitude: Double, longitude: Double) =
        Place.create(latitude, longitude, null, Place.Source.MANUAL, Instant.EPOCH, 0)!!

    private val berlin = place(52.52, 13.41) to ZoneId.of("Europe/Berlin")
    private val sydney = place(-33.87, 151.21) to ZoneId.of("Australia/Sydney")
    private val tromso = place(69.65, 18.96) to ZoneId.of("Europe/Oslo")

    /** Published moments of the solstices, in UTC. */
    @Test
    fun solsticesMatchThePublishedMoments() {
        val june = mapOf(2024 to "2024-06-20T20:51:00Z", 2025 to "2025-06-21T02:42:00Z", 2026 to "2026-06-21T08:24:00Z")
        val december = mapOf(2024 to "2024-12-21T09:20:00Z", 2025 to "2025-12-21T15:03:00Z", 2026 to "2026-12-21T20:50:00Z")
        june.forEach { (year, at) -> assertClose(Instant.parse(at), SolsticeCalculator.june(year)) }
        december.forEach { (year, at) -> assertClose(Instant.parse(at), SolsticeCalculator.december(year)) }
    }

    private fun assertClose(expected: Instant, actual: Instant) =
        assertTrue("$expected but was $actual", Duration.between(expected, actual).abs() < Duration.ofMinutes(20))

    @Test
    fun theHalvesOfTheEarthAreOpposite() {
        val june = LocalDate.of(2026, 6, 21)
        assertEquals(Solstice.LONGEST, SolsticeCalculator.on(june, berlin.first, berlin.second))
        assertEquals(Solstice.SHORTEST, SolsticeCalculator.on(june, sydney.first, sydney.second))
        // In Sydney the solstice of December 2026 falls on the next morning.
        assertEquals(Solstice.SHORTEST, SolsticeCalculator.on(LocalDate.of(2026, 12, 21), berlin.first, berlin.second))
        assertEquals(Solstice.LONGEST, SolsticeCalculator.on(LocalDate.of(2026, 12, 22), sydney.first, sydney.second))
        assertNull(SolsticeCalculator.on(june.plusDays(1), berlin.first, berlin.second))
        assertNull(SolsticeCalculator.on(june.minusDays(1), berlin.first, berlin.second))
    }

    @Test
    fun noDayOfTheYearIsLongerOrShorter() {
        val places = listOf(berlin, sydney, place(64.15, -21.94) to ZoneId.of("Atlantic/Reykjavik"), place(6.93, 79.86) to ZoneId.of("Asia/Colombo"))
        for ((place, zone) in places) for (year in 2024..2032) {
            val lengths = generateSequence(LocalDate.of(year, 1, 1)) { it.plusDays(1) }.takeWhile { it.year == year }
                .associateWith { (SolsticeCalculator.daylight(it, place) as Daylight.Lasts).length.seconds }
            val marked = lengths.keys.filter { SolsticeCalculator.on(it, place, zone) != null }
            assertEquals("$year at ${place.latitude}", 4, marked.size)
            val longest = marked.single { SolsticeCalculator.on(it, place, zone) == Solstice.LONGEST }
            val shortest = marked.single { SolsticeCalculator.on(it, place, zone) == Solstice.SHORTEST }
            // Neighbouring days differ by a few seconds only, and each length is rounded.
            assertTrue("$longest", lengths.values.max() - lengths.getValue(longest) <= 3)
            assertTrue("$shortest", lengths.getValue(shortest) - lengths.values.min() <= 3)
        }
    }

    @Test
    fun theNextOneIsFoundFromAnyDay() {
        var today = LocalDate.of(2025, 1, 1)
        while (today.year < 2028) {
            val next = SolsticeCalculator.next(today, berlin.first, berlin.second)!!
            assertTrue("$today", next.daysFrom(today) in 0..186)
            assertEquals(next.kind, SolsticeCalculator.on(next.date, berlin.first, berlin.second))
            today = today.plusDays(1)
        }
        assertEquals(
            listOf(
                SolsticeDay(Solstice.EQUAL_GETTING_LONGER, LocalDate.of(2027, 3, 20)), SolsticeDay(Solstice.LONGEST, LocalDate.of(2027, 6, 21)),
                SolsticeDay(Solstice.EQUAL_GETTING_SHORTER, LocalDate.of(2027, 9, 23)), SolsticeDay(Solstice.SHORTEST, LocalDate.of(2027, 12, 22)),
            ),
            SolsticeCalculator.following(LocalDate.of(2026, 12, 22), berlin.first, berlin.second),
        )
    }

    /** Published moments at which the sun crosses the equator, in UTC. */
    @Test
    fun equalDaysMatchThePublishedMoments() {
        val march = mapOf(2024 to "2024-03-20T03:06:00Z", 2025 to "2025-03-20T09:01:00Z", 2026 to "2026-03-20T14:46:00Z")
        val september = mapOf(2024 to "2024-09-22T12:44:00Z", 2025 to "2025-09-22T18:19:00Z", 2026 to "2026-09-23T00:05:00Z")
        march.forEach { (year, at) -> assertClose(Instant.parse(at), SolsticeCalculator.march(year)) }
        september.forEach { (year, at) -> assertClose(Instant.parse(at), SolsticeCalculator.september(year)) }
    }

    @Test
    fun onEqualDaysTheSunIsUpForAboutTwelveHours() {
        for ((place, zone) in listOf(berlin, sydney, tromso)) for (day in SolsticeCalculator.following(LocalDate.of(2026, 1, 1), place, zone)) {
            if (day.kind == Solstice.LONGEST || day.kind == Solstice.SHORTEST) continue
            val minutes = (SolsticeCalculator.daylight(day.date, place) as Daylight.Lasts).length.toMinutes()
            assertTrue("$day: $minutes", minutes in 715..745)
            // The name says which way it goes: compare with two weeks later.
            val later = (SolsticeCalculator.daylight(day.date.plusDays(14), place) as Daylight.Lasts).length.toMinutes()
            assertEquals("$day", day.kind == Solstice.EQUAL_GETTING_LONGER, later > minutes)
        }
    }

    @Test
    fun nearTheEquatorNoDayStandsOut() {
        val zone = ZoneId.of("Asia/Singapore")
        listOf(0.0, 1.35, -1.29, 4.4, -4.4).forEach { assertNull(SolsticeCalculator.next(LocalDate.of(2026, 6, 21), place(it, 103.8), zone)) }
        assertEquals(Solstice.LONGEST, SolsticeCalculator.on(LocalDate.of(2026, 6, 21), place(4.71, -74.07), ZoneId.of("America/Bogota")))
    }

    @Test
    fun beyondThePolarCirclesTheSunStaysUpOrDown() {
        val (place, zone) = tromso
        assertEquals(Solstice.LONGEST, SolsticeCalculator.on(LocalDate.of(2026, 6, 21), place, zone))
        assertEquals(Daylight.AllDay, SolsticeCalculator.daylight(LocalDate.of(2026, 6, 21), place))
        assertEquals(Daylight.None, SolsticeCalculator.daylight(LocalDate.of(2026, 12, 21), place))
        val southPole = place(-90.0, 0.0)
        assertEquals(Daylight.None, SolsticeCalculator.daylight(LocalDate.of(2026, 6, 21), southPole))
        assertEquals(Daylight.AllDay, SolsticeCalculator.daylight(LocalDate.of(2026, 12, 21), southPole))
    }

    @Test
    fun theLengthOfTheDayIsRight() {
        // Berlin: about 16 h 50 min in June and 7 h 39 min in December.
        val (place, zone) = berlin
        val june = (SolsticeCalculator.daylight(LocalDate.of(2026, 6, 21), place) as Daylight.Lasts).length.toMinutes()
        val december = (SolsticeCalculator.daylight(LocalDate.of(2026, 12, 21), place) as Daylight.Lasts).length.toMinutes()
        assertTrue("$june", june in 1_007..1_013)
        assertTrue("$december", december in 456..462)
    }

    /** On these days the sunrise can still be calculated and the sunset no longer. */
    @Test
    fun atTheStartOfThePolarNightTheSunDoesNotStayUp() {
        val longyearbyen = place(78.22, 15.65)
        for (start in 2024..2045) for ((place, month) in listOf(longyearbyen to 10, tromso.first to 11, place(68.85, 20.0) to 11)) {
            repeat(45) {
                val date = LocalDate.of(start, month, 1).plusDays(it.toLong())
                assertTrue("$date at ${place.latitude}", SolsticeCalculator.daylight(date, place) != Daylight.AllDay)
            }
        }
        assertEquals(Daylight.None, SolsticeCalculator.daylight(LocalDate.of(2029, 10, 26), longyearbyen))
    }

    /** Between the tropics and the polar circles the sun rises on every day, whatever the time zone of the phone. */
    @Test
    fun aFarAwayPlaceHasASunriseEveryDay() {
        val tokyo = place(35.68, 139.69)
        repeat(366) { assertTrue(SolsticeCalculator.daylight(LocalDate.of(2026, 1, 1).plusDays(it.toLong()), tokyo) is Daylight.Lasts) }
    }
}