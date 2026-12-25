package app.sunalarm.health

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import app.sunalarm.R
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.Notifications
import app.sunalarm.data.SettingsStore
import app.sunalarm.data.valueOrNull

/** Runs some hours before the alarm and tells the person about problems while there is still time to fix them. */
class EveningCheck(private val context: Context) {
    fun run() {
        val settings = SettingsStore(context).load().valueOrNull() ?: return
        val nextRing = AlarmScheduler(context).nextRing()
        if (!settings.eveningCheck || nextRing == null) return
        val problems = HealthCheck(context).serious(settings).map { "${context.getString(it.title)}: ${it.detail}" } +
            listOfNotNull(battery())
        if (problems.isNotEmpty()) Notifications.showEvening(context, nextRing, problems.joinToString("\n"))
    }

    private fun battery(): String? {
        val state = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = state.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val percent = level * 100 / state.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val plugged = state.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return if (level >= 0 && percent <= LOW_BATTERY && !plugged) context.getString(R.string.evening_battery, percent) else null
    }

    private companion object {
        const val LOW_BATTERY = 20
    }
}
