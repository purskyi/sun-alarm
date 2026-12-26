package app.sunalarm.clock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.sunalarm.MainActivity
import app.sunalarm.R
import app.sunalarm.alarm.Notifications
import app.sunalarm.alarm.RingService
import app.sunalarm.domain.Countdown
import app.sunalarm.domain.Moment
import app.sunalarm.ui.formatDuration
import app.sunalarm.ui.formatTime
import app.sunalarm.ui.locale
import java.time.Instant
import java.time.ZoneId

object TimerNotifications {
    const val CHANNEL_ENDED = "timer_ended"
    const val CHANNEL_RUNNING = "timer_running"
    const val ID_RINGING = 30_100
    const val ID_RUNNING = 30_101
    private const val ID_MISSED = 30_102
    private const val ID_BACKUP = 30_103

    /** The timer has ended, but an alarm rings and comes first. */
    const val ID_WAITING = 30_104

    fun createChannels(context: Context) {
        val ended = NotificationChannel(CHANNEL_ENDED, context.getString(R.string.channel_timer_ended), NotificationManager.IMPORTANCE_HIGH)
            .apply {
                // The service plays the sound.
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        val running =
            NotificationChannel(CHANNEL_RUNNING, context.getString(R.string.channel_timer_running), NotificationManager.IMPORTANCE_LOW)
        manager(context).createNotificationChannels(listOf(ended, running))
    }

    /** [quiet] is for the time while an alarm rings: no pop-up and no screen in front of the alarm. */
    fun ringing(context: Context, endedAt: Instant, quiet: Boolean): Notification {
        val screen = PendingIntent.getActivity(
            context, 30, TimerActivity.intent(context, endedAt), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = Notification.Builder(context, if (quiet) CHANNEL_RUNNING else CHANNEL_ENDED)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.timer_ended))
            .setContentText(formatTime(context, endedAt, ZoneId.systemDefault()))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setShowWhen(false)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setDeleteIntent(service(context, TimerService.ACTION_RING))
            .addAction(action(context.getString(R.string.plus_minute), service(context, TimerService.ACTION_PLUS)))
            .addAction(action(context.getString(R.string.stop), service(context, TimerService.ACTION_STOP)))
        if (!quiet) builder.setContentIntent(screen).setFullScreenIntent(screen, true)
        return builder.build()
    }

    fun showRunning(context: Context, countdown: Countdown, now: Moment) {
        val end = countdown.end
        val left = formatDuration(locale(context), countdown.leftMs(now))
        val builder = Notification.Builder(context, CHANNEL_RUNNING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.timer))
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
        if (end != null) {
            // Android itself counts down, so the app does not have to wake up for it.
            builder.setContentText(context.getString(R.string.timer_until, formatTime(context, end.wall, ZoneId.systemDefault())))
                .setWhen(end.wall.toEpochMilli()).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
                .addAction(action(context.getString(R.string.pause), broadcast(context, TimerReceiver.ACTION_PAUSE)))
        } else {
            builder.setContentText(context.getString(R.string.timer_paused, left)).setShowWhen(false)
                .addAction(action(context.getString(R.string.resume), broadcast(context, TimerReceiver.ACTION_RESUME)))
        }
        builder.addAction(action(context.getString(R.string.stop), broadcast(context, TimerReceiver.ACTION_STOP)))
        notify(context, ID_RUNNING, builder.build())
    }

    fun cancelRunning(context: Context) = manager(context).cancel(ID_RUNNING)

    fun cancelBackup(context: Context) = manager(context).cancel(ID_BACKUP)

    /** Without a pop-up while an alarm rings. */
    fun showMissed(context: Context, endedAt: Instant) {
        val time = formatTime(context, endedAt, ZoneId.systemDefault())
        notify(
            context, ID_MISSED,
            Notification.Builder(context, if (RingService.isRinging) CHANNEL_RUNNING else CHANNEL_ENDED)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.timer_ended))
                .setContentText(context.getString(R.string.timer_missed, time))
                .setAutoCancel(true)
                .setContentIntent(openApp(context))
                .build(),
        )
    }

    /** When Android refuses the service, the system itself plays a sound until the person reacts. */
    fun showBackup(context: Context) {
        val notification = Notification.Builder(context, Notifications.CHANNEL_BACKUP)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.timer_ended))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setTimeoutAfter(Countdown.RING_LIMIT_MS)
            .setContentIntent(openApp(context))
            .build()
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        notify(context, ID_BACKUP, notification)
    }

    private fun action(label: String, intent: PendingIntent) = Notification.Action.Builder(null, label, intent).build()

    private fun service(context: Context, action: String): PendingIntent =
        PendingIntent.getService(context, 0, TimerService.intent(context, action), PendingIntent.FLAG_IMMUTABLE)

    private fun broadcast(context: Context, action: String): PendingIntent =
        PendingIntent.getBroadcast(context, 0, TimerReceiver.intent(context, action), PendingIntent.FLAG_IMMUTABLE)

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun notify(context: Context, id: Int, notification: Notification) {
        // Without the notification permission this does nothing.
        runCatching { manager(context).notify(id, notification) }
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
