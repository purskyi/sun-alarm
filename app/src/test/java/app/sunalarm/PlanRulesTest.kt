package app.sunalarm

import app.sunalarm.domain.Alarm
import app.sunalarm.domain.Place
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlanRules.Due
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.Snooze
import app.sunalarm.domain.WakeCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class PlanRulesTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val now = Instant.parse("2026-03-10T05:00:00Z")
    private val today = LocalDate.parse("2026-03-10")

    private fun plan(vararg rings: PlannedRing, handled: LocalDate? = null, snooze: Snooze? = null) =
        RingPlan(1, rings.toList(), null, true, 10, 60, handled, snooze)

    @Test
    fun lateRingsStillRingForHalfAnHour() {
        assertEquals(Due.NOT_YET, PlanRules.due(now.plusMillis(1), now))
        assertEquals(Due.RING, PlanRules.due(now, now))
        assertEquals(Due.RING, PlanRules.due(now.minusSeconds(1800), now))
        assertEquals(Due.MISSED, PlanRules.due(now.minusSeconds(1801), now))
    }

    @Test
    fun aRingThatIsDueSurvivesRecalculation() {
        val due = PlannedRing(today, now.minusSeconds(1))
        val tomorrow = PlannedRing(today.plusDays(1), now.plusSeconds(86_000))
        assertEquals(listOf(due, tomorrow), PlanRules.merge(plan(due), plan(tomorrow), now).rings)
    }

    @Test
    fun aHandledRingDoesNotComeBack() {
        val done = PlannedRing(today, now.minusSeconds(1))
        val tomorrow = PlannedRing(today.plusDays(1), now.plusSeconds(86_000))
        val merged = PlanRules.merge(plan(done, handled = today), plan(tomorrow), now)
        assertEquals(listOf(tomorrow), merged.rings)
        assertEquals(today, merged.handledDate)
    }

    @Test
    fun lockedPhoneKeepsAWeeklyPattern() {
        // 25 October 2026 is the end of summer time, so the local time must stay the same a week later.
        val date = LocalDate.parse("2026-10-20")
        val ring = PlannedRing(date, date.atTime(7, 0).atZone(zone).toInstant())
        val after = PlanRules.afterRing(plan(ring), date, zone)
        assertEquals(date, after.handledDate)
        assertEquals(date.plusWeeks(1).atTime(7, 0).atZone(zone).toInstant(), after.rings.single().trigger)
    }

    /** Near midnight a day without sunrise can ring at its fallback time, after the alarm of the following date. */
    @Test
    fun lockedPhoneKeepsAnEarlierDateThatRingsLater() {
        val tomorrow = PlannedRing(today.plusDays(1), now)
        val todayLater = PlannedRing(today, now.plusSeconds(4_920))
        val after = PlanRules.afterRing(plan(tomorrow, todayLater), tomorrow.date, zone)
        assertEquals(todayLater, after.rings.first())
        assertEquals(tomorrow.date, after.handledDate)
        assertEquals(now, after.handledAt)
    }

    @Test
    fun snoozeIgnoresClockChangesButSurvivesReboot() {
        val snooze = Snooze(now.plusSeconds(600), untilElapsedMs = 1_000_000, bootCount = 5)
        val clockMovedBack = now.minusSeconds(3600)
        assertEquals(clockMovedBack.plusSeconds(600), snooze.effectiveUntil(clockMovedBack, 400_000, 5))
        assertEquals(now.plusSeconds(600), snooze.effectiveUntil(now, 10, 6))
    }

    @Test
    fun theQuestionComesOnceAfterEachOrdinaryRing() {
        // Ordinary ring, snooze, ring, Dismiss: the question is still open.
        assertEquals(WakeCheck.READY, PlanRules.checkAfterFiring(WakeCheck.DONE, ordinary = true))
        assertEquals(WakeCheck.READY, PlanRules.checkAfterFiring(WakeCheck.READY, ordinary = false))
        // Nobody answered, so it rings once more, and then never again for this morning.
        assertEquals(WakeCheck.DONE, PlanRules.checkAfterFiring(WakeCheck.ASKING, ordinary = false))
        assertEquals(WakeCheck.DONE, PlanRules.checkAfterFiring(WakeCheck.DONE, ordinary = false))
        for (ordinary in listOf(true, false)) assertEquals(WakeCheck.OFF, PlanRules.checkAfterFiring(WakeCheck.OFF, ordinary))
    }

    @Test
    fun recalculatingKeepsTheQuestionUnlessItWasSwitched() {
        fun merged(old: WakeCheck, fresh: WakeCheck) = PlanRules.merge(plan().copy(check = old), plan().copy(check = fresh), now).check
        assertEquals(WakeCheck.ASKING, merged(WakeCheck.ASKING, WakeCheck.READY))
        assertEquals(WakeCheck.DONE, merged(WakeCheck.DONE, WakeCheck.READY))
        assertEquals(WakeCheck.OFF, merged(WakeCheck.READY, WakeCheck.OFF))
        assertEquals(WakeCheck.READY, merged(WakeCheck.OFF, WakeCheck.READY))
    }

    @Test
    fun theEveningCheckRunsNineHoursBeforeTheAlarm() {
        val ring = now.plusSeconds(10 * 3600)
        assertEquals(now.plusSeconds(3600), PlanRules.eveningCheck(ring, now))
        assertNull(PlanRules.eveningCheck(now.plusSeconds(8 * 3600), now))
        assertNull(PlanRules.eveningCheck(null, now))
    }

    @Test
    fun mergeKeepsSnooze() {
        val snooze = Snooze(now, 1, 1)
        assertEquals(snooze, PlanRules.merge(plan(snooze = snooze), plan(), now).snooze)
        assertNull(PlanRules.merge(null, plan(), now).snooze)
    }

    private fun refreshed(old: RingPlan?, at: Instant, place: Place?, zone: ZoneId, alarm: Alarm = Alarm(1)) =
        PlanRules.refresh(old, alarm, place, zone, LocalTime.of(7, 0), false, at, pause = null)

    private fun place(lon: Double) = Place.create(52.52, lon, null, Place.Source.DEVICE, Instant.EPOCH, 0)!!

    /** The weekly update of the position can move sunrise from "in five minutes" to "eleven minutes ago". */
    @Test
    fun aNewPlaceShortlyBeforeTheAlarmDoesNotSwallowIt() {
        val old = refreshed(null, now.minusSeconds(8 * 3600), place(13.4), zone)
        val ring = old.rings.first()
        val just = ring.trigger.minusSeconds(300)
        val moved = refreshed(old, just, place(17.4), zone)
        assertEquals(ring, moved.rings.first())
        // It stays through every further recalculation, rings once, and tomorrow follows the new place.
        val again = refreshed(moved, just.plusSeconds(60), place(17.4), zone)
        assertEquals(ring, again.rings.first())
        val after = refreshed(PlanRules.afterRing(again, ring.date, zone), ring.trigger, place(17.4), zone)
        assertEquals(ring.date.plusDays(1), after.rings.first().date)
        assertEquals(refreshed(null, ring.trigger, place(17.4), zone).rings.first(), after.rings.first())
    }

    @Test
    fun aNewTimeZoneShortlyBeforeTheAlarmDoesNotSwallowIt() {
        val london = ZoneId.of("Europe/London")
        val sixFifty = today.atTime(6, 50).atZone(london).toInstant()
        val old = refreshed(null, sixFifty, null, london)
        assertEquals(sixFifty.plusSeconds(600), old.rings.first().trigger)
        // In Berlin it is 07:50 now, and seven o'clock has passed.
        assertEquals(old.rings.first(), refreshed(old, sixFifty, null, zone).rings.first())
    }

    @Test
    fun aRingIsNotKeptWhenItsDayIsNoLongerWantedOrFarAhead() {
        val old = refreshed(null, now.minusSeconds(8 * 3600), place(13.4), zone)
        val ring = old.rings.first()
        val just = ring.trigger.minusSeconds(300)
        val otherDays = Alarm(1, days = DayOfWeek.entries.toSet() - ring.date.dayOfWeek)
        assertEquals(false, refreshed(old, just, place(17.4), zone, otherDays).rings.any { it.date == ring.date })
        val skipped = Alarm(1, skipDate = ring.date)
        assertEquals(false, refreshed(old, just, place(17.4), zone, skipped).rings.any { it.date == ring.date })
        // Tokyo is eight hours ahead of Berlin: that morning is over there, and the old moment would be in the afternoon.
        val tokyo = ZoneId.of("Asia/Tokyo")
        val far = refreshed(null, now.minusSeconds(4 * 3600), null, zone)
        val there = refreshed(far, far.rings.first().trigger.minusSeconds(4 * 3600), null, tokyo)
        assertEquals(today.plusDays(1), there.rings.first().date)
    }

    @Test
    fun switchingTheQuestionOffCancelsOnlyTheRingThatBelongsToIt() {
        val snooze = Snooze(now.plusSeconds(300), 1, 1)
        fun merged(old: WakeCheck) = PlanRules.merge(plan(snooze = snooze).copy(check = old), plan(), now).snooze
        assertNull(merged(WakeCheck.ASKING))
        assertEquals(snooze, merged(WakeCheck.READY))
    }
}
