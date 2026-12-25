package app.sunalarm

import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.LimitHit
import app.sunalarm.domain.Place
import app.sunalarm.domain.Snooze
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Values that should not happen, but would stop or delay an alarm if they did. */
class OddValuesTest {
    private val now = Instant.parse("2026-12-25T05:00:00Z")

    @Test
    fun aSnoozeNeverWaitsLongerThanTheLongestChoice() {
        val latest = now.plusSeconds(15 * 60)
        // A damaged file, with the largest numbers it can hold.
        for (elapsed in listOf(Long.MAX_VALUE, Long.MIN_VALUE, Long.MAX_VALUE / 2, 1L shl 50)) {
            val until = Snooze(now, elapsed, 3).effectiveUntil(now, 1_000, 3)
            assertTrue("$elapsed: $until", until <= latest)
        }
        // The phone restarted and its clock is now years behind.
        val restarted = Instant.parse("2020-01-01T00:00:00Z")
        assertEquals(restarted.plusSeconds(15 * 60), Snooze(now, 1_000, 3).effectiveUntil(restarted, 5, 4))
    }

    @Test
    fun aPlaceSavedInTheFutureCountsAsOld() {
        val place = Place.create(1.0, 1.0, null, Place.Source.DEVICE, now.plusSeconds(400 * 86_400L), 0)!!
        assertTrue(place.isOlderThanAWeek(now))
        assertFalse(place.isOlderThanAWeek(place.savedAt.minusSeconds(3_600)))
    }

    @Test
    fun limitsAlsoHoldForTheFallbackTime() {
        val zone = ZoneId.of("Europe/Oslo")
        val polar = Place.create(69.65, 18.96, "Tromsø", Place.Source.CITY, Instant.EPOCH, 3600)!!
        val date = LocalDate.parse("2026-12-21")
        fun ring(alarm: Alarm, place: Place?) = AlarmCalculator.occurrence(alarm, date, place, zone, LocalTime.of(7, 0))
        for (place in listOf(polar, null)) {
            val late = ring(Alarm(1, notBefore = LocalTime.of(8, 30)), place)
            assertEquals(LocalTime.of(8, 30), late.trigger.atZone(zone).toLocalTime())
            assertEquals(LimitHit.NOT_BEFORE, late.limitHit)
            val early = ring(Alarm(1, notAfter = LocalTime.of(6, 15)), place)
            assertEquals(LocalTime.of(6, 15), early.trigger.atZone(zone).toLocalTime())
            assertEquals(LimitHit.NOT_AFTER, early.limitHit)
            // Without a limit in the way it is the fallback time itself. The offset is not added.
            val plain = ring(Alarm(1, offsetMinutes = 120, notBefore = LocalTime.of(5, 0), notAfter = LocalTime.of(9, 0)), place)
            assertEquals(LocalTime.of(7, 0), plain.trigger.atZone(zone).toLocalTime())
            assertEquals(null, plain.limitHit)
        }
    }
}
