package app.sunalarm

import app.sunalarm.alarm.Upcoming
import app.sunalarm.data.AppSettings
import app.sunalarm.data.Loaded
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.Pause
import app.sunalarm.domain.Place
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.widget.NextRing
import app.sunalarm.widget.NextSunrise
import app.sunalarm.widget.WidgetFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** What the widget says, compared with what really rings. */
class WidgetFactsTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val home = place(52.52, 13.40)
    private val evening = at("2026-12-25T22:00", berlin)

    private fun place(lat: Double, lon: Double) = Place.create(lat, lon, "Secret town", Place.Source.CITY, Instant.EPOCH, 0)!!

    private fun at(local: String, zone: ZoneId) = LocalDateTime.parse(local).atZone(zone).toInstant()

    private fun settings(vararg alarms: Alarm, place: Place? = home) =
        AppSettings(setupDone = true, place = place, alarms = alarms.toList())

    /** The plans that AlarmScheduler would store. */
    private fun plans(settings: AppSettings, now: Instant, zone: ZoneId, old: List<RingPlan> = emptyList()) =
        settings.alarms.filter { it.enabled }.map { alarm ->
            PlanRules.refresh(old.firstOrNull { it.alarmId == alarm.id }, alarm, settings.place, zone, settings.fallbackTime, false, now, pause = settings.pause)
        }

    private fun facts(
        settings: AppSettings,
        now: Instant = evening,
        zone: ZoneId = berlin,
        plans: List<RingPlan> = plans(settings, now, zone),
    ) = WidgetFacts.of(upcoming(plans), Loaded.Value(settings), now, zone)

    /** As in AlarmScheduler.upcoming. */
    private fun upcoming(plans: List<RingPlan>, again: Instant? = null) =
        Upcoming(plans.mapNotNull { plan -> plan.rings.firstOrNull { it.date != plan.handledDate }?.let { plan.alarmId to it } }.toMap(), again)

    private fun planned(vararg times: Instant) =
        Upcoming(times.withIndex().associate { (id, time) -> id + 1 to PlannedRing(LocalDate.parse("2026-12-26"), time) })

    private val WidgetFacts.ringTime get() = (ring as NextRing.At).time
    private val WidgetFacts.sunriseTime get() = (sunrise as NextSunrise.At).time

    @Test
    fun showsTheNextRingAndTheNextSunrise() {
        val facts = facts(settings(Alarm(1, offsetMinutes = -30), Alarm(2, offsetMinutes = 20)))
        assertEquals(at("2026-12-26T08:16", berlin), facts.sunriseTime)
        assertEquals(at("2026-12-26T07:46", berlin), facts.ringTime)
        assertEquals(-30f, facts.fromSunrise, 0f)
        assertEquals(facts.ringTime.plusSeconds(120), facts.outdatedAt)
    }

    @Test
    fun theSunriseOfTodayCountsUntilItIsOver() {
        val settings = settings(Alarm(1, days = setOf(DayOfWeek.MONDAY)))
        val rise = at("2026-12-26T08:16", berlin)
        assertEquals(rise, facts(settings, rise.minusMillis(1)).sunriseTime)
        assertEquals(rise, facts(settings, rise.minusMillis(1)).outdatedAt)
        assertEquals(LocalDate.parse("2026-12-27"), facts(settings, rise).sunriseTime.atZone(berlin).toLocalDate())
        assertEquals(LocalDate.parse("2026-12-28"), facts(settings, rise).ringTime.atZone(berlin).toLocalDate())
    }

    @Test
    fun aSkippedRingIsNotShown() {
        val alarm = Alarm(1)
        val skipped = facts(settings(alarm.copy(skipDate = LocalDate.parse("2026-12-26"))))
        assertEquals(LocalDate.parse("2026-12-27"), skipped.ringTime.atZone(berlin).toLocalDate())
        // The sunrise still happens.
        assertEquals(facts(settings(alarm)).sunriseTime, skipped.sunriseTime)
    }

    @Test
    fun anEditedAlarmMovesTheRing() {
        val before = facts(settings(Alarm(1, offsetMinutes = 0)))
        val after = facts(settings(Alarm(1, offsetMinutes = 45)))
        assertEquals(before.ringTime.plusSeconds(45 * 60), after.ringTime)
        assertEquals(before.sunriseTime, after.sunriseTime)
    }

    @Test
    fun aRingThatIsDoneIsNotShownAgain() {
        val settings = settings(Alarm(1))
        val first = plans(settings, evening, berlin).single()
        val ring = first.rings.first()
        val done = PlanRules.afterRing(first, ring.date, berlin)
        // The clock can still be a moment before the ring when the system alarm arrives.
        val facts = facts(settings, ring.trigger.minusMillis(500), plans = plans(settings, ring.trigger, berlin, listOf(done)))
        assertEquals(ring.date.plusDays(1), facts.ringTime.atZone(berlin).toLocalDate())
    }

    @Test
    fun anotherTimeZoneChangesTheDayAndTheRing() {
        val auckland = ZoneId.of("Pacific/Auckland")
        val facts = facts(settings(Alarm(1, offsetMinutes = 0), place = place(-36.85, 174.76)), evening, auckland)
        assertEquals(facts.sunriseTime, facts.ringTime)
        assertEquals(LocalDate.parse("2026-12-27"), facts.ringTime.atZone(auckland).toLocalDate())
    }

    /** The rule of Home: whichever comes first. */
    @Test
    fun aSnoozeIsShownOnlyWhileItComesFirst() {
        val settings = settings(Alarm(1))
        val plans = plans(settings, evening, berlin)
        val ring = plans.single().rings.first().trigger
        fun ring(again: Instant) = WidgetFacts.of(upcoming(plans, again), Loaded.Value(settings), evening, berlin).ring
        assertEquals(NextRing.At(evening.plusSeconds(600), again = true), ring(evening.plusSeconds(600)))
        assertEquals(NextRing.At(ring), ring(ring.plusSeconds(60)))
        assertEquals("A snooze that is over", NextRing.At(ring), ring(evening.minusSeconds(1)))
    }

    @Test
    fun aRingThatIsDueStaysUntilTheNextOneIsKnown() {
        val settings = Loaded.Value(settings(Alarm(1), Alarm(2)))
        val due = evening.plusSeconds(600)
        fun at(now: Instant, upcoming: Upcoming = planned(due)) = WidgetFacts.of(upcoming, settings, now, berlin)
        assertEquals(due, at(due.plusSeconds(1_800)).ringTime)
        assertTrue(at(due.plusSeconds(1_800)).outdatedAt > due.plusSeconds(1_800))
        assertEquals("Nothing was set again", NextRing.Unknown, at(due.plusSeconds(1_801)).ring)
        val later = due.plusSeconds(3_600)
        assertEquals("Another alarm comes later", later, at(due, planned(due, later)).ringTime)
    }

    @Test
    fun theColorsFollowTheClosestSunrise() {
        val settings = Loaded.Value(settings(Alarm(1)))
        fun minutes(local: String) = WidgetFacts.of(planned(at(local, berlin)), settings, evening, berlin).fromSunrise
        assertEquals(-496f, minutes("2026-12-26T00:00"), 0f)
        assertEquals(44f, minutes("2026-12-26T09:00"), 0f)
        assertTrue("Late in the evening the next sunrise is closer", minutes("2026-12-26T23:00") < -120f)
    }

    @Test
    fun saysThatNoAlarmIsOnOnlyWhenThatIsCertain() {
        assertEquals(NextRing.Off, facts(settings(Alarm(1, enabled = false))).ring)
        assertEquals(NextRing.Off, facts(settings()).ring)
        // An alarm is on, but the plan is empty or damaged.
        assertEquals(NextRing.Unknown, facts(settings(Alarm(1)), plans = emptyList()).ring)
        val nothing = WidgetFacts.of(Upcoming(), Loaded.Unavailable, evening, berlin)
        assertEquals(NextRing.Unknown, nothing.ring)
        assertEquals(NextSunrise.Hidden, nothing.sunrise)
        // After "Delete all my data", and before the setup.
        val fresh = WidgetFacts.of(Upcoming(), Loaded.Missing, evening, berlin)
        assertEquals(NextRing.Off, fresh.ring)
        assertEquals(NextSunrise.NoPlace, fresh.sunrise)
    }

    @Test
    fun aOneTimeAlarmThatIsOverIsOff() {
        val once = Alarm(1, fixedTime = LocalTime.of(7, 0), days = emptySet(), onceDate = LocalDate.parse("2026-12-25"))
        assertEquals(NextRing.Off, facts(settings(once), plans = emptyList()).ring)
        val tomorrow = once.copy(onceDate = LocalDate.parse("2026-12-26"))
        assertEquals(at("2026-12-26T07:00", berlin), facts(settings(tomorrow)).ringTime)
        assertEquals(NextRing.Unknown, facts(settings(tomorrow), plans = emptyList()).ring)
    }

    @Test
    fun duringAPauseTheFirstRingAfterItIsShown() {
        val pause = Pause.create(LocalDate.parse("2026-12-26"), LocalDate.parse("2027-01-08"))
        val facts = facts(settings(Alarm(1)).copy(pause = pause))
        assertEquals(LocalDate.parse("2027-01-09"), facts.ringTime.atZone(berlin).toLocalDate())
    }

    @Test
    fun theRingIsShownWhenTheSettingsCannotBeRead() {
        val plans = plans(settings(Alarm(1)), evening, berlin)
        val facts = WidgetFacts.of(upcoming(plans), Loaded.Unavailable, evening, berlin)
        assertEquals(plans.single().rings.first().trigger, facts.ringTime)
        assertEquals(NextSunrise.Hidden, facts.sunrise)
        assertEquals(0f, facts.fromSunrise, 0f)
    }

    @Test
    fun theFarNorthHasNoSunriseButStillAnAlarm() {
        val oslo = ZoneId.of("Europe/Oslo")
        val north = place(69.65, 18.96)
        val winter = facts(settings(Alarm(1), place = north), at("2026-12-25T22:00", oslo), oslo)
        assertEquals(NextSunrise.None, winter.sunrise)
        assertEquals(at("2026-12-26T07:00", oslo), winter.ringTime)
        assertEquals(-120f, winter.fromSunrise, 0f)
        assertEquals("Looks again after midnight", at("2026-12-26T00:00", oslo), winter.outdatedAt)
        val summer = facts(settings(Alarm(1), place = north), at("2026-06-20T22:00", oslo), oslo)
        assertEquals(NextSunrise.None, summer.sunrise)
        assertEquals(120f, summer.fromSunrise, 0f)
    }

    @Test
    fun withoutAPlaceTheFallbackTimeIsShown() {
        val facts = facts(settings(Alarm(1), place = null).copy(fallbackTime = LocalTime.of(6, 30)))
        assertEquals(at("2026-12-26T06:30", berlin), facts.ringTime)
        assertEquals(NextSunrise.NoPlace, facts.sunrise)
    }

    @Test
    fun theFactsHoldNoPlace() {
        val text = facts(settings(Alarm(1))).toString()
        listOf("Secret", "52.5", "13.4").forEach { assertFalse(text, text.contains(it)) }
    }

    /** Many alarms, places, zones and moments: the widget always names the first ring, and never something that is over. */
    @Test
    fun alwaysAgreesWithTheAlarms() {
        val random = Random(26)
        val zones = listOf("Europe/Berlin", "Pacific/Auckland", "America/St_Johns", "Asia/Kathmandu", "Pacific/Apia", "America/Nuuk", "UTC").map(ZoneId::of)
        repeat(1_500) {
            val zone = zones.random(random)
            val now = at("2026-01-01T00:00", zone).plusSeconds(random.nextLong(0, 366L * 86_400))
            val alarms = (1..random.nextInt(1, 5)).map { id ->
                Alarm(
                    id, random.nextInt(4) > 0, random.nextInt(-24, 25) * 5, DayOfWeek.entries.shuffled(random).take(random.nextInt(1, 8)).toSet(),
                    skipDate = now.atZone(zone).toLocalDate().plusDays(random.nextLong(0, 4)).takeIf { random.nextBoolean() },
                )
            }
            val settings = settings(*alarms.toTypedArray(), place = place(random.nextDouble(-75.0, 75.0), random.nextDouble(-180.0, 180.0)))
            val facts = facts(settings, now, zone)
            val expected = alarms.filter { it.enabled }
                .flatMap { AlarmCalculator.upcoming(it, now, settings.place, zone, settings.fallbackTime, 7, pause = null) }.minByOrNull { it.trigger }
            assertEquals(expected?.trigger, (facts.ring as? NextRing.At)?.time)
            (facts.sunrise as? NextSunrise.At)?.let {
                assertTrue(it.time > now)
                assertTrue(Duration.between(now, it.time) < Duration.ofHours(50))
                assertTrue(facts.outdatedAt <= it.time)
            }
            assertTrue(facts.outdatedAt > now)
            assertTrue(facts.outdatedAt <= now.plusSeconds(86_400))
        }
    }

    /** Follows one phone for weeks. The widget is only drawn when it is outdated, and is right at every quarter of an hour. */
    @Test
    fun staysRightBetweenItsUpdates() {
        val settings = settings(Alarm(1, offsetMinutes = -20), Alarm(2, offsetMinutes = 60, days = setOf(DayOfWeek.SUNDAY)))
        // Over the start of summer time on 28 March 2027.
        var now = at("2027-03-20T12:00", berlin)
        var shown = facts(settings, now)
        var updates = 0
        repeat(96 * 21) {
            now = now.plusSeconds(900)
            // A ring makes the app calculate again. Everything else is up to the widget.
            if (now >= minOf(shown.outdatedAt, shown.ringTime)) {
                shown = facts(settings, now)
                updates++
            }
            val fresh = facts(settings, now)
            assertEquals(fresh.ring, shown.ring)
            assertEquals(fresh.sunrise, shown.sunrise)
        }
        assertTrue("$updates updates in 21 days", updates in 21..70)
    }
}
