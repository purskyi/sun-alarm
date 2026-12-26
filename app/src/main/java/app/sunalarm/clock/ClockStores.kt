package app.sunalarm.clock

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import app.sunalarm.domain.Countdown
import app.sunalarm.domain.Moment
import app.sunalarm.domain.Stopwatch
import app.sunalarm.location.Cities
import app.sunalarm.location.City
import java.time.Instant

// The clock, timer and stopwatch keep their own files. They never touch the files of the alarms or the storage reserve
// that is kept for them. SharedPreferences hold a new value in memory even when the phone is too full to save it.

fun momentNow(context: Context): Moment = Moment(
    Instant.now(), SystemClock.elapsedRealtime(), Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1),
)

private fun SharedPreferences.moment(key: String): Moment? {
    if (!contains("${key}Wall")) return null
    return Moment(Instant.ofEpochMilli(getLong("${key}Wall", 0)), getLong("${key}Elapsed", 0), getInt("${key}Boot", -1))
}

private fun SharedPreferences.Editor.putMoment(key: String, moment: Moment): SharedPreferences.Editor =
    putLong("${key}Wall", moment.wall.toEpochMilli()).putLong("${key}Elapsed", moment.elapsedMs).putInt("${key}Boot", moment.boot)

/** Device-protected, so that a timer also rings after a restart and before the first unlock. It says nothing about the person. */
class TimerStore(context: Context) {
    private val file = context.createDeviceProtectedStorageContext().getSharedPreferences("timer", Context.MODE_PRIVATE)

    fun load(): Countdown? = runCatching {
        val total = file.getLong("total", 0)
        val left = file.getLong("left", 0)
        if (total !in 1..Countdown.LONGEST_MS || left !in 0..total) null else Countdown(total, file.moment("end"), left)
    }.getOrNull()

    /** [typed] stays as the suggestion for the next timer. */
    fun save(countdown: Countdown?, typed: Long) {
        // Nothing to write: spares the disk at every start of the app.
        if (countdown == null && !file.contains("total") && typed == lastTyped) return
        val edit = file.edit().clear().putLong("typed", typed)
        if (countdown != null) {
            edit.putLong("total", countdown.totalMs).putLong("left", countdown.pausedMs)
            countdown.end?.let { edit.putMoment("end", it) }
        }
        edit.commit()
    }

    val lastTyped: Long
        get() = runCatching { file.getLong("typed", DEFAULT_MS) }.getOrDefault(DEFAULT_MS).coerceIn(1_000, Countdown.LONGEST_MS)

    fun delete() {
        file.edit().clear().commit()
    }

    private companion object {
        const val DEFAULT_MS = 5 * Countdown.MINUTE_MS
    }
}

/** The stopwatch and the chosen cities. Credential-protected, because only the open app needs them. */
class ClockStore(context: Context) {
    private val file = context.getSharedPreferences("clock", Context.MODE_PRIVATE)

    fun loadStopwatch(): Stopwatch = runCatching {
        val laps = file.getString("laps", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }.filter { it >= 0 }
        Stopwatch(file.getLong("before", 0).coerceAtLeast(0), file.moment("since"), laps.take(Stopwatch.MAX_LAPS).sorted())
    }.getOrDefault(Stopwatch())

    fun saveStopwatch(watch: Stopwatch) {
        val edit = file.edit().putLong("before", watch.beforeMs).putString("laps", watch.laps.joinToString(","))
        listOf("sinceWall", "sinceElapsed", "sinceBoot").forEach(edit::remove)
        watch.since?.let { edit.putMoment("since", it) }
        edit.apply()
    }

    fun loadCities(): List<City> = runCatching {
        val byLabel = Cities.all.associateBy { it.label }
        file.getString("cities", "").orEmpty().lines().mapNotNull(byLabel::get).distinct().take(MAX_CITIES)
    }.getOrDefault(emptyList())

    fun saveCities(cities: List<City>) = file.edit().putString("cities", cities.joinToString("\n") { it.label }).apply()

    fun delete() {
        file.edit().clear().commit()
    }

    companion object {
        const val MAX_CITIES = 30
    }
}
