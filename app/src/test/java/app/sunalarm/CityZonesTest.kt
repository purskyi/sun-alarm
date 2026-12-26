package app.sunalarm

import app.sunalarm.location.Cities
import app.sunalarm.location.CityZones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

class CityZonesTest {
    private val winter = Instant.parse("2026-12-26T10:00:00Z")
    private val summer = Instant.parse("2026-07-01T10:00:00Z")

    private fun zone(name: String): ZoneId = CityZones.of(Cities.all.first { it.name == name })!!

    @Test
    fun everyCityHasAZoneThatFitsItsPlace() {
        Cities.all.forEach { city ->
            val zone = CityZones.of(city)
            assertNotNull(city.label, zone)
            // Clocks follow the sun roughly, so a wrong zone shows up as a large difference to the longitude.
            val hours = zone!!.rules.getStandardOffset(winter).totalSeconds / 3_600.0
            assertTrue("${city.label}: $zone", abs(hours - city.longitude / 15) < 2.3)
        }
    }

    @Test
    fun differencesFollowSummerTimeAndHalfHours() {
        val berlin = zone("Berlin")
        assertEquals(-360, CityZones.minutesAhead(winter, berlin, zone("New York")))
        assertEquals(480, CityZones.minutesAhead(winter, berlin, zone("Tokyo")))
        assertEquals(420, CityZones.minutesAhead(summer, berlin, zone("Tokyo")))
        assertEquals(270, CityZones.minutesAhead(winter, berlin, zone("Delhi")))
        assertEquals(60, CityZones.minutesAhead(winter, berlin, zone("Kyiv")))
        assertEquals(0, CityZones.minutesAhead(summer, berlin, zone("Paris")))
    }

    @Test
    fun theDayCanDiffer() {
        val evening = Instant.parse("2026-12-26T20:00:00Z")
        assertEquals(1, CityZones.daysAhead(evening, zone("London"), zone("Tokyo")))
        assertEquals(-1, CityZones.daysAhead(evening, zone("Tokyo"), zone("London")))
        assertEquals(0, CityZones.daysAhead(evening, zone("London"), zone("Berlin")))
    }
}
