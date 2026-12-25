package app.sunalarm

import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlanRules.Due
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.Snooze
import app.sunalarm.domain.WakeCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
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
}
