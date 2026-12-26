package app.sunalarm.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.sunalarm.R
import app.sunalarm.data.AppSettings
import app.sunalarm.data.SettingsStore
import app.sunalarm.data.withSkip
import app.sunalarm.domain.EarlyNotice
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.ui.formatDayAndTime
import app.sunalarm.ui.formatTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * "Already up?" one hour before an alarm. The button skips one ring, the same way as "Skip or pause" in the app.
 * The skip is saved with the alarm first and only then confirmed, so it survives a restart and nothing is promised too early.
 */
class EarlyNotices(private val context: Context) {
    /** Shows the notice if its ring is still ahead and near. */
    fun show(plan: RingPlan) {
        val ring = EarlyNotice.ring(plan, Instant.now())
        if (ring == null) cancelQuestion(plan.alarmId) else ask(plan.alarmId, ring)
    }

    /**
     * After every recalculation: a notice that is on the screen gets the new time, or goes away with its ring.
     * No new notice appears here, so one that the person has swiped away stays away.
     */
    fun refresh(plan: RingPlan, settings: AppSettings) {
        val id = plan.alarmId
        if (settings.alarms.firstOrNull { it.id == id }?.skipDate == null) Notifications.cancel(context, ID_SKIPPED + id)
        if (settings.earlyNotice && Notifications.isShown(context, ID_QUESTION + id)) show(plan) else cancelQuestion(id)
    }

    fun cancel(id: Int) {
        cancelQuestion(id)
        Notifications.cancel(context, ID_SKIPPED + id)
    }

    /** The person is up. Everything is checked again, because the notice may be old. */
    fun skip(id: Int, date: LocalDate) {
        val scheduler = AlarmScheduler(context)
        val plan = scheduler.planFor(id)
        val ring = plan.next
        if (ring == null || !EarlyNotice.mayTurnOff(plan, date, Instant.now())) {
            show(plan)
            return
        }
        if (save(id) { date }) {
            scheduler.rescheduleAll()
            mutableAnswers.value++
        }
        val now = scheduler.planFor(id)
        // Says "skipped" only when the plan agrees. Otherwise the alarm still rings, and the notice stays.
        if (now.next?.date == date) show(now) else confirm(id, ring, scheduler.nextRing())
    }

    /** Takes the skip back. The alarm rings today after all. */
    fun undo(id: Int, date: LocalDate) {
        if (!save(id) { old -> old.takeIf { it != date } }) return
        Notifications.cancel(context, ID_SKIPPED + id)
        val scheduler = AlarmScheduler(context)
        scheduler.rescheduleAll()
        mutableAnswers.value++
        show(scheduler.planFor(id))
    }

    private fun save(id: Int, change: (LocalDate?) -> LocalDate?): Boolean {
        val saved = runCatching {
            SettingsStore(context).edit { settings ->
                settings.alarms.firstOrNull { it.id == id }?.let { settings.withSkip(id, change(it.skipDate)) }
            }
        }.getOrNull()
        return saved != null
    }

    private fun ask(id: Int, ring: PlannedRing) = notify(
        ID_QUESTION + id, ring,
        context.getString(R.string.early_title),
        context.getString(R.string.early_text, formatTime(context, ring.trigger, ZoneId.systemDefault())),
        R.string.early_skip, answer(id, ring.date, AlarmReceiver.ACTION_SKIP),
    )

    private fun confirm(id: Int, ring: PlannedRing, next: Instant?) {
        val zone = ZoneId.systemDefault()
        cancelQuestion(id)
        notify(
            ID_SKIPPED + id, ring,
            context.getString(R.string.early_skipped, formatTime(context, ring.trigger, zone)),
            if (next == null) context.getString(R.string.no_alarm_on) else context.getString(R.string.next_alarm, formatDayAndTime(context, next, zone)),
            R.string.undo, answer(id, ring.date, AlarmReceiver.ACTION_UNDO_SKIP),
        )
    }

    private fun notify(noticeId: Int, ring: PlannedRing, title: String, text: String, button: Int, answer: PendingIntent) {
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            // Neither button means anything once the ring has come.
            .setTimeoutAfter(Duration.between(Instant.now(), ring.trigger).toMillis().coerceAtLeast(1))
            .setContentIntent(Notifications.openApp(context))
            // A sleepy tap on the lock screen must not silence the morning.
            .addAction(Notification.Action.Builder(null, context.getString(button), answer).setAuthenticationRequired(true).build())
            .build()
        Notifications.notify(context, noticeId, notification)
    }

    /** The day belongs to the answer, so an old notice can never skip another morning. */
    private fun answer(id: Int, date: LocalDate, action: String): PendingIntent = PendingIntent.getBroadcast(
        context, id, AlarmReceiver.dayIntent(context, action, id, date), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelQuestion(id: Int) = Notifications.cancel(context, ID_QUESTION + id)

    companion object {
        const val CHANNEL = "early"
        const val ID_QUESTION = 40_000
        const val ID_SKIPPED = 60_000

        private val mutableAnswers = MutableStateFlow(0)

        /** Goes up when a button has changed the plan, so an open screen can show it. Never before the new plan is saved. */
        val answers: StateFlow<Int> = mutableAnswers.asStateFlow()

        /** Low importance: no sound, no vibration, and the screen stays dark. */
        fun channel(context: Context) =
            NotificationChannel(CHANNEL, context.getString(R.string.early_notice), NotificationManager.IMPORTANCE_LOW)
                .apply { lockscreenVisibility = Notification.VISIBILITY_PUBLIC }
    }
}
