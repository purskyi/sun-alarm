package app.sunalarm.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Duration

/** What this phone does to alarms. It holds no times, because times of a sunrise alarm can hint at the location. */
data class PhoneLog(
    /** How many seconds late the last alarms came, the newest at the end. */
    val delays: List<Long> = emptyList(),
    /** The system version for which the person has last seen the steps, to notice an update. */
    val build: String? = null,
) {
    val lateCount: Int get() = delays.count(::isLate)

    fun withDelay(delay: Duration): PhoneLog = copy(delays = (delays + delay.seconds.coerceIn(0, LONGEST)).takeLast(KEPT))

    companion object {
        const val KEPT = 7
        const val LONGEST = 7 * 86_400L

        /** The second system alarm comes after one minute, so this also catches a first one that got lost. */
        fun isLate(seconds: Long): Boolean = seconds >= 60
    }
}

object PhoneLogCodec {
    fun encode(log: PhoneLog): String =
        JSONObject().put("v", 1).put("late", JSONArray(log.delays)).putOpt("build", log.build).toString()

    fun decode(text: String): PhoneLog {
        val json = JSONObject(text)
        val late = json.optJSONArray("late") ?: JSONArray()
        return PhoneLog(
            (0 until late.length()).map { late.optLong(it, -1) }.filter { it in 0..PhoneLog.LONGEST }.takeLast(PhoneLog.KEPT),
            json.optString("build").ifEmpty { null },
        )
    }
}

/** Device-protected, because an alarm can ring before the first unlock. A damaged file simply starts again. */
class PhoneLogStore(context: Context) {
    // No reserve: that storage is kept for alarms.
    private val file = TextFile(File(context.createDeviceProtectedStorageContext().filesDir, "phone_log.json"), reserve = null)

    fun load(): PhoneLog = runCatching { file.read()?.let(PhoneLogCodec::decode) }.getOrNull() ?: PhoneLog()

    fun addDelay(delay: Duration) = change { it.withDelay(delay) }

    fun saveBuild(build: String) = change { it.copy(build = build) }

    fun delete() = synchronized(CHANGING) { file.delete() }

    private fun change(edit: (PhoneLog) -> PhoneLog) = synchronized(CHANGING) { file.write(PhoneLogCodec.encode(edit(load()))) }

    private companion object {
        val CHANGING = Any()
    }
}
