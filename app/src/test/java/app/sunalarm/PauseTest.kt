package app.sunalarm

import app.sunalarm.data.AppSettings
import app.sunalarm.data.PlanCodec
import app.sunalarm.data.SettingsCodec
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.Pause
import app.sunalarm.domain.Place
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.Snooze
import app.sunalarm.domain.WakeCheck
import app.sunalarm.domain.firstRingAfter
import app.sunalarm.ui.pickedDay
import app.sunalarm.ui.toPickerMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import java.util.TimeZone
import kotlin.random.Random

/** "Pause between two dates". Nothing may ring inside, everything must ring outside, and it must end by itself. */
class PauseTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val honolulu = ZoneId.of("Pacific/Honolulu")
    private val auckland = ZoneId.of("Pacific/Auckland")
    private val seven = LocalTime.of(7, 0)
    private val zones = ZoneId.getAvailableZoneIds().sorted().map(ZoneId::of)

    private fun day(text: String): LocalDate = LocalDate.parse(text)
    private fun at(local: String, zone: ZoneId = berlin): Instant = LocalDateTime.parse(local).atZone(zone).toInstant()
    private fun pause(from: String, until: String) = checkNotNull(Pause.create(day(from), day(until)))
    private fun next(alarm: Alarm, now: Instant, pause: Pause?, zone: ZoneId = berlin, place: Place? = null) =
        AlarmCalculator.upcoming(alarm, now, place, zone, seven, 1, pause = pause).single()

    /** Does what AlarmScheduler does with a plan, without Android. [locked] stands for the time before the first unlock. */
    private class Phone(val alarm: Alarm, val pause: Pause?, var zone: ZoneId, val fallback: LocalTime, var now: Instant, val place: Place? = null) {
        var plan: RingPlan = PlanRules.refresh(null, alarm, place, zone, fallback, false, now, pause = pause)
        var locked = false
        val rang = mutableListOf<LocalDate>()
        val missed = mutableListOf<LocalDate>()

        /** Everything goes through the stored text, as in a restart. */
        fun reschedule() {
            val stored = PlanCodec.decode(PlanCodec.encode(listOf(plan))).single()
            missed += PlanRules.missed(stored, now).map { it.date }
            val old = PlanRules.withoutMissed(stored, now, zone)
            plan = if (locked) old else PlanRules.refresh(old, alarm, place, zone, fallback, false, now, stored.rings, pause)
        }

        fun clock(to: Instant) {
            now = to
            reschedule()
            val due = plan.rings.firstOrNull { it.date != plan.handledDate && PlanRules.due(it.trigger, now) == PlanRules.Due.RING } ?: return
            rang += due.date
            plan = PlanRules.afterRing(plan, due.date, zone)
            reschedule()
        }

        fun ringNext() = clock(checkNotNull(plan.next).trigger)
    }

    // ---- The two dates

    @Test
    fun bothDaysBelongToThePause() {
        val pause = pause("2026-12-28", "2027-01-03")
        assertEquals(7, pause.days)
        assertFalse(day("2026-12-27") in pause)
        assertTrue(day("2026-12-28") in pause && day("2027-01-03") in pause)
        assertFalse(day("2027-01-04") in pause)
        assertFalse(pause.isOver(day("2027-01-03")))
        assertTrue(pause.isOver(day("2027-01-04")))
        assertEquals(1, pause("2026-12-28", "2026-12-28").days)
    }

    @Test
    fun aPauseWithoutAnEndOrWithImpossibleDaysDoesNotExist() {
        assertNull(Pause.create(day("2026-12-28"), day("2026-12-27")))
        assertNotNull(Pause.create(day("2026-12-28"), day("2026-12-28").plusDays(Pause.MAX_DAYS - 1L)))
        assertNull(Pause.create(day("2026-12-28"), day("2026-12-28").plusDays(Pause.MAX_DAYS.toLong())))
    }

    @Test
    fun choosingEitherDayAlwaysGivesAPossiblePause() {
        val random = Random(1)
        repeat(5_000) {
            val start = day("2026-12-26").plusDays(random.nextLong(0, 200))
            val pause = checkNotNull(Pause.create(start, start.plusDays(random.nextLong(0, Pause.MAX_DAYS.toLong()))))
            val chosen = start.plusDays(random.nextLong(-200, 400))
            val moved = pause.startingOn(chosen)
            assertEquals(chosen, moved.from)
            assertEquals(moved, Pause.create(moved.from, moved.until))
            val ended = pause.endingOn(chosen)
            assertEquals(chosen, ended.until)
            assertEquals(ended, Pause.create(ended.from, ended.until))
        }
    }

    @Test
    fun theFirstSuggestionLeavesTodayAlone() {
        val today = day("2026-12-26")
        val pause = Pause.suggested(today)
        assertFalse(today in pause)
        assertEquals(7, pause.days)
    }

    /** The picker counts in UTC. A phone far east or west must not shift the day. */
    @Test
    fun thePickerKeepsTheDayInEveryTimeZone() {
        val before = TimeZone.getDefault()
        try {
            for (zone in listOf("Pacific/Kiritimati", "Pacific/Niue", "Europe/Berlin", "America/Sao_Paulo")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                val day = day("2026-12-31")
                assertEquals(zone, day, pickedDay(day.toPickerMillis()))
                assertEquals(zone, day, pickedDay(day.toPickerMillis() + 86_399_999))
            }
        } finally {
            TimeZone.setDefault(before)
        }
    }

    // ---- Ring times

    @Test
    fun theLastRingBeforeAndTheFirstAfterAreKept() {
        val pause = pause("2026-12-28", "2027-01-03")
        assertEquals(at("2026-12-27T07:00"), next(Alarm(1), at("2026-12-27T06:00"), pause).trigger)
        for (now in listOf("2026-12-27T07:00", "2026-12-28T00:00", "2026-12-31T23:59", "2027-01-03T23:59", "2027-01-04T06:59")) {
            assertEquals(now, at("2027-01-04T07:00"), next(Alarm(1), at(now), pause).trigger)
        }
        assertEquals(at("2027-01-05T07:00"), next(Alarm(1), at("2027-01-04T07:00"), pause).trigger)
    }

    /** The app looks about eight weeks ahead. The longest pause must not use up that time. */
    @Test
    fun theLongestPauseStillFindsTheNextRing() {
        val now = at("2026-06-01T12:00")
        for (length in listOf(1L, 7L, 55L, 58L, Pause.MAX_DAYS.toLong())) for (weekday in DayOfWeek.entries) for (count in listOf(1, 7, 14)) {
            val pause = checkNotNull(Pause.create(day("2026-06-02"), day("2026-06-01").plusDays(length)))
            val alarm = Alarm(1, days = setOf(weekday))
            val rings = AlarmCalculator.upcoming(alarm, now, null, berlin, seven, count, pause = pause)
            assertEquals("$length days, $weekday", count, rings.size)
            assertTrue(rings.all { it.date.dayOfWeek == weekday && it.date > pause.until })
            assertTrue(rings.first().date <= pause.until.plusDays(7))
        }
    }

    /** An alarm before midnight belongs to the next day, as with weekdays and "Skip one ring". */
    @Test
    fun anAlarmBeforeMidnightBelongsToTheDayOfItsSunrise() {
        val tromso = Place.create(69.65, 18.96, null, Place.Source.MANUAL, Instant.EPOCH, 3600)!!
        val oslo = ZoneId.of("Europe/Oslo")
        val alarm = Alarm(1, offsetMinutes = -120)
        val early = AlarmCalculator.upcoming(alarm, at("2026-05-01T12:00", oslo), tromso, oslo, seven, 30, pause = null)
            .first { it.trigger.atZone(oslo).toLocalDate() < it.date }
        val pause = checkNotNull(Pause.create(early.date.minusDays(5), early.date.minusDays(1)))
        assertEquals(early, next(alarm, early.trigger.minusSeconds(7_200), pause, oslo, tromso))
        assertEquals(early, firstRingAfter(pause, listOf(alarm), at("2026-05-01T12:00", oslo), tromso, oslo, seven))
    }

    @Test
    fun theFirstAlarmAfterThePauseIsTheEarliestOfAllAlarmsThatAreOn() {
        val pause = pause("2026-12-28", "2027-01-03") // Monday to Sunday
        val alarms = listOf(
            Alarm(1, enabled = false),
            Alarm(2, days = setOf(DayOfWeek.WEDNESDAY)),
            Alarm(3, days = setOf(DayOfWeek.TUESDAY), skipDate = day("2027-01-05")),
        )
        fun first(now: String, list: List<Alarm> = alarms) = firstRingAfter(pause, list, at(now), null, berlin, seven)?.date
        assertEquals(day("2027-01-06"), first("2026-12-20T12:00"))
        assertEquals(day("2027-01-06"), first("2027-01-02T12:00"))
        assertNull(first("2026-12-20T12:00", alarms.take(1)))
    }

    @Test
    fun aSkippedDayAndAPauseWorkTogether() {
        val pause = pause("2026-12-28", "2027-01-03")
        val alarm = Alarm(1, skipDate = day("2027-01-04"))
        assertEquals(day("2027-01-05"), next(alarm, at("2026-12-30T12:00"), pause).date)
    }

    @Test
    fun rulesHoldForRandomPauses() {
        val random = Random(20270103)
        repeat(20_000) { case ->
            val zone = zones.random(random)
            val now = Instant.ofEpochSecond(random.nextLong(1_767_225_600, 2_240_524_800))
            val today = now.atZone(zone).toLocalDate()
            val from = today.plusDays(random.nextLong(-70, 70))
            val pause = checkNotNull(Pause.create(from, from.plusDays(random.nextLong(0, Pause.MAX_DAYS.toLong()))))
            val place = Place.create(random.nextDouble(-90.0, 90.0), random.nextDouble(-180.0, 180.0), null, Place.Source.MANUAL, Instant.EPOCH, 0)
            val alarm = Alarm(1, offsetMinutes = random.nextInt(-24, 25) * 5, days = DayOfWeek.entries.shuffled(random).take(random.nextInt(1, 8)).toSet())
            val handled = today.minusDays(random.nextLong(0, 2)).takeIf { random.nextBoolean() }
            val name = "case $case: $alarm, $pause, $zone, $now"
            val rings = AlarmCalculator.upcoming(alarm, now, place, zone, seven, 7, handled, pause)
            // The same answer as looking at every single day by hand.
            val expected = (-3L..200L).map(today::plusDays)
                .filter { it.dayOfWeek in alarm.days && it != handled && (it < pause.from || it > pause.until) }
                .map { AlarmCalculator.occurrence(alarm, it, place, zone, seven) }.filter { it.trigger > now }.take(7).sortedBy { it.trigger }
            assertEquals(name, expected, rings)
        }
    }

    // ---- Ends by itself: restart, locked phone, clock and time zone

    @Test
    fun aRestartDuringThePauseChangesNothing() {
        val phone = Phone(Alarm(1), pause("2026-12-28", "2027-01-03"), berlin, seven, at("2026-12-27T20:00"))
        for (now in listOf("2026-12-28T06:59", "2026-12-28T07:00", "2026-12-31T07:00", "2027-01-03T07:00", "2027-01-03T23:00")) {
            phone.locked = !phone.locked
            phone.clock(at(now))
            assertEquals(now, at("2027-01-04T07:00"), phone.plan.next?.trigger)
        }
        assertTrue(phone.rang.isEmpty() && phone.missed.isEmpty())
        phone.ringNext()
        assertEquals(listOf(day("2027-01-04")), phone.rang)
    }

    /**
     * After a restart nobody may unlock the phone for weeks. The settings cannot be read, and the plan adds the same weekday
     * of the next week. It must jump over the pause and lose no weekday after it.
     */
    @Test
    fun aPhoneThatStaysLockedKeepsThePauseAndEveryDayAfterIt() {
        val random = Random(99)
        repeat(3_000) { case ->
            val start = day("2026-02-01").plusDays(random.nextLong(0, 300))
            val from = start.plusDays(random.nextLong(-3, 20))
            val pause = Pause.create(from, from.plusDays(random.nextLong(0, Pause.MAX_DAYS.toLong())))!!.takeIf { random.nextInt(10) > 0 }
            val alarm = Alarm(1, days = DayOfWeek.entries.shuffled(random).take(random.nextInt(1, 8)).toSet())
            val phone = Phone(alarm, pause, berlin, seven, start.atTime(12, 0).atZone(berlin).toInstant())
            phone.locked = true
            val last = start.plusDays(120)
            while (phone.plan.next!!.date <= last) phone.ringNext()
            val expected = generateSequence(start.plusDays(1)) { it.plusDays(1) }.takeWhile { it <= last }
                .filter { it.dayOfWeek in alarm.days && (pause == null || it !in pause) }.toList()
            assertEquals("case $case: $alarm, $pause, from $start", expected, phone.rang)
        }
    }

    @Test
    fun aWrongClockDuringThePauseNeitherEndsNorExtendsIt() {
        val pause = pause("2026-12-28", "2027-01-03")
        val real = at("2026-12-30T12:00")
        for (wrong in listOf("1970-01-01T00:01", "2026-12-20T12:00", "2027-01-03T12:00", "2027-01-20T12:00", "2031-06-01T12:00")) {
            val phone = Phone(Alarm(1), pause, berlin, seven, real)
            phone.clock(at(wrong))
            phone.clock(real.plusSeconds(120))
            assertEquals(wrong, at("2027-01-04T07:00"), phone.plan.next?.trigger)
        }
    }

    @Test
    fun aClockThatJumpsOverTheEndRingsAgain() {
        val phone = Phone(Alarm(1), pause("2026-12-28", "2027-01-03"), berlin, seven, at("2026-12-30T12:00"))
        phone.clock(at("2027-01-04T06:00"))
        assertEquals(at("2027-01-04T07:00"), phone.plan.next?.trigger)
        phone.clock(at("2027-01-04T07:10"))
        assertEquals(listOf(day("2027-01-04")), phone.rang)
    }

    /** The days count where the person is. On holiday far away the pause ends with the local calendar. */
    @Test
    fun thePauseFollowsTheTimeZoneOfThePhone() {
        val pause = pause("2026-12-28", "2027-01-03")
        val phone = Phone(Alarm(1), pause, berlin, seven, at("2026-12-29T12:00"))
        for (zone in listOf(honolulu, auckland, berlin)) {
            phone.zone = zone
            phone.reschedule()
            assertEquals("$zone", at("2027-01-04T07:00", zone), phone.plan.next?.trigger)
        }
    }

    @Test
    fun travelRestartsAndClockChangesNeverBreakThePause() {
        val random = Random(4)
        repeat(1_500) { case ->
            val start = Instant.ofEpochSecond(random.nextLong(1_767_225_600, 2_240_524_800))
            val from = start.atZone(berlin).toLocalDate().plusDays(random.nextLong(-2, 12))
            val pause = checkNotNull(Pause.create(from, from.plusDays(random.nextLong(0, 40))))
            val alarm = Alarm(1, days = DayOfWeek.entries.shuffled(random).take(random.nextInt(1, 8)).toSet())
            val phone = Phone(alarm, pause, berlin, seven, start)
            val name = "case $case: $alarm, $pause from $start"
            repeat(25) {
                when (random.nextInt(4)) {
                    0 -> phone.zone = zones.random(random)
                    1 -> phone.now = phone.now.plusSeconds(random.nextLong(0, Duration.between(phone.now, phone.plan.next!!.trigger).seconds.coerceAtLeast(1)))
                    2 -> phone.locked = random.nextBoolean()
                    else -> phone.ringNext()
                }
                // Opened and unlocked, the phone always knows its next ring, and it is the first open day after now.
                if (!phone.locked) {
                    phone.reschedule()
                    val next = checkNotNull(phone.plan.next) { name }
                    assertTrue(name, next.date !in pause && next.date.dayOfWeek in alarm.days)
                    val today = phone.now.atZone(phone.zone).toLocalDate()
                    assertTrue("$name: $next", next.date <= maxOf(today, pause.until).plusDays(9))
                }
            }
            assertTrue(name, phone.rang.none { it in pause })
        }
    }

    // ---- A ring that was kept after a change of place or time zone

    private val london = ZoneId.of("Europe/London")

    /** Ten minutes before a ring in London the phone changes to Berlin time, where seven o'clock has already passed. */
    private fun keptRing(alarm: Alarm, pause: Pause?): PlannedRing? {
        val now = at("2026-12-28T06:50", london)
        val planned = PlanRules.refresh(null, Alarm(1), null, london, seven, false, now, pause = null)
        assertEquals(day("2026-12-28"), planned.next?.date)
        return PlanRules.refresh(planned, alarm, null, berlin, seven, false, now, pause = pause).next
    }

    @Test
    fun aKeptRingRespectsThePauseAndTheSkip() {
        assertEquals(PlannedRing(day("2026-12-28"), at("2026-12-28T07:00", london)), keptRing(Alarm(1), null))
        assertEquals("A pause that begins tomorrow", day("2026-12-28"), keptRing(Alarm(1), pause("2026-12-29", "2027-01-03"))?.date)
        assertEquals("A pause that began today", day("2027-01-04"), keptRing(Alarm(1), pause("2026-12-28", "2027-01-03"))?.date)
        assertEquals("Skipped", day("2026-12-29"), keptRing(Alarm(1, skipDate = day("2026-12-28")), null)?.date)
    }

    /** The kept ring comes on top of the rings before a pause, and every weekday after it is still planned for a locked phone. */
    @Test
    fun aKeptRingLeavesThePlanAfterThePauseComplete() {
        val pause = pause("2026-12-30", "2027-01-10")
        val now = at("2026-12-28T06:50", london)
        val old = PlanRules.refresh(null, Alarm(1), null, london, seven, false, now, pause = pause)
        val rings = PlanRules.refresh(old, Alarm(1), null, berlin, seven, false, now, pause = pause).rings
        assertEquals(listOf(day("2026-12-28"), day("2026-12-29")), rings.map { it.date }.filter { it < pause.from })
        assertEquals(DayOfWeek.entries.toSet(), rings.filter { it.date > pause.until }.map { it.date.dayOfWeek }.toSet())
        assertEquals(rings.size, rings.map { it.date }.toSet().size)
    }

    /** Its new time has already passed, so only the moment that was planned can bring it back. */
    @Test
    fun aKeptRingComesBackWhenTheSkipOrThePauseIsTakenBack() {
        val now = at("2026-12-28T06:50", london)
        val ring = PlannedRing(day("2026-12-28"), at("2026-12-28T07:00", london))
        val quiet = listOf(Alarm(1, skipDate = ring.date) to null, Alarm(1) to pause("2026-12-28", "2027-01-03"))
        fun stored(plan: RingPlan) = PlanCodec.decode(PlanCodec.encode(listOf(plan))).single()
        fun refresh(old: RingPlan, alarm: Alarm, time: Instant, pause: Pause?) =
            PlanRules.refresh(PlanRules.withoutMissed(old, time, berlin), alarm, null, berlin, seven, false, time, old.rings, pause)
        for ((alarm, pause) in quiet) for (keptFirst in listOf(true, false)) {
            var plan = PlanRules.refresh(null, Alarm(1), null, london, seven, false, now, pause = null)
            if (keptFirst) plan = stored(refresh(plan, Alarm(1), now, null))
            assertEquals(ring, plan.next)
            repeat(3) { plan = stored(refresh(plan, alarm, now.plusSeconds(it * 60L), pause)) }
            assertTrue(plan.rings.none { it.date == ring.date })
            assertEquals(ring, plan.silenced)
            val back = refresh(plan, Alarm(1), now.plusSeconds(300), null)
            assertEquals(ring, back.next)
            assertEquals("Only once", 1, back.rings.count { it.date == ring.date })
            assertNull(back.silenced)
            // Too late: that moment has passed.
            val late = refresh(plan, Alarm(1), ring.trigger.plusSeconds(60), null)
            assertEquals(day("2026-12-29"), late.next?.date)
            assertNull(late.silenced)
        }
    }

    // ---- Starting and ending a pause

    @Test
    fun endingAPauseEarlyBringsTomorrowBack() {
        val now = at("2026-12-30T12:00")
        val paused = PlanRules.refresh(null, Alarm(1), null, berlin, seven, false, now, pause = pause("2026-12-28", "2027-01-03"))
        val open = PlanRules.refresh(paused, Alarm(1), null, berlin, seven, false, now, pause = null)
        assertEquals(at("2026-12-31T07:00"), open.next?.trigger)
        assertNull(open.pause)
    }

    /** Recalculating keeps a ring that is due at this very second. It must not do so when that day has just become quiet. */
    @Test
    fun aDayThatHasJustBecomeQuietDoesNotRing() {
        val now = at("2026-12-28T07:00").plusMillis(300)
        val due = RingPlan(1, listOf(PlannedRing(day("2026-12-28"), at("2026-12-28T07:00"))), null, true, 10, 60)
        fun next(alarm: Alarm, pause: Pause?) = PlanRules.refresh(due, alarm, null, berlin, seven, false, now, pause = pause).next?.date
        assertEquals("Without a pause it still rings", day("2026-12-28"), next(Alarm(1), null))
        assertEquals(day("2027-01-04"), next(Alarm(1), pause("2026-12-28", "2027-01-03")))
        assertEquals(day("2026-12-29"), next(Alarm(1, skipDate = day("2026-12-28")), null))
    }

    @Test
    fun aSnoozeIsKeptWhenAPauseBegins() {
        val now = at("2026-12-28T07:05")
        val snooze = Snooze(now.plusSeconds(300), 1, 1)
        val old = RingPlan(1, emptyList(), null, true, 10, 60, handledDate = day("2026-12-28"), snooze = snooze, check = WakeCheck.READY)
        val plan = PlanRules.refresh(old, Alarm(1, wakeCheck = true), null, berlin, seven, false, now, pause = pause("2026-12-28", "2027-01-03"))
        assertEquals(snooze, plan.snooze)
        assertEquals(WakeCheck.READY, plan.check)
    }

    @Test
    fun theEveningCheckComesBeforeTheFirstRingAfterThePause() {
        val now = at("2026-12-30T12:00")
        val plan = PlanRules.refresh(null, Alarm(1), null, berlin, seven, false, now, pause = pause("2026-12-28", "2027-01-03"))
        assertEquals(at("2027-01-03T22:00"), PlanRules.eveningCheck(plan.next?.trigger, now))
    }

    // ---- Storage

    @Test
    fun thePauseSurvivesARoundTrip() {
        for (pause in listOf(null, pause("2026-12-28", "2027-01-03"))) for (early in listOf(true, false)) {
            val settings = AppSettings(setupDone = true, alarms = listOf(Alarm(1)), pause = pause, earlyNotice = early)
            assertEquals(settings, SettingsCodec.decode(SettingsCodec.encode(settings)))
            val plan = RingPlan(1, emptyList(), null, true, 10, 60, pause = pause)
            assertEquals(listOf(plan), PlanCodec.decode(PlanCodec.encode(listOf(plan))))
        }
    }

    /** A damaged file must never leave the alarms off for ever. */
    @Test
    fun damagedOrOldFilesHaveNoPause() {
        fun read(part: String) = SettingsCodec.decode("""{"setupDone":true,"alarms":[{"id":1,"on":true,"days":[1]}]$part}""")
        assertNotNull(read(""","pauseFrom":20815,"pauseUntil":20821""").pause)
        val bad = listOf(
            "", ""","pauseFrom":20815""", ""","pauseUntil":20821""", ""","pauseFrom":20821,"pauseUntil":20815""",
            ""","pauseFrom":20815,"pauseUntil":2932896""", ""","pauseFrom":-5,"pauseUntil":20821""", ""","pauseFrom":"x","pauseUntil":null""",
        )
        for (part in bad) {
            val settings = read(part)
            assertNull(part, settings.pause)
            assertEquals(part, 1, settings.alarms.size)
            assertFalse(settings.earlyNotice)
            assertNull(part, PlanCodec.decode("""{"plans":[{"id":1$part}]}""").single().pause)
        }
    }
}
