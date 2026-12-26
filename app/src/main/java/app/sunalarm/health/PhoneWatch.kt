package app.sunalarm.health

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.data.PhoneLogStore
import java.util.concurrent.atomic.AtomicBoolean

/** What the phone did while the app was closed. */
enum class PhoneNotice {
    /** The system alarm was gone, for example after a restart that this app was not told about. */
    LOST,

    /** The app was force-stopped, by the person or by a battery manager. Android then removes all its alarms. */
    STOPPED,

    /** A system update may have put the battery settings of the phone back. */
    UPDATED,
}

/** Looks for traces of what the phone did. No code can run while an app is force-stopped, so this waits until it is opened. */
class PhoneWatch(private val context: Context) {
    private val log = PhoneLogStore(context)

    /** Must be called on every opening, and before the alarms are set again, because that hides what was lost. */
    fun look(scheduler: AlarmScheduler, setupDone: Boolean): Set<PhoneNotice> {
        // Read during setup too, so that a stop from before the first alarm is not reported afterwards.
        val stopped = wasForceStopped()
        return if (setupDone) setOfNotNull(lostAlarm(scheduler, stopped), update()) else emptySet()
    }

    fun seen(notice: PhoneNotice) {
        if (notice == PhoneNotice.UPDATED) runCatching { log.saveBuild(Build.FINGERPRINT) }
    }

    private fun lostAlarm(scheduler: AlarmScheduler, stopped: Boolean): PhoneNotice? = when {
        // Android 15 and later start the app's boot receiver after a force stop. It can set the alarms again before
        // this code runs, so the comparison below would find nothing.
        stopped -> PhoneNotice.STOPPED.takeIf { scheduler.nextRing() != null }
        // Shortly after a restart the system may still be on its way to tell this app about it.
        SystemClock.elapsedRealtime() < BOOT_TIME_MS -> null
        else -> PhoneNotice.LOST.takeIf { scheduler.systemAlarmIsLost() }
    }

    /** True at most once in each process. */
    private fun wasForceStopped(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM || !unread.getAndSet(false)) return false
        return runCatching {
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessStartReasons(RECORDS)
                .firstOrNull { it.pid == Process.myPid() }?.wasForceStopped() == true
        }.getOrDefault(false)
    }

    private fun update(): PhoneNotice? {
        val known = log.load().build
        if (PhoneMaker.own().asksAgain(known, Build.FINGERPRINT)) return PhoneNotice.UPDATED
        if (known != Build.FINGERPRINT) runCatching { log.saveBuild(Build.FINGERPRINT) }
        return null
    }

    private companion object {
        const val BOOT_TIME_MS = 3 * 60_000L
        const val RECORDS = 5
        val unread = AtomicBoolean(true)
    }
}
