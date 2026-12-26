package app.sunalarm

import app.sunalarm.data.PhoneLog
import app.sunalarm.data.PhoneLogCodec
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlanRules.Due
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.Promise
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.WakeCheck
import app.sunalarm.health.PhoneMaker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Phones that deliver alarms late or throw them away. */
class LatePhoneTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.parse("2026-03-10")
    private val trigger = Instant.parse("2026-03-10T05:00:00Z")

    /** Set in the evening, when the phone had been on for 100 hours, for eight hours later. */
    private val promise = Promise(trigger, elapsedMs = hours(108), bootCount = 7)

    private fun hours(value: Long) = value * 3_600_000

    private fun minutes(value: Long): Duration = Duration.ofMinutes(value)

    /** The decision for a ring that arrives [late] minutes after its time. */
    private fun due(late: Long, clockMoved: Duration = Duration.ZERO, restarted: Boolean = false): Due {
        val now = trigger + minutes(late)
        val elapsed = if (restarted) hours(1) else promise.elapsedMs + (minutes(late) - clockMoved).toMillis()
        val delay = promise.delay(now, elapsed, if (restarted) 8 else 7)
        return PlanRules.due(trigger, now, PlanRules.lateLimit(delay))
    }

    @Test
    fun aRingThatThePhoneDeliversLateStillRingsForThreeHours() {
        assertEquals(listOf(Due.RING, Due.RING, Due.RING, Due.MISSED), listOf(29L, 31L, 180L, 181L).map { due(it) })
    }

    @Test
    fun aChangedClockKeepsTheShortLimit() {
        for (moved in listOf(minutes(60), minutes(-60), minutes(15), minutes(200))) {
            assertEquals("$moved", listOf(Due.RING, Due.MISSED, Due.MISSED), listOf(29L, 31L, 181L).map { due(it, clockMoved = moved) })
        }
        // A small correction, as phones do it on their own, is not a changed clock.
        for (seconds in listOf(120L, -120L)) assertEquals(Due.RING, due(31, clockMoved = Duration.ofSeconds(seconds)))
        for (seconds in listOf(121L, -121L)) assertEquals(Due.MISSED, due(31, clockMoved = Duration.ofSeconds(seconds)))
    }

    @Test
    fun aRestartKeepsTheShortLimit() {
        assertEquals(listOf(Due.RING, Due.MISSED, Due.MISSED), listOf(29L, 31L, 181L).map { due(it, restarted = true) })
    }

    @Test
    fun theDelayIsMeasuredSinceBoot() {
        fun delay(late: Long, boot: Int = 7) = promise.delay(trigger.plusMillis(late), promise.elapsedMs + late, boot)
        assertEquals(Duration.ofMillis(250), delay(250))
        assertEquals(minutes(42), delay(minutes(42).toMillis()))
        // Android may deliver a moment early.
        assertEquals(Duration.ZERO, delay(-300))
        assertNull(delay(250, boot = 8))
        // The wall clock was corrected by 40 seconds, but the phone was only 10 seconds late.
        assertEquals(Duration.ofSeconds(10), promise.delay(trigger.plusSeconds(50), promise.elapsedMs + 10_000, 7))
    }

    /** Only this app can send these numbers, but a wrong one must not crash the alarm. */
    @Test
    fun impossibleNumbersSayNothing() {
        for (elapsed in listOf(Long.MIN_VALUE, Long.MAX_VALUE, -1L)) {
            assertNull(Promise(trigger, elapsed, 7).delay(trigger, hours(108), 7))
        }
        for (at in listOf(Instant.ofEpochMilli(Long.MIN_VALUE), Instant.ofEpochMilli(Long.MAX_VALUE))) {
            assertNull(Promise(at, hours(108), 7).delay(trigger, hours(108), 7))
        }
    }

    @Test
    fun calculatingAgainNeverBringsBackARingFromHoursAgo() {
        val ring = PlannedRing(today, trigger)
        val old = RingPlan(1, listOf(ring), null, true, 10, 60)
        val tomorrow = PlannedRing(today.plusDays(1), trigger.plusSeconds(86_300))
        // Only the system alarm of this ring can prove that the phone was late. Another alarm that fires on time cannot:
        // with a full storage the app may have forgotten that this one was already turned off.
        val now = trigger + minutes(45)
        assertEquals(listOf(ring), PlanRules.missed(old, now))
        val fresh = old.copy(rings = listOf(tomorrow))
        assertEquals(listOf(tomorrow), PlanRules.merge(PlanRules.withoutMissed(old, now, zone), fresh, now).rings)
        assertEquals(listOf(tomorrow), PlanRules.merge(old, fresh, now).rings)
    }

    /** Every ring has two system alarms, and a late phone delivers both. */
    @Test
    fun oneRingCountsOnce() {
        val ring = PlannedRing(today, trigger)
        val plan = RingPlan(1, listOf(ring), null, true, 10, 60)
        assertTrue("It rang", PlanRules.isFirstDelivery(plan, ring, rang = true))
        assertFalse("The second one", PlanRules.isFirstDelivery(PlanRules.afterRing(plan, today, zone), ring, rang = false))
        val now = trigger + minutes(240)
        assertTrue("Too late to ring", PlanRules.isFirstDelivery(plan, ring, rang = false))
        assertFalse("The second one, too late to ring", PlanRules.isFirstDelivery(PlanRules.withoutMissed(plan, now, zone), ring, rang = false))
        assertTrue("The plan was lost", PlanRules.isFirstDelivery(null, ring, rang = true))
    }

    @Test
    fun theRingAfterAreYouAwakeNeverComesHoursLater() {
        val now = trigger + minutes(45)
        assertEquals(Due.RING, PlanRules.snoozeDue(WakeCheck.READY, trigger, now, RingPlan.LATE_DELIVERY))
        assertEquals(Due.MISSED, PlanRules.snoozeDue(WakeCheck.ASKING, trigger, now, RingPlan.LATE_DELIVERY))
        assertEquals(Due.RING, PlanRules.snoozeDue(WakeCheck.ASKING, trigger, trigger + minutes(20), RingPlan.LATE_DELIVERY))
    }

    @Test
    fun aLostSystemAlarmIsNoticed() {
        val now = trigger.minusSeconds(3_600)
        val armed = listOf(trigger.plusSeconds(600), trigger)
        assertTrue("None", PlanRules.systemAlarmIsLost(armed, null, now))
        assertTrue("Later", PlanRules.systemAlarmIsLost(armed, trigger.plusSeconds(600), now))
        assertFalse("Same", PlanRules.systemAlarmIsLost(armed, trigger, now))
        assertFalse("Earlier, of another app", PlanRules.systemAlarmIsLost(armed, trigger.minusSeconds(1_800), now))
        assertFalse("No alarm is on", PlanRules.systemAlarmIsLost(emptyList(), null, now))
    }

    @Test
    fun aRingInProgressIsNotALostAlarm() {
        for (seconds in listOf(-4L, 0L, 30L, 290L)) {
            assertFalse("$seconds s", PlanRules.systemAlarmIsLost(listOf(trigger), null, trigger.plusSeconds(seconds)))
        }
        // Two hours later it is neither ringing nor waiting.
        assertTrue(PlanRules.systemAlarmIsLost(listOf(trigger), null, trigger.plusSeconds(7_200)))
    }

    @Test
    fun theMakerIsFoundByItsFirstWord() {
        val expected = mapOf(
            "samsung" to PhoneMaker.SAMSUNG, "Xiaomi" to PhoneMaker.XIAOMI, "Redmi" to PhoneMaker.XIAOMI, "POCO" to PhoneMaker.XIAOMI,
            "OPPO" to PhoneMaker.OPPO, "OnePlus" to PhoneMaker.OPPO, "realme" to PhoneMaker.OPPO, "vivo" to PhoneMaker.VIVO,
            "iQOO" to PhoneMaker.VIVO, "HONOR" to PhoneMaker.HONOR, "HUAWEI" to PhoneMaker.HONOR, "TECNO MOBILE LIMITED" to PhoneMaker.TECNO,
            "INFINIX MOBILITY LIMITED" to PhoneMaker.TECNO, " itel " to PhoneMaker.TECNO, "motorola" to PhoneMaker.OTHER,
            "Google" to PhoneMaker.OTHER, "Vivotek" to PhoneMaker.OTHER, "" to PhoneMaker.OTHER, " " to PhoneMaker.OTHER, null to PhoneMaker.OTHER,
        )
        expected.forEach { (name, maker) -> assertEquals("$name", maker, PhoneMaker.of(name)) }
        // In Turkish a capital I becomes another letter, and "INFINIX" would not be found.
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
            assertEquals(PhoneMaker.TECNO, PhoneMaker.of("INFINIX"))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test
    fun aSystemUpdateIsAskedAboutOnlyWhereItMatters() {
        assertTrue(PhoneMaker.SAMSUNG.asksAgain("a", "b"))
        assertFalse("The same version", PhoneMaker.SAMSUNG.asksAgain("a", "a"))
        assertFalse("First start", PhoneMaker.SAMSUNG.asksAgain(null, "b"))
        assertFalse(PhoneMaker.OTHER.asksAgain("a", "b"))
        assertFalse(PhoneMaker.TECNO.asksAgain("a", "b"))
        assertEquals(listOf(PhoneMaker.OTHER), PhoneMaker.entries.filter { !it.stopsApps })
    }

    @Test
    fun theLastSevenDelaysAreKept() {
        val log = (0L..9L).fold(PhoneLog(build = "x")) { log, minute -> log.withDelay(minutes(minute)) }
        assertEquals((3L..9L).map { it * 60 }, log.delays)
        assertEquals(7, log.lateCount)
        assertEquals(log, PhoneLogCodec.decode(PhoneLogCodec.encode(log)))
        assertEquals(PhoneLog(), PhoneLogCodec.decode(PhoneLogCodec.encode(PhoneLog())))
        // The second system alarm comes after 60 seconds, so a ring that needed it counts as late.
        assertEquals(1, PhoneLog(listOf(0, 59, 60)).lateCount)
    }

    @Test
    fun damagedDelaysAreDropped() {
        val read = PhoneLogCodec.decode("""{"late":[-5,"text",null,99999999999,30,1,2,3,4,5,6,7],"build":""}""")
        assertEquals(PhoneLog(listOf(1, 2, 3, 4, 5, 6, 7)), read)
        assertEquals(PhoneLog.LONGEST, PhoneLog().withDelay(Duration.ofDays(400)).delays.single())
    }
}
