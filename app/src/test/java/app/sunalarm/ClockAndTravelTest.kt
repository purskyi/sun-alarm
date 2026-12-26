package app.sunalarm

import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.Place
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/** Travel between time zones and a clock that is set wrong. A morning must never be left out because of either. */
class ClockAndTravelTest {
    private val auckland = ZoneId.of("Pacific/Auckland")
    private val honolulu = ZoneId.of("Pacific/Honolulu")
    private val berlin = ZoneId.of("Europe/Berlin")

    /** Does what AlarmScheduler does with a plan, without Android. */
    private class Phone(val alarm: Alarm, var place: Place?, var zone: ZoneId, val fallback: LocalTime, var now: Instant) {
        var plan: RingPlan? = null
        val rang = mutableListOf<PlannedRing>()
        val missed = mutableListOf<PlannedRing>()

        val next: PlannedRing get() = plan!!.rings.first { it.date != plan!!.handledDate }

        fun reschedule() {
            val old = plan?.let {
                missed += PlanRules.missed(it, now)
                PlanRules.withoutMissed(it, now, zone)
            }
            plan = PlanRules.refresh(old, alarm, place, zone, fallback, false, now, plan?.rings.orEmpty(), pause = null)
        }

        /** Sets the clock. The system then delivers an alarm that is due. */
        fun clock(to: Instant) {
            now = to
            reschedule()
            val due = plan!!.rings.firstOrNull { it.date != plan!!.handledDate && PlanRules.due(it.trigger, now) == PlanRules.Due.RING }
            if (due != null) {
                rang += due
                plan = PlanRules.afterRing(plan!!, due.date, zone)
                reschedule()
            }
        }

        fun ringNext() = clock(next.trigger)
    }

    private fun at(local: String, zone: ZoneId) = LocalDateTime.parse(local).atZone(zone).toInstant()

    private fun place(lat: Double, lon: Double) = Place.create(lat, lon, null, Place.Source.MANUAL, Instant.EPOCH, 0)!!

    private fun phone(local: String, zone: ZoneId, place: Place? = null, days: Set<DayOfWeek> = DayOfWeek.entries.toSet()) =
        Phone(Alarm(1, days = days), place, zone, LocalTime.of(7, 0), at(local, zone)).apply { reschedule() }

    @Test
    fun flyingOverTheDateLineDoesNotLoseTheNextMorning() {
        // Rings on Thursday in Auckland, lands on Wednesday afternoon in Honolulu. Thursday morning comes a second time.
        val phone = phone("2026-12-24T01:00", auckland, place(-36.85, 174.76))
        phone.ringNext()
        assertEquals(LocalDate.parse("2026-12-24"), phone.rang.single().date)
        phone.zone = honolulu
        phone.place = place(21.31, -157.86)
        phone.clock(at("2026-12-23T17:00", honolulu))
        assertEquals(LocalDate.parse("2026-12-24"), phone.next.date)
    }

    @Test
    fun aShortTripWestAfterTheAlarmDoesNotRingAgain() {
        val phone = phone("2026-12-24T01:00", berlin)
        phone.ringNext()
        // Seven in the morning in New York comes six hours later, on the same day.
        phone.zone = ZoneId.of("America/New_York")
        phone.reschedule()
        assertEquals(LocalDate.parse("2026-12-25"), phone.next.date)
    }

    @Test
    fun tryingTheAlarmWithAWrongClockDoesNotSilenceTheRealOne() {
        val evening = at("2026-12-24T20:00", berlin)
        val phone = phone("2026-12-24T20:00", berlin)
        val real = phone.next
        phone.clock(real.trigger)
        assertEquals(listOf(real), phone.rang)
        phone.clock(evening.plusSeconds(120))
        assertEquals(real, phone.next)
    }

    @Test
    fun aRingMissedOnlyBecauseTheClockWasWrongStillComes() {
        for (wrong in listOf("2026-12-25T07:45", "2026-12-25T20:00", "2027-01-03T12:00", "2031-06-01T12:00")) {
            for (right in listOf("2026-12-24T20:00", "2026-12-25T06:00")) {
                val phone = phone(right, berlin)
                val real = phone.next
                phone.clock(at(wrong, berlin))
                assertTrue(wrong, phone.missed.isNotEmpty())
                phone.clock(at(right, berlin).plusSeconds(60))
                assertEquals("$wrong, then $right", real, phone.next)
            }
        }
    }

    @Test
    fun aSmallCorrectionAfterTheRingDoesNotRingTwice() {
        for (back in listOf(1L, 5L, 60L, 120L, 170L)) {
            val phone = phone("2026-12-24T01:00", berlin)
            phone.ringNext()
            phone.clock(phone.now.minusSeconds(back * 60))
            assertEquals("$back min", LocalDate.parse("2026-12-25"), phone.next.date)
        }
    }

    /** A clock that starts in 1970 after the battery was empty, and is put right a few minutes later. */
    @Test
    fun aClockThatStartsIn1970LosesNothing() {
        val phone = phone("2026-12-24T20:00", berlin, days = setOf(DayOfWeek.FRIDAY))
        val real = phone.next
        phone.clock(Instant.ofEpochSecond(30))
        phone.clock(at("2026-12-24T20:05", berlin))
        assertEquals(real, phone.next)
        assertTrue(phone.rang.isEmpty())
    }

    private val zones = ZoneId.getAvailableZoneIds().sorted().map(ZoneId::of)

    private fun Random.place() = if (nextInt(10) == 0) null else place(nextDouble(-90.0, 90.0), nextDouble(-180.0, 180.0))

    private fun Random.phone(): Phone {
        val limits = List(2) { LocalTime.of(nextInt(24), nextInt(60)) }.sorted()
        val alarm = Alarm(
            1, offsetMinutes = nextInt(-24, 25) * 5, days = DayOfWeek.entries.shuffled(this).take(nextInt(1, 8)).toSet(),
            notBefore = limits[0].takeIf { nextInt(4) == 0 }, notAfter = limits[1].takeIf { nextInt(4) == 0 },
            fixedTime = LocalTime.of(nextInt(24), nextInt(60)).takeIf { nextInt(3) == 0 },
        )
        val start = Instant.ofEpochSecond(nextLong(1_767_225_600, 2_240_524_800)) // 2026 to 2040
        return Phone(alarm, place(), zones.random(this), LocalTime.of(nextInt(24), nextInt(60)), start).apply { reschedule() }
    }

    /** The first ring after now, worked out only from the settings and the list of rings that really happened. */
    private fun Phone.expected(rangAlready: (PlannedRing) -> Boolean): PlannedRing {
        val today = now.atZone(zone).toLocalDate()
        return (-3L..60L).map(today::plusDays).filter { it.dayOfWeek in alarm.days }
            .map { AlarmCalculator.occurrence(alarm, it, place, zone, fallback) }
            .map { PlannedRing(it.date, it.trigger) }
            .filter { it.trigger > now && !rangAlready(it) }
            .minBy { it.trigger }
    }

    /** A ring that was less than three hours away still comes at its old moment when its new time has just passed. */
    private fun Phone.overtaken(before: PlannedRing): PlannedRing? = before.takeIf {
        it.trigger > now && it.trigger <= now.plus(Duration.ofHours(3)) &&
            AlarmCalculator.occurrence(alarm, it.date, place, zone, fallback).trigger <= now
    }

    @Test
    fun aYearOfTravelNeverLosesAMorning() {
        val random = Random(2026)
        repeat(300) { case ->
            val phone = random.phone()
            val end = phone.now.plus(Duration.ofDays(370))
            var moved = false
            var kept: PlannedRing? = null
            while (phone.now < end) {
                // The app remembers the last ring. An older one can only come again after two long flights within hours.
                val ordinary = phone.expected { ring ->
                    phone.rang.lastOrNull()?.let { it.date == ring.date && ring.trigger < it.trigger.plus(Duration.ofHours(12)) } == true
                }
                // In the new place the next morning can come even before the ring that was kept.
                val expected = listOfNotNull(kept, ordinary).minBy { it.trigger }
                assertEquals("case $case: ${phone.alarm} in ${phone.zone} at ${phone.now}, last ${phone.rang.lastOrNull()}", expected, phone.next)
                if (!moved && random.nextInt(6) == 0) {
                    // Somewhere else, once between two alarms, at any moment. The place is not always updated.
                    moved = true
                    val wait = Duration.between(phone.now, phone.next.trigger).seconds
                    phone.now = phone.now.plusSeconds(random.nextLong(0, wait.coerceAtLeast(1)))
                    val before = phone.next
                    phone.zone = zones.random(random)
                    if (random.nextBoolean()) phone.place = random.place()
                    kept = phone.overtaken(before)
                    phone.reschedule()
                } else {
                    phone.ringNext()
                    moved = false
                    kept = kept?.takeIf { it.trigger > phone.now }
                }
            }
            assertTrue("case $case", phone.missed.isEmpty())
        }
    }

    @Test
    fun aClockThatWasWrongForAWhileLosesNothing() {
        val random = Random(1970)
        repeat(20_000) { case ->
            val phone = random.phone()
            if (random.nextBoolean()) phone.ringNext()
            phone.now = phone.now.plusSeconds(random.nextLong(60, 80_000)).coerceAtMost(phone.next.trigger.minusSeconds(1))
            phone.reschedule()
            // The clock jumps by a minute up to forty days, one to three times, and is then put right.
            val real = phone.now
            val jumps = random.nextInt(1, 4)
            repeat(jumps) {
                val jump = random.nextLong(1, if (random.nextBoolean()) 600 else 57_600) * 60
                phone.clock(real.plusSeconds(if (random.nextBoolean()) jump else -jump))
            }
            phone.clock(real.plusSeconds(random.nextLong(1, 300)))
            val expected = phone.expected { ring ->
                // The same ring must not come twice within three hours. Otherwise it has to come.
                // While the clock was wrong it may have rung some minutes off, so the dates are compared.
                phone.rang.any { it.date == ring.date && it.trigger <= phone.now.plus(Duration.ofHours(3)) }
            }
            // After several jumps the app may have forgotten that it rang. Then it rings once more, and never too little.
            if (jumps > 1 && phone.next in phone.rang && phone.next.trigger < expected.trigger) return@repeat
            assertEquals("case $case: ${phone.alarm} in ${phone.zone} at ${phone.now}, rang ${phone.rang}", expected, phone.next)
        }
    }
}
