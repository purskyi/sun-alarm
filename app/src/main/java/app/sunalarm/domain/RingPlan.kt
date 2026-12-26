package app.sunalarm.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class PlannedRing(val date: LocalDate, val trigger: Instant)

/** A snooze, kept in wall time and in time since boot so that a clock change cannot move it. */
data class Snooze(val until: Instant, val untilElapsedMs: Long, val bootCount: Int) {
    /** Never further away than the longest snooze, even if the clock was reset or the file is damaged. */
    fun effectiveUntil(now: Instant, elapsedMs: Long, currentBoot: Int): Instant =
        minOf(if (currentBoot == bootCount) now.plusMillis(untilElapsedMs - elapsedMs) else until, now + LONGEST)

    private companion object {
        val LONGEST: Duration = Duration.ofMinutes(Alarm.SNOOZE_CHOICES.max().toLong())
    }
}

/** Where the question "Are you awake?" stands for one alarm. */
enum class WakeCheck {
    OFF,

    /** The next Dismiss starts the question. */
    READY,

    /** The pending snooze is the ring that comes if nobody answers. */
    ASKING,

    /** Answered, or it already rang once more. Nothing is asked until the next ordinary ring. */
    DONE,
}

/**
 * All that is needed to ring one alarm before the first unlock after a reboot.
 * It holds no location, sunrise time, offset or limit.
 */
data class RingPlan(
    val alarmId: Int,
    val rings: List<PlannedRing>,
    val soundUri: String?,
    val vibrate: Boolean,
    val snoozeMinutes: Int,
    val fadeSeconds: Int,
    val handledDate: LocalDate? = null,
    val snooze: Snooze? = null,
    val check: WakeCheck = WakeCheck.OFF,
    /** Raises a low alarm volume while ringing. */
    val loud: Boolean = false,
    /** When the ring of [handledDate] was planned. Null in files of the first version. */
    val handledAt: Instant? = null,
) {
    companion object {
        /** Enough for a week of a locked phone without keeping a long list of dawn times. */
        const val RINGS_KEPT = 7
        const val TEST_ID = 10_000

        /** "Are you awake?" is asked this long after Dismiss. Without an answer the alarm rings again. */
        val ASK_AFTER: Duration = Duration.ofMinutes(5)
        val ASK_WAIT: Duration = Duration.ofMinutes(3)

        /** A ring that is later than this is reported as missed instead of ringing. */
        val LATE_LIMIT: Duration = Duration.ofMinutes(30)

        /** The same ring does not come twice if the clock goes back by less than this. */
        val CLOCK_CORRECTION: Duration = Duration.ofHours(3)

        /** After flying west the same date can have a second morning. It counts as a new one from here on. */
        val NEW_MORNING: Duration = Duration.ofHours(12)

        /** A ring this close is kept when a new place or time zone would move it into the past. */
        val KEEP_AHEAD: Duration = Duration.ofHours(3)
    }
}

/** Decisions about due, late and missed rings. Pure code, so every case can be unit tested. */
object PlanRules {
    enum class Due { NOT_YET, RING, MISSED }

    fun due(trigger: Instant, now: Instant): Due = when {
        trigger > now -> Due.NOT_YET
        Duration.between(trigger, now) <= RingPlan.LATE_LIMIT -> Due.RING
        else -> Due.MISSED
    }

    /** Marks [date] as done. While the phone is still locked the same weekday next week is added. */
    fun afterRing(plan: RingPlan, date: LocalDate, zone: ZoneId): RingPlan {
        val done = plan.rings.firstOrNull { it.date == date } ?: return plan.copy(handledDate = date, handledAt = null)
        return moveOn(plan, done, zone).copy(handledDate = date, handledAt = done.trigger)
    }

    private fun moveOn(plan: RingPlan, done: PlannedRing, zone: ZoneId): RingPlan {
        val nextWeek = PlannedRing(done.date.plusWeeks(1), done.trigger.atZone(zone).plusWeeks(1).toInstant())
        val rest = plan.rings.filter { it.date != done.date && it.trigger > done.trigger }
        val extended = if (rest.any { it.date == nextWeek.date }) rest else rest + nextWeek
        return plan.copy(rings = extended.sortedBy { it.trigger })
    }

    /**
     * Forgets which day already rang when that day is still to come: the clock was wrong and has been put right,
     * or a flight over the date line brings the same date again. Otherwise that alarm would be left out silently.
     */
    private fun withValidMark(plan: RingPlan, now: Instant, triggerOn: (LocalDate) -> Instant): RingPlan {
        val date = plan.handledDate ?: return plan
        val at = plan.handledAt ?: return plan
        val outdated = now < at - RingPlan.CLOCK_CORRECTION || triggerOn(date) >= at + RingPlan.NEW_MORNING
        return if (outdated) plan.copy(handledDate = null, handledAt = null) else plan
    }

    /** Rings that passed too long ago to ring now, for example while the phone was switched off. */
    fun missed(plan: RingPlan, now: Instant): List<PlannedRing> =
        plan.rings.filter { it.date != plan.handledDate && due(it.trigger, now) == Due.MISSED }

    /** The plan without the rings that were [missed]. They are not marked as done, because they never rang. */
    fun withoutMissed(plan: RingPlan, now: Instant, zone: ZoneId): RingPlan =
        missed(plan, now).fold(plan) { result, ring -> moveOn(result, ring, zone) }

    /** The plan of one alarm, calculated again from the settings. */
    fun refresh(
        old: RingPlan?,
        alarm: Alarm,
        place: Place?,
        zone: ZoneId,
        fallback: LocalTime,
        loud: Boolean,
        now: Instant,
        /** The rings as they were planned, without the estimates of [withoutMissed]. */
        planned: List<PlannedRing> = old?.rings.orEmpty(),
    ): RingPlan {
        val before = old?.let { plan ->
            withValidMark(plan, now) { AlarmCalculator.occurrence(alarm, it, place, zone, fallback).trigger }
        }
        // Its new time has just passed without a ring, so it comes at the moment that was planned.
        val overtaken = planned.filter {
            it.date != before?.handledDate && it.trigger > now && it.trigger <= now + RingPlan.KEEP_AHEAD &&
                it.date.dayOfWeek in alarm.days && it.date != alarm.skipDate &&
                AlarmCalculator.occurrence(alarm, it.date, place, zone, fallback).trigger <= now
        }
        val upcoming = AlarmCalculator.upcoming(alarm, now, place, zone, fallback, RingPlan.RINGS_KEPT, before?.handledDate)
            .map { PlannedRing(it.date, it.trigger) }
        val rings = (overtaken + upcoming).sortedBy { it.trigger }
        val fresh = RingPlan(
            alarm.id, rings, alarm.soundUri, alarm.vibrate, alarm.snoozeMinutes, alarm.fadeSeconds,
            check = if (alarm.wakeCheck) WakeCheck.READY else WakeCheck.OFF, loud = loud,
        )
        return merge(before, fresh, now)
    }

    /** The state of the wake-up question after the system alarm fired. [ordinary] is false for a snooze. */
    fun checkAfterFiring(check: WakeCheck, ordinary: Boolean): WakeCheck = when {
        check == WakeCheck.OFF -> WakeCheck.OFF
        ordinary -> WakeCheck.READY
        check == WakeCheck.ASKING -> WakeCheck.DONE
        else -> check
    }

    /**
     * When to look for problems in the evening: well before the alarm, while the person is probably still up.
     * Null when that moment has passed.
     */
    fun eveningCheck(nextRing: Instant?, now: Instant): Instant? =
        nextRing?.minus(EVENING_CHECK_BEFORE)?.takeIf { it > now }

    private val EVENING_CHECK_BEFORE: Duration = Duration.ofHours(9)

    /**
     * Merges fresh ring times into an old plan. A ring that is due right now is kept first,
     * so recalculating at the exact alarm moment can never swallow it.
     */
    fun merge(old: RingPlan?, fresh: RingPlan, now: Instant): RingPlan {
        if (old == null) return fresh
        val dueNow = old.rings.firstOrNull { it.date != old.handledDate && due(it.trigger, now) == Due.RING }
        val rings = if (dueNow == null) fresh.rings else listOf(dueNow) + fresh.rings.filter { it.date != dueNow.date }
        val check = if (fresh.check == WakeCheck.OFF || old.check == WakeCheck.OFF) fresh.check else old.check
        // Without the question, the ring that waits for its answer makes no sense any more.
        val snooze = old.snooze.takeUnless { old.check == WakeCheck.ASKING && check == WakeCheck.OFF }
        return fresh.copy(rings = rings, handledDate = old.handledDate, handledAt = old.handledAt, snooze = snooze, check = check)
    }
}
