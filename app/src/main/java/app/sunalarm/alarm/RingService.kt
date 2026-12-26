package app.sunalarm.alarm

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import app.sunalarm.R
import app.sunalarm.clock.TimerControl
import app.sunalarm.clock.TimerService
import app.sunalarm.data.ActiveRing
import app.sunalarm.data.PlanStore
import app.sunalarm.domain.RingPlan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Duration
import java.time.Instant

/**
 * Rings in the foreground. It becomes a foreground service first and only then touches audio,
 * because Android 17 silently mutes background sound without one.
 */
class RingService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val store by lazy { PlanStore(this) }
    private val ringingIds = LinkedHashSet<Int>()
    private var plan: RingPlan? = null
    private var startedAt: Instant = Instant.EPOCH
    private var player: AlarmPlayer? = null
    private var vibrating = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var volumeBefore: Int? = null
    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        val id = intent?.let(::validAlarmId)
        when (intent?.action) {
            ACTION_RING -> if (id != null) ring(id, continued = flags and START_FLAG_REDELIVERY != 0)
            ACTION_CONTINUE -> if (id != null) ring(id, continued = true)
            ACTION_SNOOZE -> if (ringingIds.isNotEmpty()) snooze()
            ACTION_DISMISS -> if (ringingIds.isNotEmpty()) dismissed()
            ACTION_REMOVE -> if (ringingIds.remove(id)) if (ringingIds.isEmpty()) finish() else keepOthers()
            ACTION_SHOW -> if (ringingIds.isNotEmpty()) showAgain()
            ACTION_CHECK -> if (ringingIds.isEmpty()) closeScreen()
        }
        if (ringingIds.isEmpty()) stop()
        // After a kill for memory, Android starts the service again with the same alarm.
        return START_REDELIVER_INTENT
    }

    /** [continued] is true when this ring was cut off and starts again, so its ten minutes are not counted anew. */
    private fun ring(id: Int, continued: Boolean) {
        val first = ringingIds.isEmpty()
        val current = AlarmScheduler(this).planFor(id)
        if (first) {
            val interrupted = if (continued) store.loadActive()?.takeIf { id in it.alarmIds } else null
            startedAt = interrupted?.startedAt ?: Instant.now()
            volumeBefore = interrupted?.volumeBefore
            plan = current
        } else if (!continued) {
            startedAt = Instant.now()
        }
        // The second alarm joins the sound of the first one, but it may be the only one that vibrates.
        if (!first && current.vibrate) vibrate()
        ringingIds += id

        if (first) {
            runCatching { TimerService.giveWay() }
            runCatching { Notifications.makeRoomForRinging(this) }
        }
        try {
            goForeground()
        } catch (_: Exception) {
            // Android refused the service. Let the system play the alarm sound from a notification.
            Notifications.showBackup(this)
        }

        val left = RING_LIMIT_MS - Duration.between(startedAt, Instant.now()).toMillis().coerceAtLeast(0)
        if (left <= 0) {
            // Cut off, and too much time has passed to go on.
            missed(R.string.missed_cut_off)
            return
        }
        if (first) startSound(current)
        main.removeCallbacksAndMessages(TIMEOUT)
        main.postDelayed({ missed(R.string.missed_unanswered) }, TIMEOUT, left)
        val ring = ActiveRing(ringingIds.toList(), startedAt, plan?.snoozeMinutes ?: 10, plan?.fadeSeconds ?: 60, volumeBefore)
        runCatching { store.saveActive(ring) }
        runCatching { AlarmScheduler(this).keepGuard(true) }
        mutableRing.value = ring
        if (first) runCatching { TimerService.showAlarmInstead(this, screen()) }
    }

    private fun goForeground() {
        val notification = notification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                Notifications.ID_RINGING, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED,
            )
        } else {
            startForeground(Notifications.ID_RINGING, notification)
        }
    }

    private fun notification() =
        Notifications.ringing(
            this, startedAt, plan?.snoozeMinutes ?: 10, plan?.fadeSeconds ?: 60, RingTitle.text(this, ringingIds.toList(), startedAt),
        )

    private fun screen() = RingingActivity.intent(
        this, startedAt, plan?.snoozeMinutes ?: 10, plan?.fadeSeconds ?: 60, RingTitle.text(this, ringingIds.toList(), startedAt),
    )

    private fun showAgain() {
        getSystemService(NotificationManager::class.java).notify(Notifications.ID_RINGING, notification())
    }

    private fun startSound(plan: RingPlan) {
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sunalarm:ring")
            .apply { acquire(RING_LIMIT_MS + 60_000) }
        if (plan.vibrate) vibrate()
        if (plan.loud && volumeBefore == null) volumeBefore = AlarmVolume.raise(this)
        val sounds = Notifications.alarmSounds(this, plan.soundUri)
        player = AlarmPlayer(this, sounds, plan.fadeSeconds * 1_000L, onAudioDoubtful = ::vibrate).also { it.start() }
    }

    private fun vibrate() {
        if (vibrating) return
        vibrating = true
        vibrateAgain()
    }

    /**
     * Starts a short pattern every few seconds. One endless pattern would be simpler, but Android ends it for good
     * when the power key is pressed or a call comes in.
     */
    private fun vibrateAgain() {
        runCatching {
            getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(
                VibrationEffect.createWaveform(VIBRATION, -1),
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
            )
        }
        main.postDelayed(::vibrateAgain, VIBRATION.sum())
    }

    private fun snooze() {
        val current = plan ?: return
        // Every alarm that rings now, so that each one keeps its question "Are you awake?",
        // and switching one of them off during the snooze does not silence the others.
        ringingIds.forEach { AlarmScheduler(this).snooze(it, current.snoozeMinutes) }
        finish()
    }

    /** One of several alarms was deleted or switched off. Snooze now belongs to one that is left. */
    private fun keepOthers() {
        val current = AlarmScheduler(this).planFor(ringingIds.first())
        plan = current
        val ring = ActiveRing(ringingIds.toList(), startedAt, current.snoozeMinutes, current.fadeSeconds, volumeBefore)
        runCatching { store.saveActive(ring) }
        mutableRing.value = ring
        showAgain()
    }

    private fun dismissed() {
        val ids = ringingIds.toList()
        finish()
        runCatching { AlarmScheduler(this).startWakeCheck(ids) }
    }

    private fun missed(reason: Int) {
        plan?.let { Notifications.showMissed(this, it.alarmId, startedAt, reason) }
        finish()
    }

    private fun finish() {
        release()
        ringingIds.clear()
        plan = null
        AlarmVolume.restore(this, volumeBefore)
        volumeBefore = null
        runCatching { store.saveActive(null) }
        runCatching { AlarmScheduler(this).keepGuard(false) }
        mutableRing.value = null
        closeScreen()
        stopForeground(STOP_FOREGROUND_REMOVE)
        Notifications.cancelBackup(this)
        makeWayForOthers()
        stop()
    }

    /** What had to wait for the alarm: other notifications, and a timer that runs or has ended in the meantime. */
    private fun makeWayForOthers() {
        runCatching { if (Notifications.ringingEnded(this)) TimerControl(this).refresh() }
    }

    /** Does nothing when another alarm has been started in the meantime. A plain stopSelf() would cut that one off. */
    private fun stop() = stopSelf(lastStart)

    private fun closeScreen() = sendBroadcast(Intent(ACTION_ENDED).setPackage(packageName))

    private fun release() {
        main.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        runCatching { getSystemService(VibratorManager::class.java).defaultVibrator.cancel() }
        vibrating = false
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    override fun onDestroy() {
        release()
        mutableRing.value = null
        makeWayForOthers()
        super.onDestroy()
    }

    companion object {
        const val RING_LIMIT_MS = 10 * 60_000L
        const val ACTION_RING = "app.sunalarm.action.RING"
        const val ACTION_SNOOZE = "app.sunalarm.action.SNOOZE"
        const val ACTION_DISMISS = "app.sunalarm.action.DISMISS"
        const val ACTION_REMOVE = "app.sunalarm.action.REMOVE"
        const val ACTION_SHOW = "app.sunalarm.action.SHOW"

        /** Continues a ring that was cut off. */
        const val ACTION_CONTINUE = "app.sunalarm.action.CONTINUE"

        /** The ringing screen asks if it is still needed. */
        const val ACTION_CHECK = "app.sunalarm.action.CHECK"

        /** Sent only inside this app when ringing stops, so the ringing screen can close. */
        const val ACTION_ENDED = "app.sunalarm.action.ENDED"
        private val TIMEOUT = Any()
        private val VIBRATION = longArrayOf(0, 600, 900, 600, 900)

        private val mutableRing = MutableStateFlow<ActiveRing?>(null)
        val ring: StateFlow<ActiveRing?> = mutableRing.asStateFlow()
        val isRinging: Boolean get() = mutableRing.value != null

        fun intent(context: Context, action: String): Intent =
            Intent(context, RingService::class.java).setAction(action)

        fun start(context: Context, alarmId: Int, action: String = ACTION_RING) {
            try {
                context.startForegroundService(
                    intent(context, action).putExtra(AlarmReceiver.EXTRA_ID, alarmId),
                )
            } catch (_: Exception) {
                Notifications.showBackup(context)
            }
        }

        /** Stops the ring when its alarm is deleted or switched off. Does nothing if it is not ringing. */
        fun remove(context: Context, alarmId: Int) {
            if (ring.value?.alarmIds?.contains(alarmId) != true) return
            context.startService(intent(context, ACTION_REMOVE).putExtra(AlarmReceiver.EXTRA_ID, alarmId))
        }

        fun dismiss(context: Context) {
            if (isRinging) context.startService(intent(context, ACTION_DISMISS))
        }
    }
}
