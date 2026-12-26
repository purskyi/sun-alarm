package app.sunalarm

import app.sunalarm.data.ActiveRing
import app.sunalarm.data.ActiveRingCodec
import app.sunalarm.data.AppSettings
import app.sunalarm.data.PlanCodec
import app.sunalarm.data.SettingsCodec
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.LimitHit
import app.sunalarm.domain.Place
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.Snooze
import app.sunalarm.domain.WakeCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/** Thousands of random cases with a fixed seed, so a failure can be repeated. Each message names its case. */
class RandomDataTest {
    private val zones = ZoneId.getAvailableZoneIds().sorted().map(ZoneId::of)

    private fun Random.time() = LocalTime.of(nextInt(24), nextInt(60))
    private fun Random.days() = DayOfWeek.entries.shuffled(this).take(nextInt(1, 8)).toSet()
    private fun Random.instant() = Instant.ofEpochSecond(nextLong(1_767_225_600, 2_240_524_800)) // 2026 to 2040
    private fun Random.place() = if (nextInt(20) == 0) null else {
        Place.create(nextDouble(-90.0, 90.0), nextDouble(-180.0, 180.0), null, Place.Source.MANUAL, Instant.EPOCH, 0)
    }

    private fun Random.alarm(id: Int = nextInt(1, Alarm.MAX_ID + 1)): Alarm {
        val limits = listOf(time(), time()).sorted()
        return Alarm(
            id, nextBoolean(), nextInt(-24, 25) * 5, days(), limits[0].takeIf { nextInt(4) == 0 }, limits[1].takeIf { nextInt(4) == 0 },
            "content://media/${nextInt(9_999)}".takeIf { nextBoolean() }, nextBoolean(), Alarm.SNOOZE_CHOICES.random(this),
            nextInt(0, 121), LocalDate.ofEpochDay(nextLong(20_454, 25_932)).takeIf { nextBoolean() }, nextBoolean(),
        )
    }

    /** Also alarms at a fixed time, some of them for one date only. */
    private fun Random.anyAlarm(id: Int): Alarm {
        val alarm = alarm(id)
        if (nextBoolean()) return alarm
        val label = "Label $id".takeIf { nextBoolean() }
        if (nextBoolean()) return alarm.copy(fixedTime = time(), label = label)
        return alarm.copy(fixedTime = time(), days = emptySet(), onceDate = LocalDate.ofEpochDay(nextLong(20_454, 25_932)), label = label)
    }

    @Test
    fun ringTimesAlwaysFollowTheRules() {
        val random = Random(20261224)
        repeat(20_000) { case ->
            val zone = zones.random(random)
            val now = random.instant()
            val today = now.atZone(zone).toLocalDate()
            val alarm = random.alarm().copy(skipDate = today.plusDays(random.nextLong(0, 9)).takeIf { random.nextBoolean() })
            val handled = today.minusDays(random.nextLong(0, 2)).takeIf { random.nextBoolean() }
            val fallback = random.time()
            val rings = AlarmCalculator.upcoming(alarm, now, random.place(), zone, fallback, RingPlan.RINGS_KEPT, handled, pause = null)
            val name = "case $case: $alarm in $zone at $now, handled $handled"

            assertEquals(name, RingPlan.RINGS_KEPT, rings.size)
            assertEquals(name, rings.sortedBy { it.trigger }, rings)
            assertEquals(name, rings.size, rings.map { it.date }.toSet().size)
            rings.forEach { ring ->
                assertTrue(name, ring.trigger > now)
                assertTrue(name, ring.date.dayOfWeek in alarm.days && ring.date != alarm.skipDate && ring.date != handled)
                val sunrise = ring.sunrise
                when {
                    sunrise == null -> assertTrue(name, ring.noSunrise != null)
                    ring.limitHit == null -> assertEquals(name, alarm.offsetMinutes * 60L, Duration.between(sunrise, ring.trigger).seconds)
                    ring.limitHit == LimitHit.NOT_BEFORE -> assertTrue(name, ring.trigger > sunrise.plusSeconds(alarm.offsetMinutes * 60L))
                    else -> assertTrue(name, ring.trigger < sunrise.plusSeconds(alarm.offsetMinutes * 60L))
                }
            }
        }
    }

    /**
     * Two hundred simulated phones, each for more than a year. The plan is recalculated at random moments and also at the
     * exact second of the alarm. Every chosen day must ring exactly once.
     */
    @Test
    fun everyChosenDayRingsExactlyOnceForAYear() {
        val random = Random(7)
        repeat(200) { case ->
            val zone = zones.random(random)
            val place = random.place()
            val fallback = random.time()
            val alarm = random.alarm(1).copy(enabled = true, skipDate = null, fixedTime = random.time().takeIf { case % 3 == 0 })
            var now = random.instant()
            val name = "case $case: $alarm at $place in $zone from $now"
            fun fresh(old: RingPlan?) = PlanRules.merge(
                old,
                RingPlan(
                    1,
                    AlarmCalculator.upcoming(alarm, now, place, zone, fallback, RingPlan.RINGS_KEPT, old?.handledDate, pause = null)
                        .map { PlannedRing(it.date, it.trigger) },
                    null, true, 10, 60,
                ),
                now,
            )
            var plan = fresh(null)
            val first = plan.rings.first().date
            val rang = mutableListOf<LocalDate>()
            while (rang.isEmpty() || rang.last() < first.plusDays(400)) {
                val next = plan.rings.first { it.date != plan.handledDate }
                // Someone opens the app, or the phone restarts, at any moment before the alarm.
                repeat(random.nextInt(3)) {
                    val wait = Duration.between(now, next.trigger).seconds
                    if (wait > 1) now = now.plusSeconds(random.nextLong(0, wait))
                    plan = fresh(plan)
                }
                val due = plan.rings.first { it.date != plan.handledDate }
                assertEquals(name, next, due)
                now = due.trigger.plusSeconds(random.nextLong(0, 60))
                if (random.nextBoolean()) plan = fresh(plan)
                val ring = plan.rings.first { it.date != plan.handledDate && PlanRules.due(it.trigger, now) == PlanRules.Due.RING }
                rang += ring.date
                plan = fresh(PlanRules.afterRing(plan, ring.date, zone))
                assertTrue("$name rings twice", plan.rings.none { it.date in rang })
            }
            val wanted = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= rang.last() }.filter { it.dayOfWeek in alarm.days }.toList()
            // Near midnight two neighbouring dates can ring in the other order. Each still rings exactly once.
            assertEquals(name, wanted, rang.filter { it >= first && it <= rang.last() }.sorted())
        }
    }

    @Test
    fun everythingThatIsSavedIsReadBack() {
        val random = Random(42)
        repeat(3_000) { case ->
            val settings = AppSettings(
                random.nextBoolean(), random.place(), random.time(), List(random.nextInt(0, 8)) { random.anyAlarm(it + 1) },
                random.nextBoolean(), random.nextBoolean(),
            )
            assertEquals("case $case", settings, SettingsCodec.decode(SettingsCodec.encode(settings)))
            val plans = List(random.nextInt(0, 5)) { random.plan(it + 1) }
            assertEquals("case $case", plans, PlanCodec.decode(PlanCodec.encode(plans)))
        }
    }

    private fun Random.plan(id: Int) = RingPlan(
        id, List(nextInt(0, 8)) { PlannedRing(LocalDate.ofEpochDay(20_500L + it), Instant.ofEpochSecond(1_771_200_000L + it * 86_400L)) },
        "content://media/$id".takeIf { nextBoolean() }, nextBoolean(), Alarm.SNOOZE_CHOICES.random(this), nextInt(0, 121),
        LocalDate.ofEpochDay(20_499).takeIf { nextBoolean() },
        Snooze(Instant.ofEpochMilli(nextLong(0, 2_000_000_000_000)), nextLong(), nextInt()).takeIf { nextBoolean() },
        WakeCheck.entries.random(this), nextBoolean(), Instant.ofEpochMilli(nextLong(0, 2_000_000_000_000)).takeIf { nextBoolean() },
        nextBoolean(),
    )

    /** Files with broken, missing or swapped parts. Reading may refuse the file, but must never return an impossible alarm. */
    @Test
    fun damagedFilesNeverCreateImpossibleAlarms() {
        val random = Random(99)
        val settings = SettingsCodec.encode(AppSettings(true, random.place(), random.time(), List(4) { random.anyAlarm(it + 1) }, loud = true))
        val plans = PlanCodec.encode(List(4) { random.plan(it + 1) })
        val active = ActiveRingCodec.encode(ActiveRing(listOf(1, 2), Instant.now(), 10, 60, 3))
        var read = 0
        repeat(30_000) { case ->
            val name = "case $case"
            accept { SettingsCodec.decode(random.damage(settings)) }?.let { value ->
                read++
                assertTrue(name, value.alarms.all { it.isValid } && value.alarms.size <= Alarm.MAX_ALARMS)
                value.place?.let { assertTrue(name, it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0) }
                // What was read must also be usable: this is what runs right after loading.
                value.alarms.forEach { AlarmCalculator.upcoming(it, Instant.now(), value.place, ZoneId.of("Europe/Kyiv"), value.fallbackTime, 7, pause = null) }
            }
            accept { PlanCodec.decode(random.damage(plans)) }?.forEach {
                assertTrue(name, (it.alarmId in 1..Alarm.MAX_ID || it.alarmId == RingPlan.TEST_ID) && it.fadeSeconds in 0..Alarm.MAX_FADE)
                assertTrue(name, it.snoozeMinutes in Alarm.SNOOZE_CHOICES && it.soundUri?.let(Alarm::isAllowedSound) != false)
            }
            accept { ActiveRingCodec.decode(random.damage(active)) }?.let { assertTrue(name, it.volumeBefore == null || it.volumeBefore in 0..100) }
        }
        assertTrue("Too few files were readable to prove anything: $read", read > 1_000)
    }

    /** The app treats every Exception while reading as a damaged file. An Error would crash it, so that is not caught here. */
    private fun <T> accept(decode: () -> T): T? = try {
        decode()
    } catch (_: Exception) {
        null
    }

    private fun Random.damage(text: String): String {
        var result = text
        repeat(nextInt(1, 4)) {
            val from = nextInt(result.length.coerceAtLeast(1))
            val to = (from + nextInt(1, 12)).coerceAtMost(result.length)
            result = when (nextInt(5)) {
                0 -> result.take(from)
                1 -> result.removeRange(from.coerceAtMost(to), to)
                2 -> result.replaceRange(from.coerceAtMost(to), to, String(CharArray(to - from.coerceAtMost(to)) { nextInt(32, 127).toChar() }))
                3 -> Regex("-?\\d+").findAll(result).toList().randomOrNull(this)
                    ?.let { result.replaceRange(it.range, listOf("-1", "0", "99999999999999999999", "1e300", "null", "\"x\"", "[]").random(this)) } ?: result
                else -> result.substring(0, from) + result.substring(from.coerceAtMost(to), to) + result.substring(from)
            }
        }
        return result
    }
}
