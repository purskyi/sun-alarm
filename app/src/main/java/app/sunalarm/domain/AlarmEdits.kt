package app.sunalarm.domain

import app.sunalarm.domain.AlarmCalculator.at
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * What is stored when a person changes an alarm. A one-time alarm is never rewritten after its ring. Whether it is still on
 * follows from its date, so nothing has to be saved while it rings, and a clock that was wrong for a while cannot lose it.
 */
object AlarmEdits {
    /** The next date on which [time] is still ahead. */
    fun nextDate(time: LocalTime, now: Instant, zone: ZoneId): LocalDate {
        val today = now.atZone(zone).toLocalDate()
        return if (today.at(time, zone) > now) today else today.plusDays(1)
    }

    /** False for an alarm that is switched off, and for a one-time alarm whose only ring has passed or is skipped. */
    fun isOn(alarm: Alarm, now: Instant, zone: ZoneId): Boolean =
        alarm.enabled && (!alarm.isOnce || alarm.skipDate != alarm.onceDate && onceTrigger(alarm, zone)?.let { it > now } == true)

    /** The moment of a one-time alarm. Null for every other alarm. */
    fun onceTrigger(alarm: Alarm, zone: ZoneId): Instant? {
        val time = alarm.fixedTime ?: return null
        return alarm.onceDate?.takeIf { alarm.isOnce }?.at(time, zone)
    }

    /** Gives a one-time alarm the date of its next ring, and removes what the chosen kind of alarm does not use. */
    fun prepared(alarm: Alarm, now: Instant, zone: ZoneId): Alarm {
        val time = alarm.fixedTime
        return alarm.copy(
            notBefore = alarm.notBefore.takeIf { time == null },
            notAfter = alarm.notAfter.takeIf { time == null },
            onceDate = if (time != null && alarm.isOnce) nextDate(time, now, zone) else null,
            skipDate = alarm.skipDate.takeIf { !alarm.isOnce },
            label = alarm.label?.let(Alarm::cleanLabel),
        )
    }

    fun switched(alarm: Alarm, on: Boolean, now: Instant, zone: ZoneId): Alarm = prepared(alarm.copy(enabled = on), now, zone)
}
