package app.sunalarm.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.service.notification.StatusBarNotification
import app.sunalarm.MainActivity
import app.sunalarm.R
import app.sunalarm.ui.formatTime
import java.time.Instant
import java.time.ZoneId

object Notifications {
    const val CHANNEL_RINGING = "ringing"
    const val CHANNEL_MISSED = "missed"
    private const val CHANNEL_BACKUP = "backup"
    const val CHANNEL_QUESTION = "question"
    const val CHANNEL_EVENING = "evening"
    const val ID_RINGING = 1
    private const val ID_BACKUP = 2
    private const val ID_EVENING = 3
    private const val ID_MISSED_BASE = 100
    private const val ID_QUESTION_BASE = 20_000

    fun bundledSound(context: Context): Uri = Uri.Builder().scheme("android.resource")
        .authority(context.packageName).appendPath(R.raw.sunrise.toString()).build()

    fun createChannels(context: Context) {
        val ringing = NotificationChannel(
            CHANNEL_RINGING, context.getString(R.string.channel_ringing), NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            // The service plays the sound, with a fade-in and fallbacks that a channel cannot offer.
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val backup = NotificationChannel(
            CHANNEL_BACKUP, context.getString(R.string.channel_backup), NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            setSound(
                bundledSound(context),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
            )
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val missed = NotificationChannel(
            CHANNEL_MISSED, context.getString(R.string.channel_missed), NotificationManager.IMPORTANCE_HIGH,
        )
        val question = NotificationChannel(
            CHANNEL_QUESTION, context.getString(R.string.awake_question), NotificationManager.IMPORTANCE_HIGH,
        ).apply { lockscreenVisibility = Notification.VISIBILITY_PUBLIC }
        val evening = NotificationChannel(
            CHANNEL_EVENING, context.getString(R.string.evening_check), NotificationManager.IMPORTANCE_DEFAULT,
        )
        manager(context).createNotificationChannels(listOf(ringing, backup, missed, question, evening))
    }

    fun ringing(context: Context, startedAt: Instant, snoozeMinutes: Int, fadeSeconds: Int): Notification {
        val fullScreen = PendingIntent.getActivity(
            context, 1, RingingActivity.intent(context, startedAt, snoozeMinutes, fadeSeconds),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, CHANNEL_RINGING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.ringing_title))
            .setContentText(formatTime(context, startedAt, ZoneId.systemDefault()))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setShowWhen(false)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(fullScreen)
            .setFullScreenIntent(fullScreen, true)
            // Android 14 and later let people swipe this away. Bring it back while the alarm still rings.
            .setDeleteIntent(command(context, RingService.ACTION_SHOW))
            .addAction(
                action(context, context.getString(R.string.snooze_for, snoozeMinutes), RingService.ACTION_SNOOZE),
            )
            .addAction(action(context, context.getString(R.string.dismiss), RingService.ACTION_DISMISS))
            .build()
    }

    /** Last resort when Android refuses the foreground service: the system itself plays the alarm sound. */
    fun showBackup(context: Context) {
        val notification = Notification.Builder(context, CHANNEL_BACKUP)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.ringing_title))
            .setContentText(context.getString(R.string.backup_text))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setTimeoutAfter(RingService.RING_LIMIT_MS)
            .setContentIntent(openApp(context))
            .build()
        // Repeats the sound until the person reacts.
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        notify(context, ID_BACKUP, notification)
    }

    fun cancelBackup(context: Context) = manager(context).cancel(ID_BACKUP)

    /**
     * Android 16 groups the notifications of an app by itself, and a grouped one does not open the full screen.
     * So everything older goes before an alarm rings. Returns what the person should still see afterwards.
     */
    fun makeRoomForRinging(context: Context): List<StatusBarNotification> {
        val older = manager(context).activeNotifications.filter { it.id != ID_RINGING && it.id != ID_BACKUP }
        older.forEach { manager(context).cancel(it.id) }
        return older.filter { it.notification.channelId == CHANNEL_MISSED || it.notification.channelId == CHANNEL_QUESTION }
    }

    /** Shows again what [makeRoomForRinging] returned. A question only if [waiting] is the alarm it belongs to. */
    fun bringBack(context: Context, older: List<StatusBarNotification>, waiting: Int?) = older
        .filter { it.notification.channelId == CHANNEL_MISSED || it.id - ID_QUESTION_BASE == waiting }
        .forEach { notify(context, it.id, it.notification) }

    fun showMissed(context: Context, alarmId: Int, at: Instant) {
        val notification = Notification.Builder(context, CHANNEL_MISSED)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.missed_title))
            .setContentText(
                context.getString(R.string.missed_text, formatTime(context, at, ZoneId.systemDefault())),
            )
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        notify(context, ID_MISSED_BASE + alarmId, notification)
    }

    /**
     * "Are you awake?" On the lock screen only Snooze and Dismiss may work without an unlock, so the answer asks for one.
     * Unlocking the phone is also a better sign of being awake. A tap on the text opens the app, which asks again.
     */
    fun showQuestion(context: Context, alarmId: Int, ringsAgainAt: Instant) {
        val answer = PendingIntent.getBroadcast(
            context, alarmId,
            Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_AWAKE).putExtra(AlarmReceiver.EXTRA_ID, alarmId),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val time = formatTime(context, ringsAgainAt, ZoneId.systemDefault())
        val notification = Notification.Builder(context, CHANNEL_QUESTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.awake_question))
            .setContentText(context.getString(R.string.awake_text, time))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openApp(context))
            .addAction(
                Notification.Action.Builder(null, context.getString(R.string.awake_yes), answer).setAuthenticationRequired(true).build(),
            )
            .build()
        notify(context, ID_QUESTION_BASE + alarmId, notification)
    }

    fun cancelQuestion(context: Context, alarmId: Int) = manager(context).cancel(ID_QUESTION_BASE + alarmId)

    fun showEvening(context: Context, nextRing: Instant, problems: String) {
        val time = formatTime(context, nextRing, ZoneId.systemDefault())
        val notification = Notification.Builder(context, CHANNEL_EVENING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.evening_title, time))
            .setContentText(problems)
            .setStyle(Notification.BigTextStyle().bigText(problems))
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        notify(context, ID_EVENING, notification)
    }

    fun cancelAll(context: Context) = manager(context).cancelAll()

    private fun action(context: Context, label: String, action: String) =
        Notification.Action.Builder(null, label, command(context, action)).build()

    private fun command(context: Context, action: String): PendingIntent = PendingIntent.getService(
        context, 0, RingService.intent(context, action), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun notify(context: Context, id: Int, notification: Notification) {
        // Without the notification permission this does nothing. It never throws into the alarm path.
        runCatching { manager(context).notify(id, notification) }
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
