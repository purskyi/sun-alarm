package app.sunalarm

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.sunalarm.alarm.AlarmReceiver
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.AlarmVolume
import app.sunalarm.alarm.EarlyNotices
import app.sunalarm.alarm.Notifications
import app.sunalarm.alarm.RingService
import app.sunalarm.data.ActiveRing
import app.sunalarm.data.AppSettings
import app.sunalarm.data.Loaded
import app.sunalarm.data.PlanStore
import app.sunalarm.data.SettingsStore
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.Pause
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.WakeCheck
import org.junit.After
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
import java.time.LocalDate
import java.time.LocalTime

/** "Are you awake?", the evening check, skipping one day, a pause, "Already up?" and raising a low volume. */
@RunWith(AndroidJUnit4::class)
class FeaturesTest {
    @get:Rule
    val clean = CleanApp()

    private val scheduler = AlarmScheduler(app)
    private val notifications = app.getSystemService(NotificationManager::class.java)

    @After
    fun restore() {
        shell("cmd notification set_dnd off")
        shell("dumpsys battery reset")
    }

    private fun send(action: String, id: Int = 1) =
        AlarmReceiver().onReceive(app, Intent(action).putExtra(AlarmReceiver.EXTRA_ID, id))

    private fun waitForRing() = waitUntil("the alarm to ring") { RingService.isRinging }

    private fun press(action: String) {
        app.startService(RingService.intent(app, action))
        waitUntil("the alarm to stop") { !RingService.isRinging }
    }

    private fun shown(channel: String): Notification? =
        notifications.activeNotifications.firstOrNull { it.notification.channelId == channel }?.notification

    // ---- Are you awake?

    private fun ringWithWakeCheck() {
        SettingsStore(app).save(AppSettings(true, berlin, alarms = listOf(Alarm(1, wakeCheck = true, vibrate = false, fadeSeconds = 0))))
        val ring = PlannedRing(LocalDate.now(), Instant.now())
        PlanStore(app).save(listOf(RingPlan(1, listOf(ring), null, false, 5, 0, check = WakeCheck.READY)))
        send(AlarmReceiver.ACTION_FIRE)
        waitForRing()
    }

    private fun waitForQuestion() = waitUntil("the question to be planned") { plans().singleOrNull()?.check == WakeCheck.ASKING }

    /** Moves the ring without an answer to now, instead of waiting eight minutes. */
    private fun nobodyAnswers() {
        PlanStore(app).save(
            plans().map { it.copy(snooze = it.snooze!!.copy(until = Instant.now(), untilElapsedMs = SystemClock.elapsedRealtime())) },
        )
        send(AlarmReceiver.ACTION_FIRE)
    }

    @Test
    fun withoutAnAnswerTheAlarmRingsOnceMore() {
        ringWithWakeCheck()
        press(RingService.ACTION_DISMISS)
        waitForQuestion()
        val wait = Duration.between(Instant.now(), plans().single().snooze!!.until).seconds
        assertTrue("Rings again after $wait s", wait in 465..480)
        assertEquals(1, scheduler.waitingForAnswer())
        send(AlarmReceiver.ACTION_ASK)
        waitUntil("the question") { shown(Notifications.CHANNEL_QUESTION) != null }
        nobodyAnswers()
        waitForRing()
        waitUntil("the question to go away") { shown(Notifications.CHANNEL_QUESTION) == null }
        press(RingService.ACTION_DISMISS)
        Thread.sleep(1_000)
        assertNull("It would ring for ever", plans().single().snooze)
        assertNull(scheduler.waitingForAnswer())
    }

    @Test
    fun theAnswerCancelsTheSecondRingAndKeepsTomorrow() {
        ringWithWakeCheck()
        press(RingService.ACTION_DISMISS)
        waitForQuestion()
        send(AlarmReceiver.ACTION_ASK)
        waitUntil("the question") { shown(Notifications.CHANNEL_QUESTION) != null }
        val question = shown(Notifications.CHANNEL_QUESTION)!!
        assertEquals(listOf(app.getString(R.string.awake_yes)), question.actions.map { it.title.toString() })
        assertTrue(question.contentIntent.isImmutable && question.actions.single().actionIntent.isImmutable)
        // The real button, through the system.
        question.actions.single().actionIntent.send()
        waitUntil("the answer") { plans().single().snooze == null }
        waitUntil("the question to go away") { shown(Notifications.CHANNEL_QUESTION) == null }
        assertTrue(scheduler.isArmed(1))
        assertTrue(plans().single().rings.first().trigger > Instant.now())
        send(AlarmReceiver.ACTION_FIRE)
        Thread.sleep(1_500)
        assertFalse(RingService.isRinging)
    }

    @Test
    fun snoozeKeepsTheQuestionForLater() {
        ringWithWakeCheck()
        press(RingService.ACTION_SNOOZE)
        assertNull(scheduler.waitingForAnswer())
        nobodyAnswers()
        waitForRing()
        press(RingService.ACTION_DISMISS)
        waitForQuestion()
    }

    @Test
    fun anAnswerWithoutAQuestionDoesNotTouchASnooze() {
        planDueNow(1)
        send(AlarmReceiver.ACTION_FIRE)
        waitForRing()
        press(RingService.ACTION_SNOOZE)
        send(AlarmReceiver.ACTION_AWAKE)
        send(AlarmReceiver.ACTION_ASK)
        assertNotNull(plans().single().snooze)
        assertNull(shown(Notifications.CHANNEL_QUESTION))
    }

    // ---- Evening check

    private fun runEveningCheck(settings: AppSettings = AppSettings(true, berlin, alarms = listOf(Alarm(1)))) {
        notifications.cancelAll()
        SettingsStore(app).save(settings)
        scheduler.rescheduleAll()
        send(AlarmReceiver.ACTION_EVENING, 0)
        Thread.sleep(700)
    }

    @Test
    fun theEveningCheckSpeaksOnlyWhenSomethingIsWrong() {
        shell("cmd appops set --uid ${app.packageName} USE_FULL_SCREEN_INTENT allow")
        shell("dumpsys battery unplug")
        shell("dumpsys battery set level 80")
        runEveningCheck()
        assertNull(shown(Notifications.CHANNEL_EVENING)?.extras?.getCharSequence(Notification.EXTRA_TEXT))

        silenceAlarmStream()
        runEveningCheck()
        val text = shown(Notifications.CHANNEL_EVENING)?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.contains(app.getString(R.string.health_volume)))

        runEveningCheck(AppSettings(true, berlin, alarms = listOf(Alarm(1)), eveningCheck = false))
        assertNull(shown(Notifications.CHANNEL_EVENING))
        runEveningCheck(AppSettings(true, berlin, alarms = listOf(Alarm(1, enabled = false))))
        assertNull(shown(Notifications.CHANNEL_EVENING))
    }

    @Test
    fun theEveningCheckWarnsAboutALowBatteryOnlyWithoutACharger() {
        shell("dumpsys battery unplug")
        shell("dumpsys battery set level 12")
        Thread.sleep(1_500)
        runEveningCheck()
        val text = shown(Notifications.CHANNEL_EVENING)?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.contains(app.getString(R.string.evening_battery, 12)))
        shell("dumpsys battery set ac 1")
        shell("dumpsys battery set status 2")
        Thread.sleep(1_500)
        runEveningCheck()
        assertFalse(shown(Notifications.CHANNEL_EVENING)?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString().contains("12"))
    }

    // ---- Skip one day

    @Test
    fun aSkippedDayIsNotPlannedAndTheNextOneIs() {
        saveSettings(Alarm(1))
        scheduler.rescheduleAll()
        val before = plans().single().rings
        saveSettings(Alarm(1, skipDate = before.first().date))
        scheduler.onAlarmChanged(1)
        assertEquals(before[1], plans().single().rings.first())
        assertEquals(RingPlan.RINGS_KEPT, plans().single().rings.size)
        assertTrue(scheduler.isArmed(1))
        val next = app.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock
        assertEquals(before[1].trigger.toEpochMilli(), next.triggerTime)
    }

    // ---- Pause between two dates

    @Test
    fun aPauseMovesThePhonesNextAlarmAndEndsByItself() {
        val today = LocalDate.now()
        val pause = Pause.create(today, today.plusDays(20))!!
        SettingsStore(app).save(AppSettings(true, berlin, alarms = listOf(Alarm(1)), pause = pause))
        scheduler.rescheduleAll()
        assertEquals(today.plusDays(21), plans().single().rings.first().date)
        val next = app.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock
        assertEquals(plans().single().rings.first().trigger.toEpochMilli(), next.triggerTime)
        assertTrue(scheduler.isArmed(1))
    }

    // ---- "Already up?"

    private fun saveSoonWithNotice() {
        val soon = LocalTime.now().plusMinutes(40).withSecond(0).withNano(0)
        SettingsStore(app).save(AppSettings(true, null, soon, listOf(Alarm(1)), earlyNotice = true))
        scheduler.rescheduleAll()
        send(AlarmReceiver.ACTION_EARLY)
    }

    private fun answer(action: String, date: LocalDate) =
        AlarmReceiver().onReceive(app, AlarmReceiver.dayIntent(app, action, 1, date))

    @Test
    fun theEarlyNoticeIsSilentAndSkipsOnlyItsRing() {
        saveSoonWithNotice()
        waitUntil("the notice") { shown(EarlyNotices.CHANNEL) != null }
        assertEquals(NotificationManager.IMPORTANCE_LOW, notifications.getNotificationChannel(EarlyNotices.CHANNEL).importance)
        assertTrue(shown(EarlyNotices.CHANNEL)!!.actions.single().isAuthenticationRequired)

        val ring = plans().single().rings.first()
        answer(AlarmReceiver.ACTION_SKIP, ring.date)
        waitUntil("the saved skip") { SettingsStore(app).load().let { (it as Loaded.Value).value.alarms.single().skipDate == ring.date } }
        waitUntil("the next day") { plans().single().rings.first().date == ring.date.plusDays(1) }
        assertTrue(scheduler.isArmed(1))

        answer(AlarmReceiver.ACTION_UNDO_SKIP, ring.date)
        waitUntil("the ring is back") { plans().single().rings.first() == ring }
    }

    @Test
    fun anOldNoticeCannotSkipAnotherDay() {
        saveSoonWithNotice()
        val before = plans().single().rings
        answer(AlarmReceiver.ACTION_SKIP, before.first().date.minusDays(1))
        Thread.sleep(1_000)
        assertEquals(before, plans().single().rings)
    }

    // ---- Raise a low volume

    private val volume get() = audio.getStreamVolume(AudioManager.STREAM_ALARM)

    private fun ringLoud() {
        SettingsStore(app).save(AppSettings(true, berlin, alarms = listOf(Alarm(1, fadeSeconds = 0)), loud = true))
        PlanStore(app).save(listOf(RingPlan(1, listOf(PlannedRing(LocalDate.now(), Instant.now())), null, false, 5, 0, loud = true)))
        send(AlarmReceiver.ACTION_FIRE)
        waitForRing()
    }

    @Test
    fun aLowVolumeGoesUpWhileRingingAndBackAfterwards() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0)
        ringLoud()
        assertEquals(AlarmVolume.goodLevel(audio), volume)
        press(RingService.ACTION_DISMISS)
        waitUntil("the old volume") { volume == 1 }
    }

    @Test
    fun aHighVolumeAndAVolumeSetByThePersonAreKept() {
        val most = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, most, 0)
        ringLoud()
        assertEquals(most, volume)
        press(RingService.ACTION_DISMISS)
        assertEquals(most, volume)

        audio.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0)
        ringLoud()
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 2, 0)
        press(RingService.ACTION_DISMISS)
        Thread.sleep(500)
        assertEquals(2, volume)
    }

    @Test
    fun theOldVolumeComesBackEvenAfterTheAppWasKilled() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, AlarmVolume.goodLevel(audio), 0)
        saveSettings(Alarm(1, fadeSeconds = 0))
        PlanStore(app).saveActive(ActiveRing(listOf(1), Instant.now().minusSeconds(60), 10, 0, volumeBefore = 1))
        AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_GUARD))
        waitForRing()
        press(RingService.ACTION_DISMISS)
        waitUntil("the old volume") { volume == 1 }
    }
}
