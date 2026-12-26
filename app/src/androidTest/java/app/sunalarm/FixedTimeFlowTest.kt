package app.sunalarm

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.sunalarm.alarm.AlarmReceiver
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.Notifications
import app.sunalarm.alarm.RingService
import app.sunalarm.data.PlanStore
import app.sunalarm.data.SettingsStore
import app.sunalarm.data.valueOrNull
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.Promise
import app.sunalarm.domain.RingPlan
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Alarms at a chosen time, once or on repeat days, and several alarms that meet. */
@RunWith(AndroidJUnit4::class)
class FixedTimeFlowTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(CleanApp()).around(compose)

    private val scheduler = AlarmScheduler(app)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun close() {
        scenario?.close()
    }

    private fun fire(id: Int) =
        AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, id))

    private fun command(action: String) = app.startService(RingService.intent(app, action))

    private fun waitForSilence() = waitUntil("the alarm to stop") { !RingService.isRinging && !alarmSoundPlaying() }

    /** An alarm for the minute that is running now, with a plan that is due. */
    private fun onceDueNow(id: Int, label: String? = null): Alarm {
        val minute = Instant.now().truncatedTo(ChronoUnit.MINUTES).atZone(ZoneId.systemDefault())
        return Alarm(
            id, days = emptySet(), vibrate = false, snoozeMinutes = 5, fadeSeconds = 0, fixedTime = minute.toLocalTime(),
            onceDate = minute.toLocalDate(), label = label,
        )
    }

    private fun plan(alarm: Alarm) {
        saveSettings(alarm)
        val ring = PlannedRing(alarm.onceDate!!, alarm.onceDate!!.atTime(alarm.fixedTime).atZone(ZoneId.systemDefault()).toInstant())
        PlanStore(app).save(listOf(RingPlan(alarm.id, listOf(ring), null, false, 5, 0, once = true)))
    }

    @Test
    fun aOneTimeAlarmRingsSnoozesAndThenStaysOff() {
        plan(onceDueNow(1, "Train"))
        fire(1)
        waitUntil("the notification") { notifications.activeNotifications.any { it.id == Notifications.ID_RINGING } }
        val shown = notifications.activeNotifications.first { it.id == Notifications.ID_RINGING }.notification
        assertEquals("Train", shown.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        // The notification is there a moment before the sound.
        waitUntil("the ring") { RingService.isRinging }
        command(RingService.ACTION_SNOOZE)
        waitForSilence()
        assertEquals(setOf(1), scheduler.upcoming().snoozed)
        PlanStore(app).save(
            plans().map { it.copy(snooze = it.snooze!!.copy(until = Instant.now(), untilElapsedMs = SystemClock.elapsedRealtime())) },
        )
        fire(1)
        waitUntil("the ring after the snooze") { RingService.isRinging }
        command(RingService.ACTION_DISMISS)
        waitForSilence()
        repeat(3) { fire(1) }
        Thread.sleep(1_500)
        assertFalse(RingService.isRinging)
        assertFalse("A system alarm is left", scheduler.isArmed(1))
        assertTrue(plans().single().rings.isEmpty())
    }

    /** The phone delivers the alarm 40 minutes late. It then already counts as off, and still has to ring once. */
    @Test
    fun aLateOneTimeAlarmRingsOnce() {
        val late = Duration.ofMinutes(40)
        val minute = (Instant.now() - late).truncatedTo(ChronoUnit.MINUTES).atZone(ZoneId.systemDefault())
        val alarm = onceDueNow(1).copy(fixedTime = minute.toLocalTime(), onceDate = minute.toLocalDate())
        plan(alarm)
        val ring = plans().single().rings.single()
        val boot = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1)
        val promise = Promise(ring.trigger, SystemClock.elapsedRealtime() - Duration.between(ring.trigger, Instant.now()).toMillis(), boot)
        val fireLate = { AlarmReceiver().onReceive(app, AlarmReceiver.fireIntent(app, 1, ring, promise)) }
        // The app was opened in the meantime, so the ring is missing from the plan.
        scheduler.rescheduleAll()
        assertTrue(plans().single().rings.isEmpty())
        fireLate()
        waitUntil("the late alarm") { RingService.isRinging && alarmSoundPlaying() }
        command(RingService.ACTION_DISMISS)
        waitForSilence()
        fireLate()
        Thread.sleep(1_500)
        assertFalse("It rang twice", RingService.isRinging)
    }

    @Test
    fun snoozeBelongsToEveryAlarmThatRings() {
        planDueNow(1, 2)
        fire(1)
        fire(2)
        waitUntil("both alarms") { RingService.ring.value?.alarmIds?.size == 2 }
        command(RingService.ACTION_SNOOZE)
        waitForSilence()
        assertEquals(setOf(1, 2), scheduler.upcoming().snoozed)
    }

    @Test
    fun snoozeStillWorksAfterTheFirstOfTwoWasDeleted() {
        planDueNow(1, 2)
        fire(1)
        fire(2)
        waitUntil("both alarms") { RingService.ring.value?.alarmIds?.size == 2 }
        saveSettings(Alarm(2))
        scheduler.onAlarmChanged(1)
        RingService.remove(app, 1)
        waitUntil("one alarm") { RingService.ring.value?.alarmIds == listOf(2) }
        assertEquals(listOf(2), PlanStore(app).loadActive()?.alarmIds)
        command(RingService.ACTION_SNOOZE)
        waitForSilence()
        scheduler.rescheduleAll()
        assertNotNull(plans().single { it.alarmId == 2 }.snooze)
    }

    @Test
    fun anAlarmThatStartsWhileAnotherIsDismissedStillRings() {
        repeat(5) { round ->
            planDueNow(1, 2)
            fire(1)
            waitUntil("the first alarm") { RingService.isRinging }
            command(RingService.ACTION_DISMISS)
            fire(2)
            waitUntil("the second alarm in round $round", 5) { RingService.ring.value?.alarmIds == listOf(2) }
            command(RingService.ACTION_DISMISS)
            waitForSilence()
        }
    }

    // ---- Screens

    private fun text(id: Int) = app.getString(id)

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(8_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun alarms() = checkNotNull(SettingsStore(app).load().valueOrNull()).alarms

    @Test
    fun addingAOneTimeAlarmWithALabel() {
        saveSettings(Alarm(1))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor(hasText(text(R.string.add_alarm)))
        compose.onNodeWithText(text(R.string.add_alarm)).performClick()
        compose.onNodeWithTag("at_a_time").performScrollTo().performClick()
        val locale = app.resources.configuration.locales[0]
        DayOfWeek.entries.forEach {
            compose.onNodeWithContentDescription(it.getDisplayName(java.time.format.TextStyle.FULL, locale)).performScrollTo().performClick()
        }
        compose.onNodeWithTag("rings_once").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("label").performScrollTo().performClick()
        waitFor(hasTestTag("label_text"))
        compose.onNodeWithTag("label_text").performTextInput("Airport")
        compose.onNodeWithText(text(R.string.ok)).performClick()
        compose.onNodeWithText(text(R.string.save)).performClick()
        waitUntil("the new alarm") { alarms().size == 2 }
        val saved = alarms().last()
        assertTrue(saved.isOnce && saved.enabled && saved.label == "Airport" && saved.fixedTime == LocalTime.of(7, 0))
        waitUntil("the plan") { plans().any { it.alarmId == saved.id && it.once && it.rings.size == 1 } }
        waitFor(hasTestTag("alarm_${saved.id}"))

        // Off and on again with the switch.
        val switch = hasContentDescription("Airport", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)
        compose.onNode(switch).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitUntil("switched off") { !alarms().last().enabled && !scheduler.isArmed(saved.id) }
        compose.onNode(switch).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitUntil("switched on") { alarms().last().enabled && scheduler.isArmed(saved.id) }
    }
}
