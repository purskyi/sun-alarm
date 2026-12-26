package app.sunalarm.clock

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.sunalarm.alarm.RingService
import app.sunalarm.domain.Countdown
import app.sunalarm.domain.Moment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The one timer of the app. It has its own system alarms, file, notifications and service, all apart from the alarms.
 * Its system alarms are not alarm clocks for Android, so they never show up as the next alarm of the phone.
 */
class TimerControl(context: Context) {
    private val context = context.applicationContext
    private val store = TimerStore(this.context)
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    val lastTyped: Long get() = store.lastTyped

    fun start(totalMs: Long) = synchronized(LOCK) {
        apply(Countdown.start(totalMs, now()), typed = totalMs)
        TimerService.silence(context)
    }

    fun pause() = edit { it.pause(now()) }

    fun resume() = edit { it.resume(now()) }

    fun plusMinute() = edit { it.plusMinute(now()) }

    fun stop() = synchronized(LOCK) {
        apply(null)
        TimerService.silence(context)
    }

    fun deleteEverything() = synchronized(LOCK) {
        stop()
        store.delete()
    }

    private fun edit(change: (Countdown) -> Countdown) = synchronized(LOCK) {
        store.load()?.let { apply(change(it)) }
        TimerService.silence(context)
    }

    /**
     * Brings everything back in step: after a restart, an update or a clock change, when the app opens, and when a
     * system alarm fires. Safe to call at any time.
     */
    fun refresh() = synchronized(LOCK) {
        val now = now()
        val countdown = store.load()
        val phase = countdown?.phase(now)
        if (RingService.isRinging && (phase == Countdown.Phase.ENDED || phase == Countdown.Phase.MISSED)) {
            // The alarm comes first. RingService calls this again at its end, and so does the system alarm in a minute.
            mutableState.value = countdown
            set(ACTION_AGAIN, now.plus(Countdown.MINUTE_MS))
            TimerNotifications.cancelRunning(context)
            return@synchronized
        }
        when (phase) {
            null -> apply(null)
            Countdown.Phase.PAUSED, Countdown.Phase.RUNNING -> apply(countdown.rebased(now))
            Countdown.Phase.ENDED -> {
                mutableState.value = countdown
                // Comes back in a minute, so the ringing goes on if the phone kills the app.
                set(ACTION_AGAIN, now.plus(Countdown.MINUTE_MS))
                TimerNotifications.cancelRunning(context)
                if (TimerService.ringing.value == null || !TimerService.inForeground) TimerService.ring(context)
            }
            Countdown.Phase.MISSED -> missed(countdown)
        }
    }

    /** Nobody stopped the timer, or the phone was off when it ended. */
    private fun missed(countdown: Countdown) {
        val now = now()
        TimerNotifications.showMissed(context, now.plus(countdown.leftMs(now)).wall)
        stop()
    }

    private fun apply(countdown: Countdown?, typed: Long = store.lastTyped) {
        store.save(countdown, typed)
        mutableState.value = countdown
        set(ACTION_END, countdown?.end)
        // A second system alarm one minute later, in case the first one gets lost.
        set(ACTION_AGAIN, countdown?.end?.plus(Countdown.MINUTE_MS))
        if (countdown == null) TimerNotifications.cancelRunning(context) else TimerNotifications.showRunning(context, countdown, now())
    }

    private fun now(): Moment = momentNow(context)

    @SuppressLint("MissingPermission") // USE_EXACT_ALARM is granted at install and cannot be switched off.
    private fun set(action: String, at: Moment?) {
        val flag = if (at == null) PendingIntent.FLAG_NO_CREATE else PendingIntent.FLAG_UPDATE_CURRENT
        val pending = PendingIntent.getBroadcast(context, 0, TimerReceiver.intent(context, action), flag or PendingIntent.FLAG_IMMUTABLE)
            ?: return
        if (at == null) {
            alarmManager.cancel(pending)
            pending.cancel()
        } else {
            // Counted from the start of the phone, so changing the clock does not move it.
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at.elapsedMs, pending)
        }
    }

    companion object {
        const val ACTION_END = "app.sunalarm.timer.END"
        const val ACTION_AGAIN = "app.sunalarm.timer.AGAIN"
        private val LOCK = Any()
        private val mutableState = MutableStateFlow<Countdown?>(null)

        /** Filled by the first [refresh]. */
        val state: StateFlow<Countdown?> = mutableState.asStateFlow()
    }
}

/** Not exported. A mistake here must not take the process with it, because an alarm could be ringing in it. */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching {
            val control = TimerControl(context)
            when (intent.action) {
                TimerControl.ACTION_END, TimerControl.ACTION_AGAIN, in SYSTEM -> control.refresh()
                ACTION_PAUSE -> control.pause()
                ACTION_RESUME -> control.resume()
                ACTION_STOP -> control.stop()
            }
        }
    }

    companion object {
        const val ACTION_PAUSE = "app.sunalarm.timer.PAUSE"
        const val ACTION_RESUME = "app.sunalarm.timer.RESUME"
        const val ACTION_STOP = "app.sunalarm.timer.STOP"
        private val SYSTEM = setOf(
            Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
        )

        fun intent(context: Context, action: String): Intent = Intent(context, TimerReceiver::class.java).setAction(action)
    }
}
