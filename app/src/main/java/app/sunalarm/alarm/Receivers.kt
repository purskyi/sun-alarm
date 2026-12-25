package app.sunalarm.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.sunalarm.data.PlanStore
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.health.EveningCheck
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Receives the system alarms of this app. The system holds a wake lock until onReceive returns. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val scheduler = AlarmScheduler(context)
        when (intent.action) {
            ACTION_FIRE, ACTION_FIRE_AGAIN -> validAlarmId(intent)?.let { id ->
                scheduler.onFired(id, plannedRing(intent)) { RingService.start(context, it) }
            }
            ACTION_GUARD -> if (RingService.isRinging) {
                scheduler.keepGuard(true)
            } else {
                scheduler.continueInterrupted { RingService.start(context, it, RingService.ACTION_CONTINUE) }
            }
            ACTION_ASK -> validAlarmId(intent)?.let(scheduler::askIfAwake)
            ACTION_AWAKE -> validAlarmId(intent)?.let(scheduler::confirmAwake)
            ACTION_EVENING -> EveningCheck(context).run()
        }
    }

    companion object {
        const val ACTION_FIRE = "app.sunalarm.action.FIRE"

        /** One minute after every ring, in case the first system alarm did not get through. */
        const val ACTION_FIRE_AGAIN = "app.sunalarm.action.FIRE_AGAIN"

        /** Every minute while an alarm rings, in case the phone kills the app. */
        const val ACTION_GUARD = "app.sunalarm.action.GUARD"
        const val ACTION_ASK = "app.sunalarm.action.ASK"
        const val ACTION_AWAKE = "app.sunalarm.action.AWAKE"
        const val ACTION_EVENING = "app.sunalarm.action.EVENING"
        const val EXTRA_ID = "alarm_id"
        private const val EXTRA_AT = "ring_at"
        private const val EXTRA_DAY = "ring_day"

        fun fireIntent(context: Context, id: Int, planned: PlannedRing?): Intent =
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_FIRE).putExtra(EXTRA_ID, id).apply {
                if (planned != null) {
                    putExtra(EXTRA_AT, planned.trigger.toEpochMilli())
                    putExtra(EXTRA_DAY, planned.date.toEpochDay())
                }
            }

        /** The ring that a system alarm was set for. Null when it is missing or makes no sense. */
        fun plannedRing(intent: Intent): PlannedRing? = runCatching {
            val at = Instant.ofEpochMilli(intent.getLongExtra(EXTRA_AT, -1))
            val date = LocalDate.ofEpochDay(intent.getLongExtra(EXTRA_DAY, Long.MIN_VALUE))
            // An early alarm can ring before midnight, so the two days may differ, but never by much.
            val distance = ChronoUnit.DAYS.between(date, at.atZone(ZoneId.systemDefault()).toLocalDate())
            PlannedRing(date, at).takeIf { distance in -2..2 }
        }.getOrNull()
    }
}
/** Reads the alarm id and rejects anything that this app would never send. */
internal fun validAlarmId(intent: Intent): Int? = runCatching { intent.getIntExtra(AlarmReceiver.EXTRA_ID, -1) }
    .getOrNull()?.takeIf { it in 1..Alarm.MAX_ID || it == RingPlan.TEST_ID }

/** Sets the alarms again after a reboot, an app update, or a clock or time zone change. */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        if (intent.action in RESTARTS && !RingService.isRinging) resumeInterruptedRing(context)
        val scheduler = AlarmScheduler(context)
        // The guard follows the clock, so a clock change must not move it away.
        if (RingService.isRinging) scheduler.keepGuard(true)
        scheduler.rescheduleAll()
    }

    private fun resumeInterruptedRing(context: Context) {
        val store = PlanStore(context)
        val ring = store.loadActive() ?: return
        AlarmVolume.restore(context, ring.volumeBefore)
        store.saveActive(null)
        val id = ring.alarmIds.firstOrNull() ?: return
        when (PlanRules.due(ring.startedAt, Instant.now())) {
            PlanRules.Due.RING -> AlarmScheduler(context).resume(id)
            PlanRules.Due.MISSED -> Notifications.showMissed(context, id, ring.startedAt)
            // The clock moved backwards during the restart, so the age is unknown. Ringing is the safe choice.
            PlanRules.Due.NOT_YET -> AlarmScheduler(context).resume(id)
        }
    }

    private companion object {
        val RESTARTS = setOf(
            Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
        )
        val ACTIONS = RESTARTS + setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)
    }
}
