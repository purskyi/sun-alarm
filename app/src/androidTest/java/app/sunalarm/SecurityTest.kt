package app.sunalarm

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageManager
import android.content.pm.PackageManager.PackageInfoFlags
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.sunalarm.alarm.AlarmReceiver
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.RingService
import app.sunalarm.alarm.RingingActivity
import app.sunalarm.alarm.SystemEventReceiver
import app.sunalarm.data.Loaded
import app.sunalarm.data.PlanStore
import app.sunalarm.data.SettingsStore
import app.sunalarm.domain.Alarm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SecurityTest {
    @get:Rule
    val clean = CleanApp()

    @Test
    fun hasNoInternetAndOnlyTheNeededPermissions() {
        val asked = packageInfo(PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()
        assertFalse(Manifest.permission.INTERNET in asked)
        assertEquals(PackageManager.PERMISSION_DENIED, app.checkSelfPermission(Manifest.permission.INTERNET))
        assertEquals(
            setOf(
                Manifest.permission.USE_EXACT_ALARM, Manifest.permission.RECEIVE_BOOT_COMPLETED,
                Manifest.permission.FOREGROUND_SERVICE, "android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED",
                Manifest.permission.WAKE_LOCK, Manifest.permission.VIBRATE, Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.USE_FULL_SCREEN_INTENT, Manifest.permission.ACCESS_COARSE_LOCATION,
                "${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            ),
            asked,
        )
    }

    @Test
    fun onlyTheLauncherActivityIsExported() {
        val info = packageInfo(
            PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS,
        )
        val exported = listOf(info.activities, info.services, info.receivers, info.providers)
            .flatMap<Array<out ComponentInfo>?, ComponentInfo> { it.orEmpty().toList() }.filter { it.exported }.map { it.name }
        assertEquals(listOf(MainActivity::class.java.name), exported)
    }

    @Test
    fun anotherAppCannotStartTheAlarmParts() {
        // The shell user stands for another app. Android must refuse each component that is not exported.
        val name = app.packageName
        shell("am start-foreground-service -n $name/${RingService::class.java.name} -a ${RingService.ACTION_RING} --ei alarm_id 1")
        shell("am broadcast -n $name/${AlarmReceiver::class.java.name} -a ${AlarmReceiver.ACTION_FIRE} --ei alarm_id 1")
        Thread.sleep(1_500)
        assertFalse(RingService.isRinging)
        val start = runCatching { shell("am start -n $name/${RingingActivity::class.java.name}") }.getOrDefault("")
        assertFalse(start, shell("dumpsys activity activities").contains("RingingActivity"))
    }

    @Test
    fun malformedIntentsAreIgnored() {
        planDueNow(1)
        val bad = listOf(
            Intent(),
            Intent("something.else").putExtra(AlarmReceiver.EXTRA_ID, 1),
            Intent(AlarmReceiver.ACTION_FIRE),
            Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, -5),
            Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, Int.MAX_VALUE),
            Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, "1"),
            Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, 77),
        )
        bad.forEach { AlarmReceiver().onReceive(app, it) }
        SystemEventReceiver().onReceive(app, Intent("something.else"))
        listOf(null, "nonsense", RingService.ACTION_SNOOZE, RingService.ACTION_DISMISS, RingService.ACTION_REMOVE, RingService.ACTION_SHOW)
            .forEach { app.startService(Intent(app, RingService::class.java).setAction(it)) }
        Thread.sleep(1_500)
        assertFalse(RingService.isRinging)
    }

    @Test
    fun launcherActivityIgnoresUnknownExtras() {
        val launcher = "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
        val out = shell("am start -W -n ${app.packageName}/app.sunalarm.MainActivity $launcher --ei alarm_id 1 --es route HEALTH")
        assertTrue(out, out.contains("Status: ok"))
        // Some Android versions block this one before it reaches the app.
        shell("am start -W -n ${app.packageName}/app.sunalarm.MainActivity --ei alarm_id 1 -d content://evil/x")
        assertFalse(RingService.isRinging)
        shell("input keyevent KEYCODE_HOME")
    }

    @Test
    fun backupIsOff() {
        assertEquals(0, app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }

    @Test
    fun locationStaysOutOfDeviceProtectedStorage() {
        saveSettings(Alarm(id = 1))
        AlarmScheduler(app).rescheduleAll()
        val open = app.createDeviceProtectedStorageContext()
        val texts = open.dataDir.walkTopDown().filter { it.isFile && it.length() < 1_000_000 }.map { it.readText() }.toList()
        assertTrue(texts.any { it.contains("\"rings\"") })
        texts.forEach { text ->
            listOf("52.52", "13.4", "Berlin", "\"lat\"", "\"place\"", "\"offset\"").forEach {
                assertFalse("Found $it in open storage", text.contains(it))
            }
        }
        assertTrue(File(app.filesDir, "settings.json").readText().contains("52.52"))
    }

    @Test
    fun deleteAllDataLeavesNothingBehind() {
        saveSettings(Alarm(id = 1))
        val scheduler = AlarmScheduler(app)
        scheduler.rescheduleAll()
        scheduler.cancelEverything()
        assertFalse(scheduler.isArmed(1))
        assertEquals(Loaded.Missing, SettingsStore(app).load())
        assertEquals(Loaded.Missing, PlanStore(app).load())
        val left = listOf(app.filesDir, app.createDeviceProtectedStorageContext().filesDir)
            .flatMap { it.listFiles().orEmpty().toList() }.filter { it.name.contains(".json") }
        assertEquals(emptyList<File>(), left)
    }

    @Test
    fun logsHoldNoLocationOrAlarmData() {
        shell("logcat -c")
        saveSettings(Alarm(id = 1))
        val scheduler = AlarmScheduler(app)
        scheduler.rescheduleAll()
        planDueNow(1)
        AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, 1))
        waitUntil("the alarm to ring") { RingService.isRinging }
        val own = shell("logcat -d --pid=${android.os.Process.myPid()}")
        listOf("52.52", "13.4", "Berlin", "settings.json", "ring_plan").forEach {
            assertFalse("Found $it in the log", own.contains(it))
        }
    }

    private fun packageInfo(flags: Int) =
        app.packageManager.getPackageInfo(app.packageName, PackageInfoFlags.of(flags.toLong()))

    @Test
    fun filesArePrivate() {
        saveSettings(Alarm(id = 1))
        AlarmScheduler(app).rescheduleAll()
        assertEquals("", shell("cat ${app.filesDir}/settings.json"))
    }
}
