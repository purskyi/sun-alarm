package app.sunalarm

import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.Place
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlanRules.Due
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/**
 * Two rules that both reach three hours: a ring that is near is kept when a new place or time zone moves its time into
 * the past, and a ring that the phone delivers late still rings. Together they must never ring twice for one morning.
 */
class LateTravelTest {
    /** [carried] is the ring that the system alarm was set for. The app tells the person how late that one came. */
    private class Rang(val ring: PlannedRing, val at: Instant, val carried: PlannedRing)

    /** A system alarm on its way. Only one that was set before its time can prove that the phone was late. */
    private class Delivery(val ring: PlannedRing, val at: Instant, val proof: Boolean)

    /** Does what AlarmScheduler does with a plan, without Android, on a phone that delivers every alarm [late]. */
    private class LatePhone(val alarm: Alarm, var place: Place?, var zone: ZoneId, val fallback: LocalTime, var now: Instant, val late: Duration) {
        var plan = PlanRules.refresh(null, alarm, place, zone, fallback, false, now, pause = null)
        val rang = mutableListOf<Rang>()
        val missed = mutableListOf<PlannedRing>()

        /** True once a flight brought a date that already rang as a new morning, twelve hours later or more. */
        var newMorning = false

        /** What the system holds, and what it has already sent. */
        var held = emptyList<Delivery>()
        val sent = mutableListOf<Delivery>()

        init {
            arm()
        }

        private fun arm() {
            val next = plan.rings.first { it.date != plan.handledDate }
            val proof = next.trigger > now
            // A ring that is due at this moment is not held back, so that a second ring would show up at once.
            val at = if (proof) next.trigger + late else now
            held = listOf(Delivery(next, at, proof), Delivery(next, at.plusSeconds(60), proof))
        }

        fun reschedule() {
            val old = PlanRules.withoutMissed(plan, now, zone)
            missed += PlanRules.missed(plan, now)
            plan = PlanRules.refresh(old, alarm, place, zone, fallback, false, now, plan.rings, pause = null)
            if (old.handledDate != null && plan.handledDate == null) newMorning = true
            arm()
        }

        private fun deliver(delivery: Delivery) {
            now = maxOf(now, delivery.at)
            val ring = delivery.ring
            val limit = PlanRules.lateLimit(Duration.between(ring.trigger, now).takeIf { delivery.proof })
            val current = if (PlanRules.isLost(plan, ring, now, limit)) {
                plan.copy(rings = listOf(ring) + plan.rings.filter { it.date != ring.date })
            } else {
                plan
            }
            val due = current.rings.firstOrNull { it.date != current.handledDate && PlanRules.due(it.trigger, now, limit) == Due.RING }
            if (due != null) {
                rang += Rang(due, now, ring)
                plan = PlanRules.afterRing(current, due.date, zone)
            }
            reschedule()
        }

        fun runUntil(end: Instant) {
            while (true) {
                val next = (held + sent).minBy { it.at }
                if (next.at > end) break
                if (!sent.remove(next)) held = held - next
                deliver(next)
            }
            now = maxOf(now, end)
        }

        /** With [underway] the alarms that are due were already sent, so setting new ones does not take them back. */
        fun move(zone: ZoneId, place: Place?, underway: Boolean) {
            if (underway) sent += held.filter { it.ring.trigger <= now }
            this.zone = zone
            this.place = place
            reschedule()
        }

        fun story() = "$alarm, late $late, now $zone, rang ${rang.map { "${it.ring} at ${it.at}" }}, missed $missed"
    }

    private val berlin = ZoneId.of("Europe/Berlin")
    private val seven = LocalTime.of(7, 0)

    private fun at(local: String) = LocalDateTime.parse(local).atZone(berlin).toInstant()

    private fun phone(late: Long) = LatePhone(Alarm(1), null, berlin, seven, at("2026-12-24T01:00"), Duration.ofMinutes(late))

    /** Seven in Berlin is ten in Dubai, so after the flight the alarm of this morning would already be over. */
    @Test
    fun aKeptRingThatComesLateRingsOnce() {
        for (late in listOf(0L, 20L, 40L, 179L)) {
            val phone = phone(late)
            phone.runUntil(at("2026-12-24T06:00"))
            phone.move(ZoneId.of("Asia/Dubai"), null, underway = false)
            phone.runUntil(at("2026-12-24T20:00"))
            assertEquals("$late min", listOf(at("2026-12-24T07:00")), phone.rang.map { it.ring.trigger })
            assertEquals("$late min", at("2026-12-24T07:00").plusSeconds(late * 60), phone.rang.single().at)
        }
    }

    @Test
    fun aKeptRingThatComesTooLateIsReportedAndDoesNotRing() {
        val phone = phone(late = 200)
        phone.runUntil(at("2026-12-24T06:00"))
        phone.move(ZoneId.of("Asia/Dubai"), null, underway = false)
        phone.runUntil(at("2026-12-24T20:00"))
        assertTrue(phone.rang.isEmpty())
        assertEquals(listOf(LocalDate.parse("2026-12-24")), phone.missed.map { it.date })
    }

    /** The late alarm has rung. Seven in New York is still to come, and must stay silent on this day. */
    @Test
    fun aLateRingIsNotRepeatedAtItsNewTime() {
        for (moveAt in listOf("2026-12-24T07:10", "2026-12-24T07:35", "2026-12-24T08:30")) {
            val phone = phone(late = 60)
            phone.runUntil(at(moveAt))
            phone.move(ZoneId.of("America/New_York"), null, underway = true)
            phone.runUntil(at("2026-12-24T23:00"))
            assertEquals("$moveAt: ${phone.story()}", 1, phone.rang.size)
        }
    }

    private val zones = ZoneId.getAvailableZoneIds().sorted().map(ZoneId::of)

    private fun Random.place() = if (nextInt(4) == 0) {
        null
    } else {
        Place.create(nextDouble(-65.0, 65.0), nextDouble(-180.0, 180.0), null, Place.Source.MANUAL, Instant.EPOCH, 0)
    }

    @Test
    fun noMorningRingsTwiceOnALatePhoneThatTravels() {
        val random = Random(3)
        var rangLate = 0
        var kept = 0
        repeat(40_000) { case ->
            val start = Instant.ofEpochSecond(random.nextLong(1_767_225_600, 2_240_524_800)) // 2026 to 2040
            val late = Duration.ofMinutes(if (random.nextInt(4) == 0) 0 else random.nextLong(1, 200))
            val alarm = Alarm(1, offsetMinutes = random.nextInt(-24, 25) * 5)
            val phone = LatePhone(alarm, random.place(), zones.random(random), LocalTime.of(random.nextInt(24), random.nextInt(60)), start, late)
            val first = phone.plan.rings.first()
            var far = false
            // One or two journeys, around the time of the ring.
            repeat(random.nextInt(1, 3)) {
                val moveAt = maxOf(phone.now, first.trigger.plusSeconds(random.nextLong(-200, 220) * 60))
                phone.runUntil(moveAt)
                if (phone.plan.rings.any { it.date == first.date && it.trigger > phone.now + RingPlan.KEEP_AHEAD }) far = true
                phone.move(zones.random(random), if (random.nextBoolean()) phone.place else random.place(), underway = random.nextBoolean())
                val next = phone.plan.rings.first { it.date != phone.plan.handledDate }
                if (next == first && AlarmCalculator.occurrence(alarm, first.date, phone.place, phone.zone, phone.fallback).trigger <= phone.now) kept++
            }
            phone.runUntil(maxOf(phone.now, first.trigger.plus(Duration.ofHours(8))))
            val story = "case $case: ${phone.story()}"
            // Two flights halfway around the world within hours. That morning then rings again by another rule, late or not.
            if (phone.newMorning) return@repeat
            assertEquals(story, phone.rang.size, phone.rang.distinctBy { it.ring }.size)
            // Only with another date in between can a flight bring the same date again as a real new morning.
            assertTrue(story, phone.rang.zipWithNext().none { (one, next) -> one.ring.date == next.ring.date })
            for (ring in phone.rang) {
                val delay = Duration.between(ring.ring.trigger, ring.at)
                assertTrue(story, !delay.isNegative && delay <= RingPlan.LATE_DELIVERY)
                if (delay > RingPlan.LATE_LIMIT) rangLate++
            }
            // The first morning rang, was reported, or is still to come at the new place. A ring that was more than three
            // hours away when the person left is not kept, if that morning is already over at the new place.
            val known = phone.rang.flatMap { listOf(it.ring.date, it.carried.date) } + phone.missed.map { it.date } + phone.plan.rings.map { it.date }
            assertTrue(story, far || first.date in known)
        }
        // Otherwise the cases above would prove little.
        assertTrue("$rangLate late, $kept kept", rangLate > 1_000 && kept > 1_000)
    }
}
