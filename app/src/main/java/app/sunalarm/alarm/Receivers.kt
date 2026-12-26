package app.sunalarm.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.sunalarm.R
import app.sunalarm.data.PlanStore
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.Promise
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
                scheduler.onFired(id, plannedRing(intent), promise(intent)) { RingService.start(context, it) }
            }
            ACTION_GUARD -> if (RingService.isRinging) {
                scheduler.keepGuard(true)
            } else {
                scheduler.continueInterrupted { RingService.start(context, it, RingService.ACTION_CONTINUE) }
            }
            ACTION_ASK -> validAlarmId(intent)?.let(scheduler::askIfAwake)
            ACTION_AWAKE -> validAlarmId(intent)?.let(scheduler::confirmAwake)
            ACTION_EVENING -> EveningCheck(context).run()
            ACTION_EARLY -> validAlarmId(intent)?.let(scheduler::showEarlyNotice)
            ACTION_SKIP -> withDay(intent, EarlyNotices(context)::skip)
            ACTION_UNDO_SKIP -> withDay(intent, EarlyNotices(context)::undo)
        }
    }

    private fun withDay(intent: Intent, action: (Int, LocalDate) -> Unit) {
        val id = validAlarmId(intent) ?: return
        action(id, day(intent) ?: return)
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

        /** One hour before a ring, if the person wants the "Already up?" notice. */
        const val ACTION_EARLY = "app.sunalarm.action.EARLY"
        const val ACTION_SKIP = "app.sunalarm.action.SKIP"
        const val ACTION_UNDO_SKIP = "app.sunalarm.action.UNDO_SKIP"
        const val EXTRA_ID = "alarm_id"
        private const val EXTRA_AT = "ring_at"
        private const val EXTRA_DAY = "ring_day"
        private const val EXTRA_PROMISED_AT = "promised_at"
        private const val EXTRA_PROMISED_ELAPSED = "promised_elapsed"
        private const val EXTRA_PROMISED_BOOT = "promised_boot"

        fun fireIntent(context: Context, id: Int, planned: PlannedRing?, promise: Promise? = null): Intent =
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_FIRE).putExtra(EXTRA_ID, id).carry(planned, promise)

        /** Adds what the system alarm was set for, so that it is known even if the stored plan is old. */
        fun Intent.carry(planned: PlannedRing?, promise: Promise?): Intent = apply {
            if (planned != null) {
                putExtra(EXTRA_AT, planned.trigger.toEpochMilli())
                putExtra(EXTRA_DAY, planned.date.toEpochDay())
            }
            if (promise != null) {
                putExtra(EXTRA_PROMISED_AT, promise.at.toEpochMilli())
                putExtra(EXTRA_PROMISED_ELAPSED, promise.elapsedMs)
                putExtra(EXTRA_PROMISED_BOOT, promise.bootCount)
            }
        }

        /** Null when the system alarm carries no promise, for example because its time had already passed when it was set. */
        fun promise(intent: Intent): Promise? = runCatching {
            if (!intent.hasExtra(EXTRA_PROMISED_AT) || !intent.hasExtra(EXTRA_PROMISED_ELAPSED)) return@runCatching null
            Promise(
                Instant.ofEpochMilli(intent.getLongExtra(EXTRA_PROMISED_AT, 0)),
                intent.getLongExtra(EXTRA_PROMISED_ELAPSED, 0), intent.getIntExtra(EXTRA_PROMISED_BOOT, -1),
            )
        }.getOrNull()

        /** An answer that belongs to the ring of one day. */
        fun dayIntent(context: Context, action: String, id: Int, date: LocalDate): Intent =
            Intent(context, AlarmReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id).putExtra(EXTRA_DAY, date.toEpochDay())

        private fun day(intent: Intent): LocalDate? =
            runCatching { LocalDate.ofEpochDay(intent.getLongExtra(EXTRA_DAY, Long.MIN_VALUE)) }.getOrNull()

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
            PlanRules.Due.MISSED -> Notifications.showMissed(context, id, ring.startedAt, R.string.missed_cut_off)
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
