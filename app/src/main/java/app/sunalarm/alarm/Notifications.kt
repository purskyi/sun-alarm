package app.sunalarm.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import app.sunalarm.MainActivity
import app.sunalarm.R
import app.sunalarm.domain.Alarm
import app.sunalarm.ui.formatTime
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

object Notifications {
    const val CHANNEL_RINGING = "ringing"
    const val CHANNEL_MISSED = "missed"
    /** Android never changes the sound of a channel, so another sound needs another name here and the old one in [OLD_CHANNELS]. */
    const val CHANNEL_BACKUP = "backup_2"
    private val OLD_CHANNELS = listOf("backup")
    const val CHANNEL_QUESTION = "question"
    const val CHANNEL_EVENING = "evening"
    const val ID_RINGING = 1
    private const val ID_BACKUP = 2
    private const val ID_EVENING = 3
    private const val ID_MISSED_BASE = 100
    private const val ID_QUESTION_BASE = 20_000

    /** What still matters after an alarm has rung. The others are either old by then or shown anew. */
    private val KEPT = setOf(CHANNEL_MISSED, CHANNEL_QUESTION, EarlyNotices.CHANNEL)
    private val waiting = LinkedHashMap<Int, Notification>()
    private val asideForTimer = LinkedHashMap<Int, Notification>()
    private var alarmRings = false

    fun bundledSound(context: Context): Uri = rawSound(context, R.raw.sunrise)

    /** The chosen sound first. Whatever fails, the next one plays, and the short chimes are always among them. */
    fun alarmSounds(context: Context, chosen: String?): List<Uri> {
        val music = rawSound(context, R.raw.ranz_des_vaches_rossini)
        val chimes = bundledSound(context)
        return when (chosen) {
            null -> listOf(music, chimes)
            Alarm.CHIMES -> listOf(chimes, music)
            else -> listOf(Uri.parse(chosen), music, chimes)
        }
    }

    fun rawSound(context: Context, id: Int): Uri = Uri.Builder().scheme("android.resource")
        .authority(context.packageName).appendPath(id.toString()).build()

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
                // By name, because Android keeps this address and the numbers inside the app change with every version.
                Uri.parse("android.resource://${context.packageName}/raw/${context.resources.getResourceEntryName(R.raw.sunrise)}"),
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
        OLD_CHANNELS.forEach(manager(context)::deleteNotificationChannel)
        manager(context).createNotificationChannels(listOf(ringing, backup, missed, question, evening, EarlyNotices.channel(context)))
    }

    fun ringing(context: Context, startedAt: Instant, snoozeMinutes: Int, fadeSeconds: Int, title: String): Notification {
        val fullScreen = PendingIntent.getActivity(
            context, 1, RingingActivity.intent(context, startedAt, snoozeMinutes, fadeSeconds, title),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, CHANNEL_RINGING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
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
     * So everything older goes before an alarm rings, and nothing new appears beside it until [ringingEnded].
     */
    fun makeRoomForRinging(context: Context) = synchronized(waiting) {
        alarmRings = true
        // An alarm that takes over from the timer. They are never shown in between, not even for a moment.
        waiting.putAll(asideForTimer)
        asideForTimer.clear()
        manager(context).activeNotifications.filter { it.id != ID_RINGING && it.id != ID_BACKUP }.forEach {
            if (it.notification.channelId in KEPT) waiting[it.id] = it.notification
            manager(context).cancel(it.id)
        }
    }

    /** Shows what had to wait. Returns false when no alarm was ringing. */
    fun ringingEnded(context: Context): Boolean = synchronized(waiting) {
        val ended = alarmRings
        alarmRings = false
        waiting.forEach { (id, notification) -> notify(context, id, notification) }
        waiting.clear()
        ended
    }

    /** The same for the screen of a timer that ends. Only what is there already goes, and new notices are shown at once. */
    fun makeRoomForTimer(context: Context) = synchronized(waiting) {
        manager(context).activeNotifications.filter { it.notification.channelId in KEPT || it.id == ID_EVENING }.forEach {
            if (it.notification.channelId in KEPT) asideForTimer[it.id] = it.notification
            manager(context).cancel(it.id)
        }
    }

    /** Not called when an alarm takes over. Then they wait for its end. */
    fun timerEnded(context: Context) = synchronized(waiting) {
        val aside = asideForTimer.toMap()
        asideForTimer.clear()
        aside.forEach { (id, notification) -> notify(context, id, notification) }
    }

    fun cancel(context: Context, id: Int) = synchronized(waiting) {
        waiting.remove(id)
        asideForTimer.remove(id)
        manager(context).cancel(id)
    }

    /** True also for one that waits for the end of an alarm. */
    fun isShown(context: Context, id: Int): Boolean = synchronized(waiting) {
        id in waiting || id in asideForTimer || runCatching { manager(context).activeNotifications.any { it.id == id } }.getOrDefault(false)
    }

    /** [reason] is a text with the time in it: did it ring in vain, was it cut off, or did it not ring at all? */
    fun showMissed(context: Context, alarmId: Int, at: Instant, reason: Int) {
        val text = context.getString(reason, formatTime(context, at, ZoneId.systemDefault()))
        val notification = Notification.Builder(context, CHANNEL_MISSED)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.missed_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        notify(context, ID_MISSED_BASE + alarmId, notification)
    }

    /** The alarm rings, but the phone delivered it late. Takes the place of a missed-alarm notification for the same alarm. */
    fun showLate(context: Context, alarmId: Int, planned: Instant, delay: Duration) {
        val time = formatTime(context, planned, ZoneId.systemDefault())
        val text = context.getString(R.string.late_text, time, delay.toMinutes().toInt())
        val notification = Notification.Builder(context, CHANNEL_MISSED)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.late_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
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

    fun cancelQuestion(context: Context, alarmId: Int) = cancel(context, ID_QUESTION_BASE + alarmId)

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

    fun cancelAll(context: Context) = synchronized(waiting) {
        waiting.clear()
        asideForTimer.clear()
        manager(context).cancelAll()
    }

    private fun action(context: Context, label: String, action: String) =
        Notification.Action.Builder(null, label, command(context, action)).build()

    private fun command(context: Context, action: String): PendingIntent = PendingIntent.getService(
        context, 0, RingService.intent(context, action), PendingIntent.FLAG_IMMUTABLE,
    )

    internal fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    internal fun notify(context: Context, id: Int, notification: Notification) = synchronized(waiting) {
        // A newer one takes the place of the one that was put aside.
        asideForTimer.remove(id)
        // Without the notification permission this does nothing. It never throws into the alarm path.
        if (alarmRings && id != ID_BACKUP) waiting[id] = notification else runCatching { manager(context).notify(id, notification) }
        Unit
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
