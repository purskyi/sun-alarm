package app.sunalarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.Notifications
import app.sunalarm.alarm.RingService
import app.sunalarm.clock.ClockStore
import app.sunalarm.clock.TimerControl
import app.sunalarm.data.AppSettings
import app.sunalarm.data.PlanStore
import app.sunalarm.data.SettingsStore
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.Place
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.ui.SpecialDayStore
import org.junit.Assert.assertTrue
import org.junit.rules.ExternalResource
import java.time.Instant
import java.time.ZoneId

val app: Context get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

val audio: AudioManager get() = app.getSystemService(AudioManager::class.java)

/** Runs a command with the rights of `adb shell` and returns what it prints. */
fun shell(command: String): String {
    val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
    return ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes().decodeToString() }
}

fun waitUntil(what: String, seconds: Int = 15, condition: () -> Boolean) {
    val end = SystemClock.elapsedRealtime() + seconds * 1_000L
    while (SystemClock.elapsedRealtime() < end) {
        if (condition()) return
        SystemClock.sleep(100)
    }
    assertTrue("Timed out: $what", condition())
}

/** True while this app, or any other, plays something as an alarm. Nothing else does on a test device. */
fun alarmSoundPlaying(): Boolean =
    audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }

/** True while the phone vibrates for this app. The report looks different from version to version. */
fun vibrating(): Boolean = section(shell("dumpsys vibrator_manager"), Regex("m?CurrentVibration:")).contains(app.packageName)

/** The part of a system report from [title] to the next title or empty line. Titles end with a colon or start with "m". */
private fun section(dump: String, title: Regex): String {
    val lines = dump.lines()
    val start = lines.indexOfFirst { title.matchesAt(it.trim(), 0) }
    check(start >= 0) { "This Android version has no $title in its report" }
    return (listOf(lines[start]) + lines.drop(start + 1).takeWhile { it.isNotBlank() && !Regex("\\s*m?(Next|CurrentExternal|Previous|Recent)\\w*.*").matches(it) })
        .joinToString("\n")
}

/** The latest vibrations this app has asked for, including requests that Android refused. Each line has its time. */
fun vibrationRequests(): Set<String> = shell("dumpsys vibrator_manager").lines().filter { it.contains(app.packageName) }.toSet()
/** Some phones allow volume zero for alarms. On the others total silence has the same effect. */
fun silenceAlarmStream() {
    audio.setStreamVolume(AudioManager.STREAM_ALARM, 0, 0)
    if (audio.getStreamVolume(AudioManager.STREAM_ALARM) > 0) shell("cmd notification set_dnd none")
    waitUntil("a silent alarm stream") { audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0 }
}

val berlin: Place = Place.create(52.52, 13.405, "Berlin", Place.Source.CITY, Instant.now(), 3_600)!!

fun saveSettings(vararg alarms: Alarm, place: Place? = berlin) =
    SettingsStore(app).save(AppSettings(setupDone = true, place = place, alarms = alarms.toList()))

fun plans(): List<RingPlan> = (PlanStore(app).load() as? app.sunalarm.data.Loaded.Value)?.value.orEmpty()

/** Writes a plan whose alarms are due now, as if the clock had just reached them. */
fun planDueNow(vararg ids: Int, sound: String? = null, vibrate: Boolean = false, fade: Int = 0) {
    val now = Instant.now()
    val today = now.atZone(ZoneId.systemDefault()).toLocalDate()
    saveSettings(*ids.map { Alarm(it, soundUri = sound, vibrate = vibrate, snoozeMinutes = 5, fadeSeconds = fade) }.toTypedArray())
    PlanStore(app).save(
        ids.map { RingPlan(it, listOf(PlannedRing(today, now)), sound, vibrate, snoozeMinutes = 5, fadeSeconds = fade) },
    )
}

/** Starts every test with an empty app, granted permissions and a normal volume, and leaves it silent. */
class CleanApp : ExternalResource() {
    override fun before() {
        shell("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS")
        shell("pm grant ${app.packageName} android.permission.ACCESS_COARSE_LOCATION")
        shell("cmd notification set_dnd off")
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        clean()
        audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) / 2, 0)
    }

    override fun after() = clean()

    private fun clean() {
        RingService.dismiss(app)
        waitUntil("the last ring to end") { !RingService.isRinging }
        AlarmScheduler(app).cancelEverything()
        Notifications.cancelAll(app)
        TimerControl(app).deleteEverything()
        ClockStore(app).delete()
        SpecialDayStore(app, SpecialDayStore.APP).delete()
    }
}
