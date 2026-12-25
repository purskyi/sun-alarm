package app.sunalarm

import app.sunalarm.domain.SolarCalculator
import app.sunalarm.domain.SunEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs

/** Compares every day of 19 city-years with tables downloaded from the NOAA solar calculator. */
class SolarCalculatorTest {
    private class Row(val city: String, val date: LocalDate, val lat: Double, val lon: Double, val zone: ZoneId, val noaa: String)

    private val rows: List<Row> by lazy {
        val result = mutableListOf<Row>()
        var head = emptyList<String>()
        val text = checkNotNull(javaClass.classLoader?.getResource("noaa_sunrise.csv")).readText()
        text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
            if (line.startsWith("@")) {
                head = line.drop(1).split(",")
                return@forEach
            }
            val (city, lat, lon, zone, year) = head
            val cells = line.split(",")
            val day = cells[0].toInt()
            val months = (1..12).filter { YearMonth.of(year.toInt(), it).lengthOfMonth() >= day }
            assertEquals("$city $day", months.size, cells.size - 1)
            months.forEachIndexed { i, month ->
                result += Row(
                    "$city $year", LocalDate.of(year.toInt(), month, day), lat.toDouble(), lon.toDouble(),
                    ZoneId.of(zone), cells[i + 1],
                )
            }
        }
        result
    }

    private fun minutesOff(row: Row, event: SunEvent.At): Long {
        val expected = LocalTime.parse(row.noaa).toSecondOfDay()
        val actual = event.instant.atZone(row.zone).toLocalTime().toSecondOfDay()
        val difference = abs(expected - actual)
        return Duration.ofSeconds(minOf(difference, 86_400 - difference).toLong()).toSeconds()
    }

    @Test
    fun everyDayIsWithinTwoMinutesOfNoaa() {
        assertTrue("rows: ${rows.size}", rows.size > 6_900)
        val wrong = rows.filter { it.noaa != "-" }.mapNotNull { row ->
            val event = SolarCalculator.sunrise(row.date, row.lat, row.lon, row.zone)
            when {
                event !is SunEvent.At -> "${row.city} ${row.date}: NOAA ${row.noaa}, app $event"
                minutesOff(row, event) > 120 ->
                    "${row.city} ${row.date}: NOAA ${row.noaa}, app ${event.instant.atZone(row.zone)}"
                else -> null
            }
        }
        assertEquals(wrong.take(20).joinToString("\n"), 0, wrong.size)
    }

    @Test
    fun daysWithoutSunriseMatchNoaa() {
        val none = rows.filter { it.noaa == "-" }
        assertTrue(none.size > 300)
        val wrong = none.filter { SolarCalculator.sunrise(it.date, it.lat, it.lon, it.zone) is SunEvent.At }
        assertEquals(wrong.joinToString("\n") { "${it.city} ${it.date}" }, 0, wrong.size)
    }

    @Test
    fun polarDayAndNightAreToldApart() {
        val oslo = ZoneId.of("Europe/Oslo")
        val mcmurdo = ZoneId.of("Antarctica/McMurdo")
        fun at(date: String, lat: Double, lon: Double, zone: ZoneId) =
            SolarCalculator.sunrise(LocalDate.parse(date), lat, lon, zone)
        assertEquals(SunEvent.PolarDay, at("2026-06-21", 69.65, 18.96, oslo))
        assertEquals(SunEvent.PolarNight, at("2026-12-21", 69.65, 18.96, oslo))
        assertEquals(SunEvent.PolarDay, at("2026-12-21", -77.85, 166.67, mcmurdo))
        assertEquals(SunEvent.PolarNight, at("2026-06-21", -77.85, 166.67, mcmurdo))
        assertEquals(SunEvent.PolarDay, at("2026-06-21", 90.0, 0.0, ZoneId.of("UTC")))
        assertEquals(SunEvent.PolarNight, at("2026-06-21", -90.0, 0.0, ZoneId.of("UTC")))
    }

    @Test
    fun leapDayFitsBetweenItsNeighbours() {
        val zone = ZoneId.of("Europe/Berlin")
        val times = listOf("2028-02-28", "2028-02-29", "2028-03-01").map {
            val event = SolarCalculator.sunrise(LocalDate.parse(it), 52.52, 13.41, zone) as SunEvent.At
            assertEquals(LocalDate.parse(it), event.instant.atZone(zone).toLocalDate())
            event.instant.atZone(zone).toLocalTime()
        }
        assertTrue(times[0] > times[1] && times[1] > times[2])
        assertTrue(Duration.between(times[2], times[0]).toMinutes() in 3..6)
    }

    @Test
    fun sunIsAtTheHorizonAtSunriseAndSunset() {
        val zone = ZoneId.of("Asia/Tokyo")
        val date = LocalDate.of(2026, 9, 1)
        val rise = SolarCalculator.sunrise(date, 35.68, 139.69, zone) as SunEvent.At
        val set = SolarCalculator.sunset(date, 35.68, 139.69, zone) as SunEvent.At
        assertEquals(-0.833, SolarCalculator.elevation(rise.instant, 35.68, 139.69), 0.05)
        assertEquals(-0.833, SolarCalculator.elevation(set.instant, 35.68, 139.69), 0.05)
        assertTrue(rise.instant < set.instant)
    }
}
