package app.sunalarm

import app.sunalarm.alarm.RingTitle
import app.sunalarm.alarm.Upcoming
import app.sunalarm.data.AppSettings
import app.sunalarm.data.PlanCodec
import app.sunalarm.data.SettingsCodec
import app.sunalarm.data.withSkip
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.AlarmEdits
import app.sunalarm.domain.Pause
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.Snooze
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import kotlin.random.Random

/** Alarms at a time of day that the person chose, with repeat days or for one ring only. */
class FixedTimeTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val seven = LocalTime.of(7, 0)
    private val noDays = emptySet<DayOfWeek>()

    private fun at(local: String, zone: ZoneId = berlin) = LocalDateTime.parse(local).atZone(zone).toInstant()

    private fun once(local: String, zone: ZoneId = berlin, time: LocalTime = seven, id: Int = 1) =
        AlarmEdits.prepared(Alarm(id, days = noDays, fixedTime = time), at(local, zone), zone)

    /** Does what AlarmScheduler does with the plan of one alarm, without Android. */
    private class Phone(var alarm: Alarm, var zone: ZoneId, var now: Instant) {
        var plan: RingPlan? = null
        var pause: Pause? = null
        val rang = mutableListOf<Instant>()
        val reported = mutableListOf<Instant>()

        val next: PlannedRing? get() = plan?.rings?.firstOrNull { it.date != plan!!.handledDate }

        fun reschedule() {
            if (!alarm.enabled) {
                plan = null
                return
            }
            val planned = plan?.rings.orEmpty()
            val old = plan?.let {
                reported += PlanRules.missed(it, now).map(PlannedRing::trigger)
                PlanRules.withoutMissed(it, now, zone)
            }
            val new = PlanRules.refresh(old, alarm, null, zone, LocalTime.NOON, false, now, planned, pause)
            PlanRules.overtaken(planned, alarm, new, zone, now)?.let(reported::add)
            plan = new
        }

        /** The settings are locked after a restart, so only the plan is known. */
        fun locked() {
            plan = plan?.let { PlanRules.withoutMissed(it, now, zone) }
        }

        fun ringIfDue(unlocked: Boolean = true) {
            val due = next?.takeIf { PlanRules.due(it.trigger, now) == PlanRules.Due.RING } ?: return
            rang += now
            plan = PlanRules.afterRing(plan!!, due.date, zone)
            if (unlocked) reschedule() else locked()
        }

        /** A system alarm arrives that was set for [planned]. A phone that was late may ring it for longer. */
        fun deliver(planned: PlannedRing, time: Instant, unlocked: Boolean = true) {
            now = time
            val limit = PlanRules.lateLimit(Duration.between(planned.trigger, now))
            var current = plan ?: return
            if (PlanRules.isLost(current, planned, now, limit)) {
                current = current.copy(rings = listOf(planned) + current.rings.filter { it.date != planned.date })
            }
            val due = current.rings.firstOrNull { it.date != current.handledDate && PlanRules.due(it.trigger, now, limit) == PlanRules.Due.RING }
            if (due != null) {
                rang += now
                plan = PlanRules.afterRing(current, due.date, zone)
            }
            if (unlocked) reschedule() else locked()
        }

        fun goTo(time: Instant) {
            now = time
            reschedule()
            ringIfDue()
        }
    }

    private fun phone(alarm: Alarm, local: String, zone: ZoneId = berlin) = Phone(alarm, zone, at(local, zone)).apply { reschedule() }

    // ---- Repeat days

    @Test
    fun aFixedTimeIgnoresSunOffsetLimitsAndPlace() {
        val alarm = Alarm(1, offsetMinutes = 90, notBefore = LocalTime.of(9, 0), notAfter = LocalTime.of(8, 0), fixedTime = seven)
        assertTrue(alarm.isValid)
        val rings = AlarmCalculator.upcoming(alarm, at("2026-06-01T12:00"), null, berlin, LocalTime.NOON, 7, pause = null)
        assertEquals((2..8).map { at("2026-06-0${it}T07:00") }, rings.map { it.trigger })
    }

    @Test
    fun onlyTheChosenDaysRing() {
        val alarm = Alarm(1, days = setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), fixedTime = seven, skipDate = LocalDate.parse("2026-12-28"))
        val rings = AlarmCalculator.upcoming(alarm, at("2026-12-25T07:00"), null, berlin, seven, 3, pause = null)
        assertEquals(listOf("2027-01-01", "2027-01-04", "2027-01-08"), rings.map { it.date.toString() })
    }

    @Test
    fun theTimeStaysTheSameWhenSummerTimeStartsAndEnds() {
        val alarm = Alarm(1, fixedTime = seven)
        for (start in listOf("2026-03-27T12:00", "2026-10-23T12:00")) {
            val rings = AlarmCalculator.upcoming(alarm, at(start), null, berlin, seven, 7, pause = null)
            assertTrue(rings.all { it.trigger.atZone(berlin).toLocalTime() == seven })
        }
    }

    @Test
    fun aTimeThatSummerTimeSkipsRingsAnHourLaterAndADoubleTimeRingsOnce() {
        val half = LocalTime.of(2, 30)
        // 29 March 2026: 02:00 becomes 03:00.
        val spring = phone(Alarm(1, fixedTime = half), "2026-03-28T12:00")
        assertEquals(at("2026-03-29T03:30"), spring.next?.trigger)
        spring.goTo(spring.next!!.trigger)
        assertEquals(at("2026-03-30T02:30"), spring.next?.trigger)
        // 25 October 2026: 02:30 comes twice, first in summer time.
        val autumn = phone(Alarm(1, fixedTime = half), "2026-10-24T12:00")
        val first = Instant.parse("2026-10-25T00:30:00Z")
        assertEquals(first, autumn.next?.trigger)
        autumn.goTo(first)
        autumn.goTo(first.plusSeconds(3_600))
        assertEquals(1, autumn.rang.size)
        assertEquals(at("2026-10-26T02:30"), autumn.next?.trigger)
        // The same nights for an alarm that rings once.
        assertEquals(at("2026-03-29T03:30"), phone(once("2026-03-28T12:00", time = half), "2026-03-28T12:00").next?.trigger)
        val single = once("2026-10-24T12:00", time = half)
        val night = phone(single, "2026-10-24T12:00")
        night.goTo(first)
        night.goTo(first.plusSeconds(3_600))
        assertEquals(listOf(first), night.rang)
    }

    @Test
    fun aRepeatingAlarmFollowsTheNewTimeZone() {
        val phone = phone(Alarm(1, fixedTime = seven), "2026-12-24T20:00")
        phone.zone = ZoneId.of("America/New_York")
        phone.goTo(at("2026-12-24T23:00"))
        assertEquals(at("2026-12-25T07:00", phone.zone), phone.next?.trigger)
    }

    // ---- One ring only

    @Test
    fun aOneTimeAlarmTakesTheNextMomentAndSwitchesItselfOff() {
        val alarm = once("2026-12-24T20:00")
        assertEquals(LocalDate.parse("2026-12-25"), alarm.onceDate)
        assertEquals(LocalDate.parse("2026-12-24"), once("2026-12-24T06:59").onceDate)
        assertEquals("At the exact minute the next day counts", LocalDate.parse("2026-12-25"), once("2026-12-24T07:00").onceDate)
        assertTrue(alarm.isValid)

        val phone = phone(alarm, "2026-12-24T20:00")
        assertTrue(AlarmEdits.isOn(alarm, phone.now, berlin))
        phone.goTo(at("2026-12-25T07:00"))
        assertEquals(1, phone.rang.size)
        assertFalse(AlarmEdits.isOn(alarm, phone.now, berlin))
        for (day in 25..31) for (hour in listOf("07:01", "07:20", "12:00", "23:59")) phone.goTo(at("2026-12-${day}T$hour"))
        assertEquals(1, phone.rang.size)
        assertTrue(phone.reported.isEmpty())
        assertNull(phone.next)
    }

    @Test
    fun aOneTimeAlarmRingsOnceOnAPhoneThatStaysLocked() {
        val phone = phone(once("2026-12-24T20:00"), "2026-12-24T20:00")
        phone.plan = PlanCodec.decode(PlanCodec.encode(listOf(phone.plan!!))).single()
        phone.now = at("2026-12-25T07:00")
        phone.ringIfDue(unlocked = false)
        assertEquals(1, phone.rang.size)
        assertNull("It must not come back next week", phone.next)
        assertTrue(phone.plan!!.rings.isEmpty())
        // The phone is unlocked a few minutes later.
        phone.goTo(at("2026-12-25T07:05"))
        assertEquals(1, phone.rang.size)
    }

    @Test
    fun aOneTimeAlarmMissedWhileThePhoneWasOffIsReportedOnce() {
        val phone = phone(once("2026-12-24T20:00"), "2026-12-24T20:00")
        phone.goTo(at("2026-12-25T09:00"))
        phone.goTo(at("2026-12-25T09:01"))
        assertTrue(phone.rang.isEmpty())
        assertEquals(listOf(at("2026-12-25T07:00")), phone.reported)
        assertNull(phone.next)
        // Started twenty minutes late, it still rings.
        val late = phone(once("2026-12-24T20:00"), "2026-12-24T20:00")
        late.goTo(at("2026-12-25T07:20"))
        assertEquals(1, late.rang.size)
    }

    /** By then the alarm already counts as off, because its time has passed. The ring must come all the same, and only once. */
    @Test
    fun aOneTimeAlarmThatThePhoneDeliversLateRingsOnce() {
        for (late in listOf(0L, 29L, 31L, 60L, 179L, 180L, 181L)) for (unlocked in listOf(true, false)) for (openedBefore in listOf(true, false)) {
            val name = "$late min, unlocked $unlocked, opened before $openedBefore"
            val phone = phone(once("2026-12-24T20:00"), "2026-12-24T20:00")
            val planned = phone.next!!
            val arrives = planned.trigger.plusSeconds(late * 60)
            if (openedBefore && late > 30) {
                // Something else calculates the alarms before the late one arrives. The ring is then missing from the plan.
                phone.now = arrives.minusSeconds(30)
                if (unlocked) phone.reschedule() else phone.locked()
                assertNull(name, phone.next)
            }
            phone.deliver(planned, arrives, unlocked)
            assertEquals(name, late <= 180, phone.rang == listOf(arrives))
            // Every ring has a second system alarm one minute later. It is as late as the first one.
            phone.deliver(planned, arrives.plusSeconds(60), unlocked)
            assertEquals(name, if (late <= 180) 1 else 0, phone.rang.size)
            assertNull(name, phone.next)
            for (days in 0L..8L) for (minutes in listOf(5L, 45L, 700L)) phone.goTo(arrives.plus(Duration.ofDays(days)).plusSeconds(minutes * 60))
            assertEquals("$name, afterwards", if (late <= 180) 1 else 0, phone.rang.size)
        }
    }

    /** The person chose that day on purpose, so a pause leaves a one-time alarm alone. */
    @Test
    fun aOneTimeAlarmRingsDuringAPause() {
        val pause = Pause.create(LocalDate.parse("2026-12-20"), LocalDate.parse("2027-01-05"))
        for (unlocked in listOf(true, false)) for (late in listOf(0L, 60L)) {
            val phone = phone(once("2026-12-24T20:00"), "2026-12-24T20:00")
            val planned = phone.next!!
            phone.pause = pause
            phone.reschedule()
            assertEquals(planned, phone.next)
            phone.deliver(planned, planned.trigger.plusSeconds(late * 60), unlocked)
            assertEquals("$unlocked $late", 1, phone.rang.size)
            phone.goTo(at("2026-12-26T07:00"))
            assertEquals(1, phone.rang.size)
        }
        // A new time zone moves its time into the past. The ring is near, so it is kept, pause or not.
        val near = phone(once("2026-12-24T20:00"), "2026-12-24T20:00")
        near.pause = pause
        near.zone = ZoneId.of("Europe/Helsinki")
        near.goTo(at("2026-12-25T07:20", near.zone))
        assertEquals(at("2026-12-25T07:00"), near.next?.trigger)
        // A repeating alarm at the same time stays quiet.
        assertTrue(pause!!.silences(Alarm(1, fixedTime = seven), LocalDate.parse("2026-12-25")))
        assertFalse(pause.silences(near.alarm, LocalDate.parse("2026-12-25")))
    }

    /** "Already up?" leaves out the only ring. The alarm then shows as off, and Undo brings back the same date. */
    @Test
    fun aSkippedOneTimeAlarmIsOffAndUndoBringsItBack() {
        val alarm = once("2026-12-24T20:00")
        fun skipped(date: LocalDate?) = AppSettings(true, alarms = listOf(alarm)).withSkip(1, date).alarms.single()
        val phone = phone(alarm, "2026-12-24T20:00")
        val planned = phone.next!!
        phone.now = at("2026-12-25T06:30")
        phone.alarm = SettingsCodec.decode(SettingsCodec.encode(AppSettings(true, alarms = listOf(skipped(alarm.onceDate))))).alarms.single()
        phone.reschedule()
        assertNull(phone.next)
        assertTrue("A skip is not a missed alarm", phone.reported.isEmpty())
        assertFalse(AlarmEdits.isOn(phone.alarm, phone.now, berlin))
        assertFalse(Upcoming().showsOn(phone.alarm, phone.now, berlin))
        phone.alarm = skipped(null)
        phone.reschedule()
        assertEquals(planned, phone.next)
        phone.goTo(planned.trigger)
        assertEquals(1, phone.rang.size)

        // Without Undo it stays silent, and the switch on Home gives it a new date.
        val quiet = phone(skipped(alarm.onceDate), "2026-12-25T06:30")
        for (time in listOf("2026-12-25T07:00", "2026-12-25T07:10", "2026-12-26T07:00")) quiet.goTo(at(time))
        assertTrue(quiet.rang.isEmpty() && quiet.reported.isEmpty())
        val again = AlarmEdits.switched(quiet.alarm, true, at("2026-12-25T06:40"), berlin)
        assertTrue(AlarmEdits.isOn(again, at("2026-12-25T06:40"), berlin))
        assertNull(again.skipDate)
    }

    @Test
    fun aOneTimeAlarmSavedAtTheLastMomentStillRings() {
        // Saved just before seven, scheduled just after.
        val phone = Phone(once("2026-12-24T06:59:59"), berlin, at("2026-12-24T07:00:01"))
        phone.reschedule()
        phone.ringIfDue()
        assertEquals(1, phone.rang.size)
        assertNull(phone.next)
    }

    @Test
    fun aFlightEastKeepsACloseRingOrTellsThePerson() {
        // The planned ring is six hours away, and seven o'clock passed two hours ago in the new time zone.
        val far = phone(once("2026-12-24T20:00"), "2026-12-24T20:00")
        far.zone = ZoneId.of("Asia/Tokyo")
        far.goTo(at("2026-12-25T09:00", far.zone))
        far.goTo(at("2026-12-25T09:05", far.zone))
        assertTrue(far.rang.isEmpty())
        assertEquals(listOf(at("2026-12-25T07:00", far.zone)), far.reported)
        // Less than three hours away, so it rings at the moment that was planned.
        val near = phone(once("2026-12-24T20:00"), "2026-12-24T20:00")
        near.zone = ZoneId.of("Europe/Helsinki")
        near.goTo(at("2026-12-25T07:20", near.zone))
        assertTrue(near.rang.isEmpty() && near.reported.isEmpty())
        assertEquals(at("2026-12-25T07:00"), near.next?.trigger)
        val shown = Upcoming(rings = mapOf(1 to near.next!!))
        assertTrue("The switch must not say off", shown.showsOn(near.alarm, near.now, near.zone))
        near.goTo(at("2026-12-25T07:00"))
        near.goTo(at("2026-12-25T07:10"))
        assertEquals(1, near.rang.size)
        assertTrue(near.reported.isEmpty())
        assertNull(near.next)
    }

    @Test
    fun aFlightWestAfterTheRingDoesNotRingAgain() {
        val auckland = ZoneId.of("Pacific/Auckland")
        val phone = phone(once("2026-12-24T01:00", auckland), "2026-12-24T01:00", auckland)
        phone.goTo(at("2026-12-24T07:00", auckland))
        phone.zone = ZoneId.of("Pacific/Honolulu")
        phone.goTo(at("2026-12-23T17:00", phone.zone))
        phone.goTo(at("2026-12-24T07:00", phone.zone))
        assertEquals(1, phone.rang.size)
        assertNull(phone.next)
    }

    @Test
    fun aClockThatWasWrongDoesNotLoseAOneTimeAlarm() {
        for (wrong in listOf("2026-12-25T07:45", "2027-02-01T12:00", "1970-01-01T01:00")) {
            val phone = phone(once("2026-12-24T20:00"), "2026-12-24T20:00")
            phone.goTo(at(wrong))
            phone.goTo(at("2026-12-24T20:05"))
            assertEquals(wrong, at("2026-12-25T07:00"), phone.next?.trigger)
            assertTrue(AlarmEdits.isOn(phone.alarm, phone.now, berlin))
        }
    }

    /** Whatever happens on the way, a one-time alarm rings once, or the person is told that it could not. */
    @Test
    fun aOneTimeAlarmIsNeverLostSilentlyAndNeverRingsTwice() {
        val random = Random(77)
        val zones = ZoneId.getAvailableZoneIds().sorted().map(ZoneId::of)
        var reported = 0
        repeat(20_000) { case ->
            val zone = zones.random(random)
            val start = Instant.ofEpochSecond(random.nextLong(1_767_225_600, 2_240_524_800))
            val alarm = AlarmEdits.prepared(Alarm(1, days = noDays, fixedTime = LocalTime.of(random.nextInt(24), random.nextInt(60))), start, zone)
            val name = "case $case: $alarm in $zone at $start"
            assertTrue(name, alarm.isValid && AlarmEdits.isOn(alarm, start, zone))
            val phone = Phone(alarm, zone, start).apply { reschedule() }
            assertEquals(name, 1, phone.plan!!.rings.size)
            repeat(12) {
                if (random.nextInt(4) == 0) phone.zone = zones.random(random)
                val next = phone.next?.trigger
                // Exactly at the ring, or at any other moment of the next half day, also after the phone was switched off.
                val step = phone.now.plusSeconds(random.nextLong(1, 43_200))
                phone.goTo(if (next != null && next > phone.now && random.nextInt(3) == 0) next else step)
            }
            phone.goTo(phone.now.plus(Duration.ofDays(3)))
            assertTrue("$name rang ${phone.rang}", phone.rang.size <= 1)
            assertTrue("$name was lost", phone.rang.size + phone.reported.size >= 1)
            assertNull(name, phone.next)
            if (phone.rang.isEmpty()) reported++
        }
        assertTrue("$reported", reported in 1_000..19_000)
    }

    // ---- Saving and switching

    @Test
    fun savingGivesANewDateAndRemovesWhatIsNotUsed() {
        val evening = at("2026-12-25T20:00")
        val spent = once("2026-12-24T20:00")
        val renamed = AlarmEdits.prepared(spent.copy(label = " Work\n"), evening, berlin)
        assertEquals("Work", renamed.label)
        assertEquals("The edit screen says tomorrow, so it is tomorrow", LocalDate.parse("2026-12-26"), renamed.onceDate)
        val weekly = AlarmEdits.prepared(spent.copy(days = setOf(DayOfWeek.MONDAY)), evening, berlin)
        assertTrue(weekly.onceDate == null && weekly.isValid)
        val limits = Alarm(1, notBefore = seven, notAfter = LocalTime.of(6, 0), fixedTime = seven)
        assertEquals(limits.copy(notBefore = null, notAfter = null), AlarmEdits.prepared(limits, evening, berlin))
        val sun = Alarm(1, offsetMinutes = 15, notBefore = seven, skipDate = LocalDate.parse("2026-12-27"))
        assertEquals("A sunrise alarm is stored as it is", sun, AlarmEdits.prepared(sun, evening, berlin))
    }

    @Test
    fun savingAOneTimeAlarmDuringItsSnoozeKeepsTheSnooze() {
        val phone = phone(once("2026-12-24T20:00"), "2026-12-24T20:00")
        phone.goTo(at("2026-12-25T07:00"))
        val snooze = Snooze(at("2026-12-25T07:10"), 600_000, 1)
        // What AlarmScheduler hands over for an alarm that was just changed.
        val start = phone.plan!!.copy(snooze = snooze, rings = emptyList(), handledDate = null, handledAt = null)
        val saved = AlarmEdits.prepared(phone.alarm.copy(label = "Work"), at("2026-12-25T07:02"), berlin)
        val new = PlanRules.refresh(start, saved, null, berlin, seven, false, at("2026-12-25T07:02"), emptyList(), pause = null)
        assertEquals(snooze, new.snooze)
        assertEquals(listOf(at("2026-12-26T07:00")), new.rings.map { it.trigger })
    }

    @Test
    fun theSwitchGivesAOneTimeAlarmANewDate() {
        val evening = at("2026-12-25T20:00")
        val spent = once("2026-12-24T20:00")
        assertFalse(Upcoming().showsOn(spent, evening, berlin))
        assertTrue("During a snooze it can be switched off", Upcoming(snoozed = setOf(1)).showsOn(spent, evening, berlin))
        val on = AlarmEdits.switched(spent, true, evening, berlin)
        assertEquals(LocalDate.parse("2026-12-26"), on.onceDate)
        val off = AlarmEdits.switched(on, false, evening, berlin)
        assertTrue(off.isValid && !AlarmEdits.isOn(off, evening, berlin) && !Upcoming(snoozed = setOf(1)).showsOn(off, evening, berlin))
    }

    // ---- Several alarms

    @Test
    fun aSnoozeOfOneAlarmDoesNotMoveOrRemoveAnother() {
        val first = phone(Alarm(1, fixedTime = seven), "2026-12-24T20:00")
        val second = phone(Alarm(2, fixedTime = LocalTime.of(7, 10)), "2026-12-24T20:00")
        first.goTo(at("2026-12-25T07:00"))
        val until = at("2026-12-25T07:10")
        first.plan = first.plan!!.copy(snooze = Snooze(until, 600_000, 1))
        listOf(first, second).forEach { it.now = until; it.reschedule() }
        // Both are due at the same moment and each keeps its own ring.
        assertEquals(until, first.plan!!.snooze!!.effectiveUntil(until, 600_000, 1))
        assertEquals(until, second.next?.trigger)
        second.ringIfDue()
        assertEquals(1, second.rang.size)
        assertEquals("The snooze of the first alarm is still there", until, first.plan!!.snooze?.until)
        assertEquals(at("2026-12-26T07:00"), first.next?.trigger)
    }

    @Test
    fun anEveningAlarmDoesNotTakeAwayTheCheckForTheMorning() {
        val now = at("2026-12-25T18:00")
        val evening = at("2026-12-25T22:30")
        val morning = at("2026-12-26T07:00")
        assertEquals(at("2026-12-25T22:00"), PlanRules.nextEveningCheck(listOf(morning, evening), now))
        // Three alarms in a row give one check, not three.
        val row = listOf(morning, morning.plusSeconds(300), morning.plusSeconds(600), at("2026-12-27T07:00"))
        assertEquals(at("2026-12-26T22:00"), PlanRules.nextEveningCheck(row, at("2026-12-25T22:01")))
        assertNull(PlanRules.nextEveningCheck(emptyList(), now))
    }

    // ---- Files, labels and titles

    @Test
    fun newValuesAreSavedAndAnOldFileKeepsItsSunriseAlarms() {
        val alarms = listOf(
            Alarm(1), Alarm(2, fixedTime = LocalTime.MIDNIGHT, label = "Ночь \"1\" · ☀"), once("2026-12-24T20:00", id = 3).copy(label = "Flight"),
        )
        assertEquals(alarms, SettingsCodec.decode(SettingsCodec.encode(AppSettings(alarms = alarms))).alarms)
        val old = SettingsCodec.decode("""{"v":1,"setupDone":true,"alarms":[{"id":1,"on":true,"offset":-45,"days":[1,2,3,4,5,6,7]}]}""")
        assertEquals(listOf(Alarm(1, offsetMinutes = -45)), old.alarms)
        assertFalse(PlanCodec.decode("""{"plans":[{"id":1}]}""").single().once)
    }

    @Test
    fun aOneTimeAlarmWithoutADateIsNotAccepted() {
        val read = SettingsCodec.decode("""{"alarms":[{"id":1,"days":[],"time":420},{"id":2,"days":[],"once":20000},{"id":3,"days":[],"time":420,"once":20000}]}""")
        assertEquals(listOf(3), read.alarms.map { it.id })
    }

    @Test
    fun theOpenPlanHoldsNoLabel() {
        val plan = PlanRules.refresh(null, Alarm(1, fixedTime = seven, label = "Doctor"), null, berlin, seven, false, at("2026-12-24T20:00"), pause = null)
        assertFalse("Doctor" in PlanCodec.encode(listOf(plan)))
    }

    @Test
    fun labelsAreShortAndOnOneLine() {
        assertEquals("Take pills", Alarm.cleanLabel("  Take\npills\u0000 "))
        assertNull(Alarm.cleanLabel(" \t\n"))
        assertEquals(Alarm.MAX_LABEL, Alarm.cleanLabel("x".repeat(500))!!.length)
        val cut = Alarm.cleanLabel("x".repeat(Alarm.MAX_LABEL - 1) + "😀")!!
        assertFalse("Half a character", cut.last().isSurrogate())
        listOf("a", cut, "x".repeat(39) + " y").forEach { assertEquals(Alarm.cleanLabel(it), Alarm.cleanLabel(Alarm.cleanLabel(it)!!)) }
    }

    @Test
    fun theRingingScreenShowsTheLabels() {
        val alarms = listOf(Alarm(1), Alarm(2, fixedTime = seven, label = "Work"), Alarm(3, fixedTime = seven, label = "Pills"), Alarm(4, fixedTime = seven))
        assertEquals("Work", RingTitle.labels(alarms, listOf(1, 2)))
        assertEquals("Work · Pills", RingTitle.labels(alarms, listOf(2, 3)))
        assertNull(RingTitle.labels(alarms, listOf(1, 4, 99)))
        assertTrue(RingTitle.isGreeting(alarms, listOf(4), 7))
        assertFalse(RingTitle.isGreeting(alarms, listOf(4), 15))
        assertTrue("A sunrise alarm greets at any hour", RingTitle.isGreeting(alarms, listOf(1), 15))
        assertTrue("Unknown before the first unlock", RingTitle.isGreeting(emptyList(), listOf(4), 15))
    }
}
