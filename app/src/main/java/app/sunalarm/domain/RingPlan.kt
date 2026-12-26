package app.sunalarm.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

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
 * It holds no location, sunrise time, offset or limit. It does hold the dates of a pause.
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
    /** Rings on one date only, so no ring is added for the week after. */
    val once: Boolean = false,
    /** Needed before the first unlock too, when next week's ring is added without the settings. */
    val pause: Pause? = null,
    /** The next planned ring that was skipped or paused. It comes back at this moment if the person changes their mind. */
    val silenced: PlannedRing? = null,
) {
    /** The ring that comes next, without a snooze. */
    val next: PlannedRing? get() = rings.firstOrNull { it.date != handledDate }

    companion object {
        /** Enough for a week of a locked phone without keeping a long list of dawn times. */
        const val RINGS_KEPT = 7
        const val TEST_ID = 10_000

        /** "Are you awake?" is asked this long after Dismiss. Without an answer the alarm rings again. */
        val ASK_AFTER: Duration = Duration.ofMinutes(5)
        val ASK_WAIT: Duration = Duration.ofMinutes(3)

        /** A ring that is later than this is reported as missed instead of ringing. */
        val LATE_LIMIT: Duration = Duration.ofMinutes(30)

        /** The limit when the phone was on all the time and simply delivered the system alarm late. */
        val LATE_DELIVERY: Duration = Duration.ofHours(3)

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

    fun due(trigger: Instant, now: Instant, limit: Duration = RingPlan.LATE_LIMIT): Due = when {
        trigger > now -> Due.NOT_YET
        Duration.between(trigger, now) <= limit -> Due.RING
        else -> Due.MISSED
    }

    /**
     * How late the ring of one system alarm may be. [delay] comes from the [Promise] of that alarm, and null means that
     * nothing is known. It says nothing about other alarms, which may have rung already.
     */
    fun lateLimit(delay: Duration?): Duration = if (delay == null) RingPlan.LATE_LIMIT else RingPlan.LATE_DELIVERY

    /** The person had already dismissed the alarm when "Are you awake?" was asked, so that ring never comes hours later. */
    fun snoozeDue(check: WakeCheck, until: Instant, now: Instant, limit: Duration): Due =
        due(until, now, if (check == WakeCheck.ASKING) RingPlan.LATE_LIMIT else limit)

    /**
     * True when the [planned] ring that a system alarm carries is missing from the plan, although it has not rung yet.
     * A later ring that is done stands for it too. After a flight over the date line two dates can ring within hours,
     * and the plan only remembers the last one.
     */
    fun isLost(plan: RingPlan, planned: PlannedRing, now: Instant, limit: Duration): Boolean {
        val done = planned.date == plan.handledDate || plan.handledAt?.let { it >= planned.trigger && it <= now } == true
        return !done && plan.rings.none { it.date == planned.date && due(it.trigger, now, limit) == Due.RING }
    }

    /** True when a delivered system alarm is the first one for its ring. A second one for the same ring must not count again. */
    fun isFirstDelivery(plan: RingPlan?, planned: PlannedRing, rang: Boolean): Boolean =
        planned.date != plan?.handledDate && (rang || plan?.rings?.any { it.date == planned.date } == true)

    /**
     * True when the system no longer holds the first of the times it was given. [system] is the next alarm clock of all apps,
     * so an earlier one proves nothing, but none or only a later one does. Around the time of a ring nothing can be said.
     */
    fun systemAlarmIsLost(armed: List<Instant>, system: Instant?, now: Instant): Boolean {
        val first = armed.minOrNull() ?: return false
        if (armed.any { it > now - RING_IN_PROGRESS && it < now.plusSeconds(5) }) return false
        return system == null || system > first.plusSeconds(1)
    }

    private val RING_IN_PROGRESS: Duration = Duration.ofMinutes(5)

    /** Marks [date] as done. While the phone is still locked the same weekday next week is added, or the first one after a pause. */
    fun afterRing(plan: RingPlan, date: LocalDate, zone: ZoneId): RingPlan {
        val done = plan.rings.firstOrNull { it.date == date } ?: return plan.copy(handledDate = date, handledAt = null)
        return moveOn(plan, done, zone).copy(handledDate = date, handledAt = done.trigger)
    }

    private fun moveOn(plan: RingPlan, done: PlannedRing, zone: ZoneId): RingPlan {
        val nextDate = nextOpenWeek(done.date, plan.pause)
        val nextWeek = PlannedRing(nextDate, done.trigger.atZone(zone).plusDays(ChronoUnit.DAYS.between(done.date, nextDate)).toInstant())
        val rest = plan.rings.filter { it.date != done.date && it.trigger > done.trigger }
        val extended = if (plan.once || rest.any { it.date == nextWeek.date }) rest else rest + nextWeek
        return plan.copy(rings = extended.sortedBy { it.trigger })
    }

    /**
     * Forgets which day already rang when that day is still to come: the clock was wrong and has been put right,
     * or a flight over the date line brings the same date again. Otherwise that alarm would be left out silently.
     */
    private fun withValidMark(plan: RingPlan, now: Instant, triggerOn: (LocalDate) -> Instant): RingPlan {
        val date = plan.handledDate ?: return plan
        val at = plan.handledAt ?: return plan
        // A one-time alarm has had its ring, also when a flight brings the same date again.
        val secondMorning = !plan.once && triggerOn(date) >= at + RingPlan.NEW_MORNING
        val outdated = now < at - RingPlan.CLOCK_CORRECTION || secondMorning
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
        pause: Pause?,
    ): RingPlan {
        val quiet = pause.takeUnless { alarm.isOnce }
        val before = old?.let { plan ->
            withValidMark(plan, now) { AlarmCalculator.occurrence(alarm, it, place, zone, fallback).trigger }
        }?.withoutQuietDays(alarm, quiet)
        // Its new time has just passed without a ring, so it comes at the moment that was planned.
        val known = (planned + listOfNotNull(old?.silenced)).distinctBy { it.date }
        val overtaken = known.filter {
            it.date != before?.handledDate && it.trigger > now && it.trigger <= now + RingPlan.KEEP_AHEAD &&
                alarm.ringsOn(it.date) && quiet?.contains(it.date) != true &&
                AlarmCalculator.occurrence(alarm, it.date, place, zone, fallback).trigger <= now
        }
        val silenced = known.filter { it.trigger > now && (it.date == alarm.skipDate || quiet?.contains(it.date) == true) }.minByOrNull { it.trigger }
        fun upcoming(count: Int) = AlarmCalculator.upcoming(alarm, now, place, zone, fallback, count, before?.handledDate, quiet)
            .map { PlannedRing(it.date, it.trigger) }
        var upcoming = upcoming(RingPlan.RINGS_KEPT)
        // A phone that stays locked repeats these rings every week. If a pause comes in between, the rings after it
        // must hold every weekday on their own.
        val beforePause = upcoming.count { quiet != null && it.date < quiet.from }
        if (beforePause in 1..<upcoming.size) upcoming = upcoming(beforePause + RingPlan.RINGS_KEPT)
        val rings = (overtaken + upcoming).sortedBy { it.trigger }.ifEmpty { listOfNotNull(onceDueNow(alarm, before, zone, now)) }
        val fresh = RingPlan(
            alarm.id, rings, alarm.soundUri, alarm.vibrate, alarm.snoozeMinutes, alarm.fadeSeconds,
            check = if (alarm.wakeCheck) WakeCheck.READY else WakeCheck.OFF, loud = loud,
            once = alarm.isOnce, pause = quiet, silenced = silenced,
        )
        return merge(before, fresh, now)
    }

    /**
     * A one-time alarm has no later ring to fall back on. So it still rings when its minute began while it was being saved,
     * or when a new time zone has just moved the clock past it.
     */
    private fun onceDueNow(alarm: Alarm, old: RingPlan?, zone: ZoneId, now: Instant): PlannedRing? {
        val trigger = AlarmEdits.onceTrigger(alarm, zone) ?: return null
        val date = alarm.onceDate?.takeIf { alarm.ringsOn(it) && it != old?.handledDate } ?: return null
        return PlannedRing(date, trigger).takeIf { due(trigger, now) == Due.RING }
    }

    /**
     * The moment of a one-time ring that was still ahead in [planned], but that a new time zone has moved into the past,
     * and that is not in the [new] plan. It will not ring, so the person must be told. Null when there is no such ring.
     */
    fun overtaken(planned: List<PlannedRing>, alarm: Alarm, new: RingPlan, zone: ZoneId, now: Instant): Instant? {
        val trigger = AlarmEdits.onceTrigger(alarm, zone) ?: return null
        val waiting = planned.any { alarm.ringsOn(it.date) && it.date != new.handledDate && it.trigger > now }
        return trigger.takeIf { waiting && new.rings.isEmpty() }
    }
    /** A ring of the old plan that is due right now is kept, but not on a day that has become quiet. */
    private fun RingPlan.withoutQuietDays(alarm: Alarm, pause: Pause?): RingPlan =
        copy(rings = rings.filter { it.date != alarm.skipDate && (pause == null || it.date !in pause) })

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

    /**
     * The next check for all [rings] together. Rings that follow each other closely share the check of the first one,
     * and an alarm in the evening does not take the check away from the one in the morning.
     */
    fun nextEveningCheck(rings: List<Instant>, now: Instant): Instant? {
        val sorted = rings.sorted()
        return sorted.filterIndexed { index, ring -> index == 0 || Duration.between(sorted[index - 1], ring) >= SAME_MORNING }
            .firstNotNullOfOrNull { eveningCheck(it, now) }
    }

    private val EVENING_CHECK_BEFORE: Duration = Duration.ofHours(9)
    private val SAME_MORNING: Duration = Duration.ofHours(3)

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
