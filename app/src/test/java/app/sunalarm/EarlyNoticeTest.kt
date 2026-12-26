package app.sunalarm

import app.sunalarm.data.AppSettings
import app.sunalarm.data.keepingSkip
import app.sunalarm.data.withSkip
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.Countdown
import app.sunalarm.domain.EarlyNotice
import app.sunalarm.domain.Pause
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.ui.Banner
import app.sunalarm.ui.Status
import app.sunalarm.ui.isQuietNow
import app.sunalarm.ui.mostUrgent
import app.sunalarm.ui.statuses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** "Already up?" may turn off exactly one ring, and only while that ring is near. */
class EarlyNoticeTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val seven = LocalTime.of(7, 0)
    private val today = LocalDate.parse("2026-12-28") // Monday
    private fun at(date: LocalDate, hour: Int, minute: Int = 0): Instant = date.atTime(hour, minute).atZone(zone).toInstant()
    private fun plan(alarm: Alarm, now: Instant, old: RingPlan? = null, pause: Pause? = null) =
        PlanRules.refresh(old, alarm, null, zone, seven, false, now, pause = pause)

    @Test
    fun theNoticeComesOneHourBeforeAndNeverLate() {
        val ring = at(today, 7)
        assertEquals(at(today, 6), EarlyNotice.dueAt(ring, at(today, 5, 59)))
        assertNull(EarlyNotice.dueAt(ring, at(today, 6)))
        assertNull(EarlyNotice.dueAt(ring, at(today, 6, 30)))
        assertNull(EarlyNotice.dueAt(ring, at(today, 8)))
    }

    @Test
    fun theButtonWorksOnlyInTheHourBeforeItsOwnRing() {
        val plan = plan(Alarm(1), at(today, 3))
        assertFalse(EarlyNotice.mayTurnOff(plan, today, at(today, 5, 50)))
        assertTrue(EarlyNotice.mayTurnOff(plan, today, at(today, 6)))
        // The system alarm may come a moment before the hour.
        assertTrue(EarlyNotice.mayTurnOff(plan, today, at(today, 6).minusMillis(400)))
        assertTrue(EarlyNotice.mayTurnOff(plan, today, at(today, 7).minusMillis(1)))
        assertFalse("It is ringing already", EarlyNotice.mayTurnOff(plan, today, at(today, 7)))
        // An old notice that stayed on the screen must not reach another morning.
        assertFalse(EarlyNotice.mayTurnOff(plan, today.minusDays(1), at(today, 6, 30)))
        assertFalse(EarlyNotice.mayTurnOff(plan, today.plusDays(1), at(today, 6, 30)))
        assertFalse(EarlyNotice.mayTurnOff(null, today, at(today, 6, 30)))
        assertFalse(EarlyNotice.mayTurnOff(plan.copy(rings = emptyList()), today, at(today, 6, 30)))
    }

    @Test
    fun aTapAfterTheAlarmRangDoesNotSkipTomorrow() {
        val before = plan(Alarm(1), at(today, 6))
        val rang = plan(Alarm(1), at(today, 7), PlanRules.afterRing(before, today, zone))
        assertEquals(today.plusDays(1), rang.next?.date)
        for (date in listOf(today, today.plusDays(1))) assertFalse(EarlyNotice.mayTurnOff(rang, date, at(today, 7)))
    }

    /** The clock was set back overnight. The notice on the screen is now far too early, and the tap may be a sleepy one. */
    @Test
    fun aTapAfterTheClockWentBackDoesNothing() {
        val plan = plan(Alarm(1), at(today, 6, 10))
        assertFalse(EarlyNotice.mayTurnOff(plan(Alarm(1), at(today, 1), plan), today, at(today, 1)))
    }

    @Test
    fun aTestAlarmHasNoNotice() {
        val now = at(today, 6, 30)
        val ring = PlannedRing(today, now.plusSeconds(10))
        assertNull(EarlyNotice.ring(RingPlan(RingPlan.TEST_ID, listOf(ring), null, true, 10, 60), now))
        assertEquals(ring, EarlyNotice.ring(RingPlan(1, listOf(ring), null, true, 10, 60), now))
    }

    @Test
    fun onlyTodayIsSkippedAndUndoBringsItBack() {
        val now = at(today, 6, 20)
        val before = plan(Alarm(1), now)
        val settings = AppSettings(true, alarms = listOf(Alarm(1), Alarm(2)))
        val skipped = settings.withSkip(1, today)
        assertEquals(listOf(today, null), skipped.alarms.map { it.skipDate })
        assertTrue(skipped.alarms.all { it.enabled })
        val after = plan(skipped.alarms[0], now, before)
        assertEquals((1L..7L).map(today::plusDays), after.rings.map { it.date })
        assertNull("The notice has nothing left to offer", EarlyNotice.ring(after, now))
        assertEquals(settings, skipped.withSkip(1, null))
        assertEquals(before.next, plan(settings.alarms[0], now, after).next)
    }

    /** A restart right after the tap. Before the first unlock only the plan can be read. */
    @Test
    fun theSkipSurvivesARestartAndTheSameWeekdayRingsNextWeek() {
        var plan = plan(Alarm(1, skipDate = today), at(today, 6, 20), plan(Alarm(1), at(today, 6)))
        val rang = mutableListOf<LocalDate>()
        repeat(14) {
            val next = plan.next!!
            rang += next.date
            plan = PlanRules.afterRing(plan, next.date, zone)
        }
        assertEquals((1L..14L).map(today::plusDays), rang)
    }

    /** The Edit screen was opened before the tap on the notice. Saving it must not bring back an old choice, in either direction. */
    @Test
    fun savingAnOldScreenKeepsTheLatestSkip() {
        val skipped = AppSettings(true, alarms = listOf(Alarm(1, skipDate = today)))
        assertEquals(Alarm(1, offsetMinutes = 30, skipDate = today), skipped.keepingSkip(Alarm(1, offsetMinutes = 30)))
        val undone = skipped.withSkip(1, null)
        assertNull(undone.keepingSkip(Alarm(1, skipDate = today)).skipDate)
    }

    // ---- The row on Home

    private fun status(now: Instant, settings: AppSettings, vararg banners: Banner): Status? {
        val next = settings.alarms.firstOrNull()?.let {
            it to AlarmCalculator.upcoming(it, now, null, zone, settings.fallbackTime, 1, pause = settings.pause).first()
        }
        return mostUrgent(settings, banners.toList(), next, now, zone)
    }

    @Test
    fun homeShowsOnlyTheMostUrgentMessage() {
        val pause = Pause.create(today.plusDays(1), today.plusDays(7))!!
        val settings = AppSettings(true, alarms = listOf(Alarm(1)), pause = pause, earlyNotice = true)
        val near = at(today, 6, 30)
        assertEquals(Status.Notice(Banner.AWAKE), status(near, settings, Banner.AWAKE, Banner.VOLUME, Banner.TRAVEL))
        assertEquals(Status.Notice(Banner.VOLUME), status(near, settings, Banner.VOLUME, Banner.PROBLEM, Banner.TRAVEL))
        assertEquals(today, (status(near, settings, Banner.TRAVEL) as Status.Early).ring.date)
        assertNull("Switched off", status(near, settings.copy(earlyNotice = false)))
        assertNull("Too early", status(at(today, 5), settings))
        assertEquals(Status.Paused(pause.until), status(at(today, 7), settings, Banner.TRAVEL))
        assertEquals(Status.Notice(Banner.TRAVEL), status(at(today.plusDays(8), 12), settings, Banner.TRAVEL))
        assertNull(status(at(today.plusDays(8), 12), settings))
    }

    /** A running timer comes after everything about an alarm that could ring now, and nothing is left out. */
    @Test
    fun theTimerComesAfterTheAlarmAndBeforeThePause() {
        val pause = Pause.create(today, today.plusDays(7))!!
        val ring = AlarmCalculator.occurrence(Alarm(1), today, null, zone, seven)
        val settings = AppSettings(true, alarms = listOf(Alarm(1)), pause = pause, earlyNotice = true)
        val timer = Countdown(60_000, end = null, pausedMs = 60_000)
        val all = statuses(settings, listOf(Banner.VOLUME, Banner.TRAVEL), Alarm(1) to ring, at(today, 6, 30), zone, timer)
        val expected = listOf(
            Status.Notice(Banner.VOLUME), Status.Early(Alarm(1), ring), Status.Timer(timer), Status.Paused(pause.until), Status.Notice(Banner.TRAVEL),
        )
        assertEquals(expected, all)
    }

    /** "Paused" shows from the last ring before the pause, so the person never waits for an alarm that does not come. */
    @Test
    fun thePauseIsShownUntilItIsOver() {
        val pause = Pause.create(today.plusDays(1), today.plusDays(7))!!
        fun quiet(now: Instant) = pause.isQuietNow(
            now.atZone(zone).toLocalDate(), AlarmCalculator.upcoming(Alarm(1), now, null, zone, seven, 1, pause = pause).first(),
        )
        assertFalse(quiet(at(today, 6)))
        assertTrue(quiet(at(today, 7)))
        assertTrue(quiet(at(today.plusDays(7), 23, 59)))
        assertFalse(quiet(at(today.plusDays(8), 0)))
        assertTrue("Without any alarm", pause.isQuietNow(today.plusDays(3), null))
        assertFalse(pause.isQuietNow(today, null))
    }
}
