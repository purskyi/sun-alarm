package app.sunalarm.clock

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import app.sunalarm.R
import app.sunalarm.alarm.AlarmPlayer
import app.sunalarm.alarm.Notifications
import app.sunalarm.alarm.RingService
import app.sunalarm.domain.Countdown
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

/**
 * Rings when the timer ends. An alarm always comes first: this service stops when [RingService] starts, with its sound,
 * screen and notification. The end of the timer stays saved, and [TimerControl.refresh] rings again after the alarm.
 */
class TimerService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var player: AlarmPlayer? = null
    private var vibrating = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var endedAt: Instant? = null
    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        runCatching {
            when (intent?.action) {
                ACTION_RING -> ring()
                ACTION_STOP -> TimerControl(this).stop()
                ACTION_PLUS -> TimerControl(this).plusMinute()
                ACTION_CHECK -> if (endedAt == null) closeScreen()
            }
            // At once, so that nothing opens the screen again after Stop.
            if (intent?.action in ENDING && phase() != Countdown.Phase.ENDED) finish()
        }
        // With the number of this start, so that a start that is still on its way is not thrown away.
        if (endedAt == null) stopSelf(startId)
        return START_REDELIVER_INTENT
    }

    private fun phase() = TimerStore(this).load()?.phase(momentNow(this))

    /** Can be called again while it rings. Then it only brings the notification back. */
    private fun ring() {
        val countdown = TimerStore(this).load()
        val now = momentNow(this)
        val ended = countdown?.phase(now) == Countdown.Phase.ENDED
        val end = countdown?.let { now.plus(it.leftMs(now)).wall } ?: now.wall
        // Android expects this after every start in the foreground, also when the timer was stopped in the meantime.
        val wasForeground = inForeground
        if (ended && endedAt == null && !RingService.isRinging) runCatching { Notifications.makeRoomForTimer(this) }
        goForeground(endedAt ?: end)
        if (countdown == null || !ended || RingService.isRinging) {
            TimerNotifications.cancelBackup(this)
            finish()
            return
        }
        if (endedAt != null) {
            // Android can mute a sound that began without the foreground, so it begins again.
            if (!wasForeground && inForeground) {
                releaseSound()
                startSound()
            }
            return
        }
        endedAt = end
        mutableRinging.value = end
        val left = Countdown.RING_LIMIT_MS + countdown.leftMs(now)
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sunalarm:timer")
            .apply { acquire(left + 60_000) }
        main.postDelayed({ runCatching { TimerControl(this).refresh() } }, left + 500)
        startSound()
    }

    private fun goForeground(end: Instant) {
        try {
            val notification = TimerNotifications.ringing(this, end)
            val id = TimerNotifications.ID_RINGING
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            } else {
                startForeground(id, notification)
            }
            inForeground = true
            TimerNotifications.cancelBackup(this)
        } catch (_: Exception) {
            // The backup stays, and the system alarm of the next minute tries again.
            inForeground = false
            if (!RingService.isRinging) TimerNotifications.showBackup(this)
        }
    }

    private fun startSound() {
        player = AlarmPlayer(this, listOf(sound(), Notifications.bundledSound(this)), FADE_MS, onAudioDoubtful = { }).also { it.start() }
        vibrating = true
        vibrateAgain()
    }

    private fun sound() = Notifications.rawSound(this, R.raw.timer)

    /** One short pattern at a time, for the same reason as in [RingService]. */
    private fun vibrateAgain() {
        if (!vibrating) return
        runCatching {
            getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(
                VibrationEffect.createWaveform(VIBRATION, -1), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
            )
        }
        main.postDelayed(::vibrateAgain, VIBRATION_TOKEN, VIBRATION.sum())
    }

    private fun releaseSound() {
        player?.release()
        player = null
        vibrating = false
        main.removeCallbacksAndMessages(VIBRATION_TOKEN)
        // During an alarm the running vibration may be the one of the alarm.
        if (!RingService.isRinging) runCatching { getSystemService(VibratorManager::class.java).defaultVibrator.cancel() }
    }

    private fun finish(alarmFollows: Boolean = false) {
        if (endedAt != null) releaseSound()
        endedAt = null
        mutableRinging.value = null
        inForeground = false
        main.removeCallbacksAndMessages(null)
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        // An alarm closes the screen itself, see showAlarmInstead.
        if (!alarmFollows) closeScreen()
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (!alarmFollows) runCatching { Notifications.timerEnded(this) }
    }

    private fun closeScreen() = sendBroadcast(Intent(ACTION_ENDED).setPackage(packageName))

    override fun onDestroy() {
        running = null
        runCatching { finish() }
        super.onDestroy()
    }

    companion object {
        const val ACTION_RING = "app.sunalarm.timer.RING"
        const val ACTION_STOP = "app.sunalarm.timer.RING_STOP"

        /** Ends the ringing after the timer was changed or stopped somewhere else. */
        const val ACTION_SILENCE = "app.sunalarm.timer.RING_SILENCE"
        const val ACTION_PLUS = "app.sunalarm.timer.RING_PLUS"

        /** The screen of the timer asks if it is still needed. */
        const val ACTION_CHECK = "app.sunalarm.timer.CHECK"

        /** Sent only inside this app, so that the screen of the timer closes. */
        const val ACTION_ENDED = "app.sunalarm.timer.ENDED"

        /** What the screen of the alarm needs to know, when an alarm is the reason. */
        const val EXTRA_ALARM = "alarm"
        private val ENDING = setOf(ACTION_STOP, ACTION_PLUS, ACTION_SILENCE)
        private const val FADE_MS = 3_000L
        private val VIBRATION = longArrayOf(0, 300, 200, 300, 1_200)
        private val VIBRATION_TOKEN = Any()

        @SuppressLint("StaticFieldLeak") // Cleared in onDestroy.
        private var running: TimerService? = null

        private val mutableRinging = MutableStateFlow<Instant?>(null)

        /** The moment the timer ended, while it rings. */
        val ringing: StateFlow<Instant?> = mutableRinging.asStateFlow()

        /** False while Android refuses the foreground. Then the sound may be muted. */
        @Volatile
        var inForeground = false
            private set

        fun intent(context: Context, action: String): Intent = Intent(context, TimerService::class.java).setAction(action)

        fun ring(context: Context) {
            try {
                context.startForegroundService(intent(context, ACTION_RING))
            } catch (_: Exception) {
                if (!RingService.isRinging) TimerNotifications.showBackup(context)
            }
        }

        /** Called on the main thread before an alarm shows its notification. A start that is still on its way ends by itself. */
        fun giveWay() {
            val service = running ?: return
            service.finish(alarmFollows = true)
            service.stopSelf(service.lastStart)
        }

        /**
         * The screen of the timer has turned the phone on, and then Android shows an alarm only as a small notification.
         * So that screen opens the one of the alarm in its place. Nothing happens when it is not open.
         */
        fun showAlarmInstead(context: Context, alarm: Intent) =
            context.sendBroadcast(Intent(ACTION_ENDED).setPackage(context.packageName).putExtra(EXTRA_ALARM, alarm.extras))

        /** Does nothing when it is not ringing. */
        fun silence(context: Context) {
            TimerNotifications.cancelBackup(context)
            if (ringing.value != null) runCatching { context.startService(intent(context, ACTION_SILENCE)) }
        }
    }
}
