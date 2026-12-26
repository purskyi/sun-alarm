package app.sunalarm

import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.sunalarm.alarm.AlarmPlayer
import app.sunalarm.alarm.AlarmReceiver
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.Notifications
import app.sunalarm.alarm.RingService
import app.sunalarm.alarm.SystemEventReceiver
import app.sunalarm.data.ActiveRing
import app.sunalarm.data.PlanStore
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.WakeCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** The path from the system alarm to the sound, and everything that may happen while it rings. */
@RunWith(AndroidJUnit4::class)
class RingFlowTest {
    @get:Rule
    val clean = CleanApp()

    private val scheduler = AlarmScheduler(app)
    private val notifications = app.getSystemService(NotificationManager::class.java)

    private fun fire(id: Int) = AlarmReceiver().onReceive(
        app, Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, id),
    )

    private fun command(action: String) = app.startService(RingService.intent(app, action))

    private fun waitForRing() = waitUntil("the alarm to ring") { RingService.isRinging }

    private fun waitForSilence() = waitUntil("the alarm to stop") { !RingService.isRinging && !alarmSoundPlaying() }

    private fun missedShown() = notifications.activeNotifications.any { it.notification.channelId == Notifications.CHANNEL_MISSED }

    @Test
    fun systemAlarmRingsAtTheExactTime() {
        val due = Instant.now().plusSeconds(4)
        scheduler.scheduleTest(4_000, Alarm(id = 1, fadeSeconds = 0))
        waitForRing()
        val late = Duration.between(due, Instant.now()).toMillis()
        assertTrue("Rang $late ms after the set time", late in -1_100..3_000)
        waitUntil("the sound") { alarmSoundPlaying() }
    }

    @Test
    fun serviceIsInTheForegroundWithTheRightType() {
        planDueNow(1)
        fire(1)
        waitForRing()
        waitUntil("the sound") { alarmSoundPlaying() }
        val record = shell("dumpsys activity services ${app.packageName}")
        assertTrue(record, record.contains("isForeground=true"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = Integer.toHexString(ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            assertTrue(record, Regex("types=(0x)?0*$type\\b").containsMatchIn(record))
        }
    }

    @Test
    fun notificationOffersOnlySnoozeAndDismiss() {
        planDueNow(1)
        fire(1)
        waitUntil("the notification") { notifications.activeNotifications.any { it.id == Notifications.ID_RINGING } }
        val shown = notifications.activeNotifications.first { it.id == Notifications.ID_RINGING }.notification
        assertEquals(listOf("Snooze 5 min", "Turn off"), shown.actions.map { it.title.toString() })
        assertNotNull(shown.fullScreenIntent)
        (shown.actions.map { it.actionIntent } + shown.fullScreenIntent + shown.contentIntent + shown.deleteIntent)
            .forEach { assertTrue("PendingIntent can be changed", it.isImmutable) }
    }

    @Test
    fun dismissStopsAndTomorrowIsSet() {
        saveSettings(Alarm(id = 1))
        planDueNow(1)
        fire(1)
        waitForRing()
        command(RingService.ACTION_DISMISS)
        waitForSilence()
        assertTrue(scheduler.isArmed(1))
        val plan = plans().single()
        assertTrue(plan.rings.all { it.date != plan.handledDate && it.trigger > Instant.now() })
    }

    @Test
    fun theSameAlarmNeverRingsTwice() {
        saveSettings(Alarm(id = 1))
        planDueNow(1)
        fire(1)
        waitForRing()
        command(RingService.ACTION_DISMISS)
        waitForSilence()
        repeat(3) { fire(1) }
        Thread.sleep(1_500)
        assertFalse(RingService.isRinging)
    }

    @Test
    fun twoAlarmsAtOnceMakeOneRing() {
        planDueNow(1, 2)
        fire(1)
        fire(2)
        waitUntil("both alarms") { RingService.ring.value?.alarmIds == listOf(1, 2) }
        assertEquals(1, notifications.activeNotifications.count { it.id == Notifications.ID_RINGING })
        waitUntil("one sound") { alarmSoundPlaying() }
        assertEquals(1, audio.activePlaybackConfigurations.count { it.audioAttributes.usage == android.media.AudioAttributes.USAGE_ALARM })
        command(RingService.ACTION_DISMISS)
        waitForSilence()
    }

    @Test
    fun snoozeWorksAgainAndAgain() {
        saveSettings(Alarm(id = 1, snoozeMinutes = 5))
        planDueNow(1)
        fire(1)
        repeat(3) { round ->
            waitForRing()
            command(RingService.ACTION_SNOOZE)
            waitForSilence()
            val snooze = plans().single().snooze
            assertNotNull("No snooze in round $round", snooze)
            val wait = Duration.between(Instant.now(), snooze!!.until).toSeconds()
            assertTrue("Snoozed for $wait s", wait in 285..300)
            // Bring the snooze forward to now instead of waiting five minutes.
            PlanStore(app).save(
                plans().map { it.copy(snooze = snooze.copy(until = Instant.now(), untilElapsedMs = android.os.SystemClock.elapsedRealtime())) },
            )
            fire(1)
        }
        waitForRing()
    }

    @Test
    fun deletingTheAlarmWhileItRingsStopsIt() {
        planDueNow(1)
        fire(1)
        waitForRing()
        saveSettings()
        scheduler.onAlarmChanged(1)
        RingService.remove(app, 1)
        waitForSilence()
        assertFalse(scheduler.isArmed(1))
        assertTrue(plans().isEmpty())
    }

    @Test
    fun deletingOneOfTwoKeepsTheOtherRinging() {
        planDueNow(1, 2)
        fire(1)
        fire(2)
        waitUntil("both alarms") { RingService.ring.value?.alarmIds?.size == 2 }
        RingService.remove(app, 1)
        Thread.sleep(1_000)
        assertTrue(RingService.isRinging)
        waitUntil("the sound") { alarmSoundPlaying() }
    }

    @Test
    fun editingWhileItRingsKeepsItRingingAndSetsTheNewTime() {
        saveSettings(Alarm(id = 1))
        planDueNow(1)
        fire(1)
        waitForRing()
        saveSettings(Alarm(id = 1, offsetMinutes = 60))
        scheduler.onAlarmChanged(1)
        Thread.sleep(500)
        assertTrue(RingService.isRinging)
        assertTrue(scheduler.isArmed(1))
        command(RingService.ACTION_DISMISS)
        waitForSilence()
    }

    @Test
    fun missingSoundFilePlaysTheBundledSound() {
        planDueNow(1, sound = "content://media/external/audio/media/99999999")
        fire(1)
        waitUntil("the bundled sound") { alarmSoundPlaying() }
    }

    /** Every built-in sound that an alarm can use starts at once, also as the only one. */
    @Test
    fun theChimesCanBeChosen() {
        planDueNow(1, sound = Alarm.CHIMES)
        fire(1)
        waitUntil("the chimes") { alarmSoundPlaying() }
        assertEquals(Alarm.CHIMES, plans().single().soundUri)
    }

    /** One round of the music takes 47.5 seconds. */
    @Test
    fun theMusicRepeatsUntilTheAlarmIsTurnedOff() {
        planDueNow(1)
        fire(1)
        waitUntil("the music") { alarmSoundPlaying() }
        repeat(110) {
            Thread.sleep(1_000)
            assertTrue("Silent after $it seconds", RingService.isRinging && alarmSoundPlaying())
        }
        command(RingService.ACTION_DISMISS)
        waitUntil("silence") { !alarmSoundPlaying() }
    }

    /** Android keeps the address of a channel's sound, so it must still lead to the chimes in the next version. */
    @Test
    fun theBackupChannelNamesItsSound() {
        Notifications.createChannels(app)
        val sound = notifications.getNotificationChannel(Notifications.CHANNEL_BACKUP).sound
        assertEquals("sunrise", sound.lastPathSegment)
        app.contentResolver.openAssetFileDescriptor(sound, "r")!!.close()
        assertEquals(null, notifications.getNotificationChannel("backup"))
    }

    /** If the phone kills the app at any moment of a change, the saved plan must still hold the alarm. */
    @Test
    fun aChangedAlarmIsNeverMissingFromThePlan() {
        saveSettings(Alarm(id = 1))
        AlarmScheduler(app).rescheduleAll()
        val changing = java.util.concurrent.atomic.AtomicBoolean(true)
        val worker = kotlin.concurrent.thread {
            repeat(25) {
                saveSettings(Alarm(id = 1, offsetMinutes = it * 5))
                AlarmScheduler(app).onAlarmChanged(1)
            }
            changing.set(false)
        }
        var looks = 0
        var missing = 0
        while (changing.get()) {
            looks++
            if (plans().none { it.alarmId == 1 && it.rings.isNotEmpty() } || !AlarmScheduler(app).isArmed(1)) missing++
        }
        worker.join()
        assertTrue("Only $looks looks", looks > 20)
        assertEquals("Missing in some of $looks looks", 0, missing)
    }

    @Test
    fun vibratesOnlyWhenItShould() {
        planDueNow(1, vibrate = true)
        fire(1)
        waitUntil("the vibration") { vibrating() }
        command(RingService.ACTION_DISMISS)
        waitForSilence()
        waitUntil("the vibration to stop") { !vibrating() }
        planDueNow(1, vibrate = false)
        fire(1)
        waitUntil("the sound") { alarmSoundPlaying() }
        Thread.sleep(1_000)
        assertFalse("Vibrates although it is switched off", vibrating())
    }

    /** With vibration switched off, a silent alarm still asks for it. In total silence Android refuses that request. */
    @Test
    fun aSilentAlarmAsksForVibrationEvenWhenItIsSwitchedOff() {
        silenceAlarmStream()
        try {
            val before = vibrationRequests()
            planDueNow(1, vibrate = false)
            fire(1)
            waitForRing()
            waitUntil("a request to vibrate") { (vibrationRequests() - before).isNotEmpty() }
        } finally {
            shell("cmd notification set_dnd off")
        }
    }
    @Test
    fun vibratesWhenNoSoundCanBePlayed() {
        val doubtful = CountDownLatch(1)
        val broken = Uri.parse("content://media/external/audio/media/99999999")
        val main = InstrumentationRegistry.getInstrumentation()
        lateinit var player: AlarmPlayer
        main.runOnMainSync {
            player = AlarmPlayer(app, listOf(broken, broken), 0, doubtful::countDown).also { it.start() }
        }
        assertTrue(doubtful.await(12, TimeUnit.SECONDS))
        main.runOnMainSync { player.release() }
    }

    @Test
    fun savingIsNotLostWhileAnotherThreadReads() {
        // Android's own AtomicFile fails this. It once made this app forget that an alarm had already rung.
        val store = PlanStore(app)
        val reading = AtomicBoolean(true)
        val reader = thread { while (reading.get()) store.load() }
        try {
            repeat(200) { round ->
                store.save(listOf(RingPlan(round + 1, emptyList(), null, true, 10, 0)))
                assertEquals(round + 1, plans().single().alarmId)
            }
        } finally {
            reading.set(false)
            reader.join()
        }
    }

    @Test
    fun ringerOnVibrateDoesNotSilenceTheAlarm() {
        shell("cmd notification allow_dnd ${app.packageName}")
        val before = audio.ringerMode
        audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        try {
            waitUntil("vibrate mode") { audio.ringerMode == AudioManager.RINGER_MODE_VIBRATE }
            planDueNow(1)
            fire(1)
            waitUntil("the sound") { alarmSoundPlaying() }
            assertTrue(audio.getStreamVolume(AudioManager.STREAM_ALARM) > 0)
        } finally {
            audio.ringerMode = before
        }
    }

    @Test
    fun damagedPlanStillRings() {
        val file = java.io.File(app.createDeviceProtectedStorageContext().filesDir, "ring_plan.json")
        file.writeText("{ this is not json")
        fire(1)
        waitUntil("the sound") { alarmSoundPlaying() }
    }

    @Test
    fun anAlarmFromLongAgoIsReportedAsMissedAndDoesNotRing() {
        saveSettings(Alarm(id = 1))
        val past = Instant.now().minus(Duration.ofHours(2))
        val day = past.atZone(ZoneId.systemDefault()).toLocalDate()
        PlanStore(app).save(listOf(RingPlan(1, listOf(PlannedRing(day, past)), null, false, 10, 0)))
        SystemEventReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        waitUntil("the missed notification") { missedShown() }
        assertFalse(RingService.isRinging)
        assertTrue(scheduler.isArmed(1))
    }

    @Test
    fun aRingThatWasInterruptedByARestartContinues() {
        saveSettings(Alarm(id = 1))
        PlanStore(app).saveActive(ActiveRing(listOf(1), Instant.now().minusSeconds(60), 10, 0))
        SystemEventReceiver().onReceive(app, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        waitForRing()
        waitUntil("the sound") { alarmSoundPlaying() }
    }

    @Test
    fun reschedulingManyTimesKeepsOneSystemAlarm() {
        saveSettings(Alarm(id = 1), Alarm(id = 2, offsetMinutes = 15))
        repeat(5) { scheduler.rescheduleAll() }
        val pending = shell("dumpsys alarm").lineSequence()
            .count { Regex("^\\s*(RTC_WAKEUP|RTC) #\\d+: Alarm\\{.*${Regex.escape(app.packageName)}\\}?").containsMatchIn(it) }
        // Each alarm has its ring and a second chance one minute later. The evening check exists once, if it is still ahead.
        val evening = if (PlanRules.nextEveningCheck(plans().flatMap { it.rings }.map { it.trigger }, Instant.now()) != null) 1 else 0
        assertEquals(4 + evening, pending)
        assertTrue(scheduler.isArmed(1) && scheduler.isArmed(2))
        val next = app.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock
        assertEquals(plans().minOf { it.rings.first().trigger.toEpochMilli() }, next.triggerTime)
    }

    @Test
    fun switchingOffCancelsTheSystemAlarm() {
        saveSettings(Alarm(id = 1))
        scheduler.rescheduleAll()
        assertTrue(scheduler.isArmed(1))
        saveSettings(Alarm(id = 1, enabled = false))
        scheduler.onAlarmChanged(1)
        assertFalse(scheduler.isArmed(1))
    }

    @Test
    fun savingAnAlarmKeepsItsSnooze() {
        saveSettings(Alarm(id = 1, snoozeMinutes = 5))
        planDueNow(1)
        fire(1)
        waitForRing()
        command(RingService.ACTION_SNOOZE)
        waitForSilence()
        val snooze = checkNotNull(plans().single().snooze)
        // The person opens the alarm and presses Save, first without a change and then with one.
        scheduler.onAlarmChanged(1)
        assertEquals(snooze, plans().single().snooze)
        saveSettings(Alarm(id = 1, offsetMinutes = 45))
        scheduler.onAlarmChanged(1)
        assertEquals(snooze, plans().single().snooze)
        val next = app.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock.triggerTime
        assertTrue("The next alarm of the phone is not the snooze", Math.abs(next - snooze.until.toEpochMilli()) < 2_000)
        // Switching the alarm off still cancels it.
        saveSettings(Alarm(id = 1, enabled = false))
        scheduler.onAlarmChanged(1)
        assertTrue(plans().isEmpty())
    }

    @Test
    fun savingAnAlarmKeepsTheRingAfterTheQuestion() {
        val alarm = Alarm(id = 1, wakeCheck = true, fadeSeconds = 0)
        planDueNow(1)
        saveSettings(alarm)
        PlanStore(app).save(plans().map { it.copy(check = WakeCheck.READY) })
        fire(1)
        waitForRing()
        command(RingService.ACTION_DISMISS)
        waitForSilence()
        waitUntil("the question") { plans().single().check == WakeCheck.ASKING }
        val again = plans().single().snooze
        scheduler.onAlarmChanged(1)
        assertEquals(WakeCheck.ASKING, plans().single().check)
        assertEquals(again, plans().single().snooze)
        // Without the question the extra ring makes no sense any more.
        saveSettings(alarm.copy(wakeCheck = false))
        scheduler.onAlarmChanged(1)
        assertNull(plans().single().snooze)
    }

    @Test
    fun theTestAlarmUsesTheSettingsOfTheAlarm() {
        saveSettings(Alarm(id = 1))
        scheduler.scheduleTest(1_500, Alarm(id = 1, vibrate = false, snoozeMinutes = 15, fadeSeconds = 20))
        waitForRing()
        val ring = RingService.ring.value!!
        assertEquals(15 to 20, ring.snoozeMinutes to ring.fadeSeconds)
        assertEquals(false, scheduler.planFor(RingPlan.TEST_ID).vibrate)
    }

    @Test
    fun snoozeStaysWithTheAlarmThatIsLeft() {
        planDueNow(1, 2)
        fire(1)
        fire(2)
        waitUntil("both alarms") { RingService.ring.value?.alarmIds?.size == 2 }
        saveSettings(Alarm(id = 2, snoozeMinutes = 5))
        scheduler.onAlarmChanged(1)
        RingService.remove(app, 1)
        waitUntil("one alarm") { RingService.ring.value?.alarmIds?.contains(1) != true }
        command(RingService.ACTION_SNOOZE)
        waitForSilence()
        scheduler.rescheduleAll()
        assertNotNull(plans().single { it.alarmId == 2 }.snooze)
    }

    /** One alarm is dismissed at the moment another one starts. */
    @Test
    fun anAlarmThatStartsDuringDismissStillRings() {
        repeat(8) { round ->
            planDueNow(1)
            fire(1)
            waitForRing()
            command(RingService.ACTION_DISMISS)
            RingService.start(app, 2)
            Thread.sleep(700)
            assertEquals("Round $round", listOf(2), RingService.ring.value?.alarmIds)
            waitUntil("the sound") { alarmSoundPlaying() }
            command(RingService.ACTION_DISMISS)
            waitForSilence()
            scheduler.cancelEverything()
        }
    }
}
