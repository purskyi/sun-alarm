package app.sunalarm

import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.data.AppSettings
import app.sunalarm.domain.Alarm
import app.sunalarm.health.Fix
import app.sunalarm.health.HealthCheck
import app.sunalarm.location.LocationFinder
import app.sunalarm.location.LocationResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Health check and location, with the real settings of the test phone changed through the shell. */
@RunWith(AndroidJUnit4::class)
class PhoneStateTest {
    @get:Rule
    val clean = CleanApp()

    private val name = app.packageName

    @After
    fun restore() {
        shell("cmd location set-location-enabled true")
        shell("cmd notification set_dnd off")
        shell("cmd appops set --uid $name USE_FULL_SCREEN_INTENT default")
        shell("cmd appops set $name RUN_ANY_IN_BACKGROUND allow")
        shell("cmd deviceidle whitelist -$name")
    }

    private fun health(settings: AppSettings = AppSettings()) = HealthCheck(app).run(settings).associateBy { it.title }

    @Test
    fun healthFollowsTheFullScreenPermission() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        shell("cmd appops set --uid $name USE_FULL_SCREEN_INTENT allow")
        assertTrue(health().getValue(R.string.health_full_screen).ok)
        shell("cmd appops set --uid $name USE_FULL_SCREEN_INTENT deny")
        val item = health().getValue(R.string.health_full_screen)
        assertFalse(item.ok)
        val screen = (item.fix as Fix.Open).intent
        assertTrue("No settings screen", app.packageManager.resolveActivity(screen, PackageManager.ResolveInfoFlags.of(0)) != null)
    }

    @Test
    fun healthHasNoFullScreenRowBeforeAndroid14() {
        assumeTrue(Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        assertFalse(R.string.health_full_screen in health())
    }

    @Test
    fun healthShowsZeroVolume() {
        assertTrue(health().getValue(R.string.health_volume).ok)
        silenceAlarmStream()
        assertFalse(health().getValue(R.string.health_volume).ok)
    }

    @Test
    fun healthShowsDoNotDisturbOnlyWhenItBlocksAlarms() {
        val manager = app.getSystemService(NotificationManager::class.java)
        shell("cmd notification set_dnd none")
        waitUntil("total silence") { manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE }
        assertFalse(health().getValue(R.string.health_dnd).ok)
        shell("cmd notification set_dnd alarms")
        waitUntil("alarms only") { manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALARMS }
        assertTrue(health().getValue(R.string.health_dnd).ok)
    }

    @Test
    fun healthShowsBatterySettings() {
        assertFalse(health().getValue(R.string.health_battery).ok)
        shell("cmd deviceidle whitelist +$name")
        assertTrue(health().getValue(R.string.health_battery).ok)
        assertTrue(health().getValue(R.string.health_background).ok)
        shell("cmd appops set $name RUN_ANY_IN_BACKGROUND ignore")
        waitUntil("the restriction") { !health().getValue(R.string.health_background).ok }
    }

    @Test
    fun healthShowsALostSystemAlarmAndRescheduleRepairsIt() {
        val settings = AppSettings(setupDone = true, place = berlin, alarms = listOf(Alarm(id = 1)))
        saveSettings(Alarm(id = 1))
        assertFalse(health(settings).getValue(R.string.health_next).ok)
        AlarmScheduler(app).rescheduleAll()
        assertTrue(health(settings).getValue(R.string.health_next).ok)
        assertTrue(health(settings).getValue(R.string.health_place).ok)
        assertTrue(health(settings).getValue(R.string.health_exact).ok)
        assertTrue(health(settings).getValue(R.string.health_notifications).ok)
    }

    @Test
    fun switchedOffLocationIsReported() {
        shell("cmd location set-location-enabled false")
        waitUntil("location to be off") { !app.getSystemService(android.location.LocationManager::class.java).isLocationEnabled }
        assertEquals(LocationResult.TurnedOff, runBlocking { LocationFinder(app).find() })
    }

    @Test
    fun deniedLocationIsReported() {
        val denied = object : ContextWrapper(app) {
            override fun checkSelfPermission(permission: String) = PackageManager.PERMISSION_DENIED
            override fun getApplicationContext(): Context = this
        }
        assertEquals(LocationResult.NoPermission, runBlocking { LocationFinder(denied).find() })
    }

    @Test
    fun locationAnswersInTimeEvenWithoutASignal() {
        val started = android.os.SystemClock.elapsedRealtime()
        val result = runBlocking { LocationFinder(app, timeoutMs = 2_000).find() }
        assertTrue("Took too long", android.os.SystemClock.elapsedRealtime() - started < 6_000)
        assertTrue("$result", result == LocationResult.TimedOut || result is LocationResult.Found || result == LocationResult.TurnedOff)
    }
}
