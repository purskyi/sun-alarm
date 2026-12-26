package app.sunalarm

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.sunalarm.domain.Snooze
import app.sunalarm.domain.WakeCheck
import app.sunalarm.alarm.AlarmPlayer
import app.sunalarm.alarm.AlarmReceiver
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.EarlyNotices
import app.sunalarm.alarm.Notifications
import app.sunalarm.alarm.RingService
import app.sunalarm.alarm.RingingActivity
import app.sunalarm.clock.TimerControl
import app.sunalarm.clock.TimerService
import app.sunalarm.data.ActiveRing
import app.sunalarm.data.PlanStore
import app.sunalarm.data.SettingsStore
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What happens when something outside the app goes wrong: full storage, damaged files, lost alarms, kills. */
@RunWith(AndroidJUnit4::class)
class TroubleTest {
    @get:Rule
    val clean = CleanApp()

    private val open = app.createDeviceProtectedStorageContext().filesDir

    /** A folder in the place of the new file makes every write fail, as a full disk does. */
    private val blocks = listOf("ring_plan.json.new", "active_ring.json.new").map { File(open, it) }

    @After
    fun unblock() = blocks.forEach { it.deleteRecursively() }

    private fun blockWrites() = blocks.forEach {
        it.delete()
        assertTrue(File(it, "in_the_way").mkdirs())
    }

    private fun fire(id: Int) = AlarmReceiver().onReceive(
        app, Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, id),
    )

    private fun waitForRing() = waitUntil("the alarm to ring") { RingService.isRinging && alarmSoundPlaying() }

    @Test
    fun withoutStorageADismissedAlarmStaysOff() {
        planDueNow(1)
        blockWrites()
        fire(1)
        waitForRing()
        app.startService(RingService.intent(app, RingService.ACTION_DISMISS))
        waitUntil("the alarm to stop") { !RingService.isRinging }
        repeat(30) {
            Thread.sleep(200)
            assertFalse("The alarm came back after it was dismissed", RingService.isRinging)
        }
    }

    @Test
    fun withoutStorageTheRingingScreenStaysOpen() {
        planDueNow(1)
        blockWrites()
        fire(1)
        waitForRing()
        app.startActivity(RingingActivity.intent(app, Instant.now(), 10, 0))
        waitUntil("the ringing screen") { ringingScreenOpen() }
        repeat(12) {
            Thread.sleep(500)
            assertTrue("The ringing screen closed while the alarm rings", ringingScreenOpen())
        }
    }

    /** What an old plan file looks like when the last changes could not be saved. */
    private fun oldPlan(vararg rings: PlannedRing, id: Int = 1) =
        PlanStore(app).save(listOf(RingPlan(id, rings.toList(), null, false, 5, 0)))

    private fun fireAt(id: Int, ring: PlannedRing) = AlarmReceiver().onReceive(app, AlarmReceiver.fireIntent(app, id, ring))

    private val today get() = LocalDate.now()

    @Test
    fun aRingThatIsMissingFromAnOldPlanStillRings() {
        saveSettings(Alarm(1, fadeSeconds = 0))
        // The old file knows today's ring only at a slightly later minute, as sunrise moves from day to day.
        oldPlan(PlannedRing(today, Instant.now().plusSeconds(180)))
        fireAt(1, PlannedRing(today, Instant.now()))
        waitForRing()
        assertEquals(today, plans().single().handledDate)
        assertTrue("Would ring twice", plans().single().rings.none { it.date == today })
    }

    @Test
    fun anAlarmThatIsMissingFromAnOldPlanStillRings() {
        saveSettings(Alarm(1), Alarm(2, fadeSeconds = 0))
        oldPlan(PlannedRing(today.plusDays(1), Instant.now().plusSeconds(86_000)))
        fireAt(2, PlannedRing(today, Instant.now()))
        waitForRing()
    }

    @Test
    fun aLateSystemAlarmOfASwitchedOffOrHandledAlarmDoesNotRing() {
        saveSettings(Alarm(1, enabled = false), Alarm(2))
        oldPlan(PlannedRing(today.plusDays(1), Instant.now().plusSeconds(86_000)))
        fireAt(1, PlannedRing(today, Instant.now()))
        fireAt(3, PlannedRing(today, Instant.now()))
        PlanStore(app).save(listOf(RingPlan(2, emptyList(), null, false, 5, 0, handledDate = today)))
        fireAt(2, PlannedRing(today, Instant.now()))
        // Hours too late: this belongs in the missed-alarm notification.
        oldPlan(PlannedRing(today.plusDays(1), Instant.now().plusSeconds(86_000)), id = 2)
        fireAt(2, PlannedRing(today, Instant.now().minusSeconds(7_200)))
        Thread.sleep(1_500)
        assertFalse(RingService.isRinging)
    }

    @Test
    fun theSecondSystemAlarmRingsWhenTheFirstOneGotLost() {
        planDueNow(1)
        AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_FIRE_AGAIN).putExtra(AlarmReceiver.EXTRA_ID, 1))
        waitForRing()
        app.startService(RingService.intent(app, RingService.ACTION_DISMISS))
        waitUntil("the alarm to stop") { !RingService.isRinging }
        // And it stays quiet when the first one worked.
        AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_FIRE_AGAIN).putExtra(AlarmReceiver.EXTRA_ID, 1))
        Thread.sleep(1_500)
        assertFalse(RingService.isRinging)
    }

    private fun guard() = AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_GUARD))

    @Test
    fun theGuardContinuesARingThatThePhoneKilled() {
        saveSettings(Alarm(1, fadeSeconds = 0), Alarm(2, fadeSeconds = 0))
        val started = Instant.now().minusSeconds(240).truncatedTo(ChronoUnit.MILLIS)
        PlanStore(app).saveActive(ActiveRing(listOf(1, 2), started, 10, 0))
        guard()
        waitForRing()
        waitUntil("both alarms") { RingService.ring.value?.alarmIds == listOf(1, 2) }
        assertEquals("The ten minutes start again", started, RingService.ring.value?.startedAt)
        // While it rings, the next guard is always set.
        assertTrue(guardIsSet())
        guard()
        assertTrue(RingService.isRinging && guardIsSet())
        app.startService(RingService.intent(app, RingService.ACTION_DISMISS))
        waitUntil("the alarm to stop") { !RingService.isRinging }
        assertFalse(guardIsSet())
        guard()
        Thread.sleep(1_500)
        assertFalse("The guard brought back a dismissed alarm", RingService.isRinging)
    }

    @Test
    fun theGuardReportsARingThatIsTooOld() {
        saveSettings(Alarm(1))
        PlanStore(app).saveActive(ActiveRing(listOf(1), Instant.now().minusSeconds(900), 10, 0))
        guard()
        val manager = app.getSystemService(NotificationManager::class.java)
        waitUntil("the missed notification") {
            manager.activeNotifications.any { it.notification.channelId == Notifications.CHANNEL_MISSED }
        }
        assertFalse(RingService.isRinging)
        assertNull(PlanStore(app).loadActive())
    }

    private fun guardIsSet() = PendingIntent.getBroadcast(
        app, 0, Intent(app, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_GUARD),
        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
    ) != null

    @Test
    fun aDamagedSettingsFileIsReplacedByItsCopy() {
        saveSettings(Alarm(1, offsetMinutes = 45), Alarm(2))
        val before = SettingsStore(app).load()
        for (damage in listOf("", "{ this is not json", "\u0000\u0000\u0000")) {
            File(app.filesDir, "settings.json").writeText(damage)
            assertEquals(before, SettingsStore(app).load())
        }
        File(app.filesDir, "settings.json").delete()
        assertEquals(before, SettingsStore(app).load())
        AlarmScheduler(app).rescheduleAll()
        assertTrue(AlarmScheduler(app).isArmed(1) && AlarmScheduler(app).isArmed(2))
    }

    @Test
    fun theReserveMakesRoomForOneMoreSave() {
        val reserve = File(open, "reserve")
        AlarmScheduler(app).rescheduleAll()
        assertEquals(65_536L, reserve.length())
        blockWrites()
        runCatching { PlanStore(app).save(emptyList()) }
        assertFalse("The reserve was not given back", reserve.exists())
        unblock()
        AlarmScheduler(app).rescheduleAll()
        assertEquals(65_536L, reserve.length())
    }

    @Test
    fun theVibrationComesBackAfterThePowerKey() {
        planDueNow(1, vibrate = true)
        fire(1)
        waitForRing()
        waitUntil("the vibration") { vibrating() }
        // Android stops every vibration when the screen goes off.
        shell("input keyevent KEYCODE_POWER")
        try {
            Thread.sleep(4_000)
            assertTrue(RingService.isRinging)
            waitUntil("the vibration to come back", seconds = 4) { vibrating() }
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
        }
    }

    /**
     * Uses a real ring with its service. Since Android 15 a sound that is played without one gets no audio focus,
     * and then the player would rightly doubt that it can be heard.
     */
    @Test
    fun turningTheVolumeToZeroWhileRingingVibrates() {
        planDueNow(1, vibrate = false)
        val before = vibrationRequests()
        AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, 1))
        try {
            waitUntil("the sound") { alarmSoundPlaying() }
            Thread.sleep(6_000)
            assertEquals("Vibrates although it can be heard", emptySet<String>(), vibrationRequests() - before)
            silenceAlarmStream()
            waitUntil("a request to vibrate") { (vibrationRequests() - before).isNotEmpty() }
        } finally {
            shell("cmd notification set_dnd off")
        }
    }

    /** Android 16 groups the notifications of an app by itself, and a grouped one no longer opens the full screen. */
    @Test
    fun theRingingScreenOpensWhileOtherNotificationsAreShown() {
        shell("appops set --uid ${app.packageName} USE_FULL_SCREEN_INTENT allow")
        val before: List<Pair<String, () -> Unit>> = listOf(
            "nothing" to { },
            "the evening warning" to { Notifications.showEvening(app, Instant.now(), "Test") },
            "a missed alarm" to { Notifications.showMissed(app, 7, Instant.now(), R.string.missed_silent) },
            "the question" to { Notifications.showQuestion(app, 8, Instant.now()) },
            "two of them" to {
                Notifications.showEvening(app, Instant.now(), "Test")
                Notifications.showMissed(app, 7, Instant.now(), R.string.missed_silent)
            },
            "Already up?" to { EarlyNotices(app).show(RingPlan(9, listOf(PlannedRing(today, Instant.now().plusSeconds(1_800))), null, false, 5, 0)) },
            "a running timer" to { TimerControl(app).start(600_000) },
            "a ringing timer" to { TimerControl(app).start(500) },
        )
        val hidden = before.filterNot { (_, show) ->
            show()
            Thread.sleep(3_000)
            shell("input keyevent KEYCODE_SLEEP")
            Thread.sleep(3_000)
            planDueNow(1)
            AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, 1))
            val opened = runCatching { waitUntil("the ringing screen", 8) { ringingScreenOpen() } }.isSuccess
            RingService.dismiss(app)
            waitUntil("the end") { !RingService.isRinging && !ringingScreenOpen() }
            TimerControl(app).stop()
            waitUntil("the end of the timer") { TimerService.ringing.value == null }
            Notifications.cancelAll(app)
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            Thread.sleep(2_000)
            opened
        }.map { it.first }
        assertEquals("The screen stayed away with", emptyList<String>(), hidden)
    }

    /** What the ringing notification pushed aside: a missed alarm and the open question of another alarm. */
    @Test
    fun missedAlarmsAndAnOpenQuestionComeBackAfterTheRing() {
        val manager = app.getSystemService(android.app.NotificationManager::class.java)
        /** Android adds a header of its own to a group and removes it a moment after the last one. It is not counted. */
        fun shown(channel: String) = manager.activeNotifications.any {
            it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 && it.notification.channelId == channel
        }
        val soon = Instant.now().plusSeconds(150)
        val snooze = Snooze(soon, android.os.SystemClock.elapsedRealtime() + 150_000, -5)
        planDueNow(1, 2)
        PlanStore(app).save(
            plans().map { if (it.alarmId == 2) it.copy(rings = emptyList(), snooze = snooze, check = WakeCheck.ASKING) else it },
        )
        saveSettings(Alarm(1, vibrate = false, fadeSeconds = 0), Alarm(2, wakeCheck = true))
        Notifications.showMissed(app, 7, Instant.now(), R.string.missed_unanswered)
        Notifications.showQuestion(app, 2, soon)
        waitUntil("both notifications") { shown(Notifications.CHANNEL_MISSED) && shown(Notifications.CHANNEL_QUESTION) }

        fun ringOnce() {
            AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, 1))
            waitUntil("the alarm to ring") { RingService.isRinging }
            waitUntil("room for the ringing notification") { !shown(Notifications.CHANNEL_MISSED) && !shown(Notifications.CHANNEL_QUESTION) }
            RingService.dismiss(app)
        }
        ringOnce()
        waitUntil("both to come back") { shown(Notifications.CHANNEL_MISSED) && shown(Notifications.CHANNEL_QUESTION) }

        // A question that was answered in the meantime does not come back.
        val today = java.time.LocalDate.now()
        PlanStore(app).save(plans().map { if (it.alarmId == 1) it.copy(rings = listOf(PlannedRing(today, Instant.now())), handledDate = null, handledAt = null) else it })
        AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, 1))
        waitUntil("the second ring") { RingService.isRinging }
        AlarmScheduler(app).confirmAwake(2)
        RingService.dismiss(app)
        waitUntil("the missed alarm to come back") { shown(Notifications.CHANNEL_MISSED) }
        Thread.sleep(1_000)
        val left = manager.activeNotifications.map { "${it.id} ${it.tag} ${it.notification.channelId} flags ${it.notification.flags}" }
        assertEquals("$left ${plans()}", false, shown(Notifications.CHANNEL_QUESTION))
    }

    private fun ringingScreenOpen() = shell("dumpsys activity activities").lineSequence()
        .any { it.contains("topResumedActivity") && it.contains("RingingActivity") }
}