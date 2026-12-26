package app.sunalarm.alarm

import android.content.Context
import app.sunalarm.R
import app.sunalarm.data.SettingsStore
import app.sunalarm.data.valueOrNull
import app.sunalarm.domain.Alarm
import java.time.Instant
import java.time.ZoneId

/**
 * The words above the time while alarms ring. Labels are private words, so they are not copied to the plan that is readable
 * before the first unlock. After a restart the alarm rings without its label until the phone is unlocked.
 */
object RingTitle {
    fun text(context: Context, ids: List<Int>, at: Instant): String {
        val alarms = SettingsStore(context).load().valueOrNull()?.alarms.orEmpty()
        return labels(alarms, ids) ?: context.getString(
            if (isGreeting(alarms, ids, at.atZone(ZoneId.systemDefault()).hour)) R.string.ringing_title else R.string.ringing_title_plain,
        )
    }

    fun labels(alarms: List<Alarm>, ids: List<Int>): String? =
        ids.mapNotNull { id -> alarms.firstOrNull { it.id == id }?.label }.distinct().joinToString(" · ").ifEmpty { null }

    /** "Good morning" suits every sunrise alarm, but a fixed-time alarm only in the morning. */
    fun isGreeting(alarms: List<Alarm>, ids: List<Int>, hour: Int): Boolean =
        hour in 4..11 || ids.any { id -> alarms.none { it.id == id && it.fixedTime != null } }
}
