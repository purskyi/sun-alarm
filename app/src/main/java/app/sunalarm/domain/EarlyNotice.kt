package app.sunalarm.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/**
 * "Already up?": a silent notice before the alarm, for people who wake up early. It turns off one ring and nothing else.
 * Pure rules without Android classes.
 */
object EarlyNotice {
    val BEFORE: Duration = Duration.ofHours(1)

    /** System alarms can arrive a moment before the wall clock shows the exact time. */
    private val TOLERANCE: Duration = Duration.ofMinutes(1)

    /** When the notice of this ring is due. Null when that moment has passed: no notice appears out of nowhere. */
    fun dueAt(trigger: Instant, now: Instant): Instant? = trigger.minus(BEFORE).takeIf { it > now }

    /** True during the hour before the ring. */
    fun isOpen(trigger: Instant, now: Instant): Boolean = trigger > now && trigger <= now + BEFORE + TOLERANCE

    /** The next ring of this alarm, if the person may turn it off now. */
    fun ring(plan: RingPlan, now: Instant): PlannedRing? = plan.next?.takeIf { plan.alarmId != RingPlan.TEST_ID && isOpen(it.trigger, now) }

    /**
     * Whether a tap on "Turn off this ring" still counts. The notice carries the day of its ring. A tap that comes too late,
     * twice, or after the clock was changed must never reach another morning.
     */
    fun mayTurnOff(plan: RingPlan?, date: LocalDate, now: Instant): Boolean = plan != null && ring(plan, now)?.date == date
}
