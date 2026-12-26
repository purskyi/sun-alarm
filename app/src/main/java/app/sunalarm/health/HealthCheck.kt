package app.sunalarm.health

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.annotation.RequiresApi
import app.sunalarm.R
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.Notifications
import app.sunalarm.data.AppSettings
import app.sunalarm.data.PhoneLog
import app.sunalarm.data.PhoneLogStore
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmEdits
import app.sunalarm.ui.formatDayAndTime
import java.time.Instant
import java.time.ZoneId

/** What the Fix button does. */
sealed interface Fix {
    data class Open(val intent: Intent) : Fix
    data object AskNotifications : Fix
    data object RaiseVolume : Fix
    data object ChoosePlace : Fix
    data object Reschedule : Fix
    data object PhoneSteps : Fix
}

data class HealthItem(val title: Int, val ok: Boolean, val detail: String, /** Null when there is no button that could help. */ val fix: Fix?)

class HealthCheck(private val context: Context) {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)

    fun run(settings: AppSettings): List<HealthItem> = listOfNotNull(
        notificationItem(), fullScreenItem(), exactAlarmItem(), volumeItem(), doNotDisturbItem(),
        batteryItem(), backgroundItem(), unusedItem(), storageItem(), placeItem(settings), nextAlarmItem(settings), lastAlarmItem(),
    )

    /** Only the problems that can really silence or stop an alarm. Battery optimization alone does not stop setAlarmClock. */
    fun serious(settings: AppSettings): List<HealthItem> = run(settings).filter {
        !it.ok && (it.title in SERIOUS || it.title == R.string.health_next && alarmsOn(settings).isNotEmpty())
    }

    private fun alarmsOn(settings: AppSettings): List<Alarm> {
        val upcoming = AlarmScheduler(context).upcoming()
        return settings.alarms.filter { AlarmEdits.isOn(it, Instant.now(), ZoneId.systemDefault()) || it.enabled && it.id in upcoming.rings }
    }

    private fun notificationItem(): HealthItem {
        val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val channel = notifications.getNotificationChannel(Notifications.CHANNEL_RINGING)
        val channelOn = channel == null || channel.importance >= NotificationManager.IMPORTANCE_HIGH
        val ok = granted && notifications.areNotificationsEnabled() && channelOn
        val fix = if (granted) Fix.Open(notificationSettings()) else Fix.AskNotifications
        return item(R.string.health_notifications, ok, R.string.health_notifications_ok, R.string.health_notifications_bad, fix)
    }

    private fun fullScreenItem(): HealthItem? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return item(
            R.string.health_full_screen, notifications.canUseFullScreenIntent(),
            R.string.health_full_screen_ok, R.string.health_full_screen_bad, Fix.Open(fullScreenSettings()),
        )
    }

    private fun exactAlarmItem(): HealthItem = item(
        R.string.health_exact, context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
        R.string.health_exact_ok, R.string.health_exact_bad, Fix.Open(appDetails()),
    )

    private fun volumeItem(): HealthItem {
        val volume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val percent = volume * 100 / audio.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
        val detail = if (volume > 0) {
            context.getString(R.string.health_volume_ok, percent)
        } else {
            context.getString(R.string.health_volume_bad)
        }
        return HealthItem(R.string.health_volume, volume > 0, detail, Fix.RaiseVolume)
    }

    private fun doNotDisturbItem(): HealthItem = item(
        R.string.health_dnd, !alarmsBlockedByDoNotDisturb(), R.string.health_dnd_ok, R.string.health_dnd_bad,
        Fix.Open(Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)),
    )

    private fun alarmsBlockedByDoNotDisturb(): Boolean = when (notifications.currentInterruptionFilter) {
        NotificationManager.INTERRUPTION_FILTER_NONE -> true
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> runCatching {
            notifications.consolidatedNotificationPolicy.priorityCategories and
                NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS == 0
        }.getOrDefault(false)
        else -> false
    }

    private fun batteryItem(): HealthItem = item(
        R.string.health_battery,
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
        R.string.health_battery_ok, R.string.health_battery_bad,
        Fix.Open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)),
    )

    private fun backgroundItem(): HealthItem = item(
        R.string.health_background,
        !context.getSystemService(ActivityManager::class.java).isBackgroundRestricted,
        R.string.health_background_ok, R.string.health_background_bad, Fix.Open(appDetails()),
    )

    /** Android 12 and later stop apps that nobody has used for months. Daily users are safe, so this is never serious. */
    private fun unusedItem(): HealthItem = item(
        R.string.health_unused, context.packageManager.isAutoRevokeWhitelisted,
        R.string.health_unused_ok, R.string.health_unused_bad, Fix.Open(PhoneMaker.appInfo(context.packageName)),
    )

    private fun storageItem(): HealthItem = item(
        R.string.health_storage, context.filesDir.usableSpace > ENOUGH_STORAGE,
        R.string.health_storage_ok, R.string.health_storage_bad, Fix.Open(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)),
    )

    private fun placeItem(settings: AppSettings): HealthItem = item(
        R.string.health_place, settings.place != null, R.string.health_place_ok, R.string.health_place_bad,
        Fix.ChoosePlace,
    )

    private fun nextAlarmItem(settings: AppSettings): HealthItem {
        val scheduler = AlarmScheduler(context)
        val enabled = alarmsOn(settings)
        val next = scheduler.nextRing()
        val ok = enabled.isNotEmpty() && next != null && enabled.all { scheduler.isArmed(it.id) }
        val detail = when {
            enabled.isEmpty() -> context.getString(R.string.health_next_none)
            ok -> formatDayAndTime(context, next, ZoneId.systemDefault())
            else -> context.getString(R.string.health_next_bad)
        }
        return HealthItem(R.string.health_next, ok, detail, Fix.Reschedule.takeIf { enabled.isNotEmpty() })
    }

    /** The battery rules of a phone maker cannot be read, but what they do to an alarm can be measured. */
    private fun lastAlarmItem(): HealthItem? {
        val log = PhoneLogStore(context).load()
        val last = log.delays.lastOrNull() ?: return null
        val ok = !PhoneLog.isLate(last)
        val minutes = (last / 60).toInt()
        val detail = when {
            ok -> context.getString(R.string.health_last_ok)
            log.delays.size == 1 -> context.getString(R.string.health_last_bad, minutes)
            else -> context.getString(R.string.health_last_bad_count, minutes, log.delays.size, log.lateCount)
        }
        return HealthItem(R.string.health_last, ok, detail, Fix.PhoneSteps)
    }

    private fun item(title: Int, ok: Boolean, good: Int, bad: Int, fix: Fix) =
        HealthItem(title, ok, context.getString(if (ok) good else bad), fix)

    private fun notificationSettings() = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun fullScreenSettings() =
        Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.fromParts("package", context.packageName, null))

    private fun appDetails() = PhoneMaker.appInfo(context.packageName)

    private companion object {
        const val ENOUGH_STORAGE = 10_000_000L
        val SERIOUS = setOf(
            R.string.health_notifications, R.string.health_full_screen, R.string.health_exact, R.string.health_volume,
            R.string.health_dnd, R.string.health_background, R.string.health_storage,
        )
    }
}
