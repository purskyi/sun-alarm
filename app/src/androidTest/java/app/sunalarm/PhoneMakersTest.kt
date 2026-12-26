package app.sunalarm

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.sunalarm.alarm.AlarmReceiver
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.RingService
import app.sunalarm.data.AppSettings
import app.sunalarm.data.PhoneLogStore
import app.sunalarm.data.PlanStore
import app.sunalarm.data.SettingsStore
import app.sunalarm.data.valueOrNull
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.Promise
import app.sunalarm.domain.RingPlan
import app.sunalarm.health.Fix
import app.sunalarm.health.HealthCheck
import app.sunalarm.health.PhoneMaker
import app.sunalarm.ui.PhoneStepsScreen
import app.sunalarm.ui.SetupScreen
import app.sunalarm.ui.SunAlarmTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** Phones that deliver alarms late or throw them away, and the steps for their settings. */
@RunWith(AndroidJUnit4::class)
class PhoneMakersTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(CleanApp()).around(compose)

    private var scenario: ActivityScenario<MainActivity>? = null
    private val today get() = LocalDate.now()

    @After
    fun close() {
        scenario?.close()
    }

    private fun boot() = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1)

    /** Delivers a system alarm that was due [late] ago. */
    private fun fireLate(id: Int, late: Duration, bootCount: Int = boot(), clockMoved: Duration = Duration.ZERO) {
        val at = Instant.now() - late
        val promise = Promise(at, SystemClock.elapsedRealtime() - (late - clockMoved).toMillis(), bootCount)
        AlarmReceiver().onReceive(app, AlarmReceiver.fireIntent(app, id, PlannedRing(today, at), promise))
    }

    private fun planAt(id: Int, at: Instant) = RingPlan(id, listOf(PlannedRing(today, at)), null, false, 5, 0)

    private fun texts() = app.getSystemService(NotificationManager::class.java).activeNotifications
        .map { it.notification.extras.getCharSequence("android.text").toString() }

    @Test
    fun anAlarmThatThePhoneDelivers40MinutesLateRingsAndSaysSo() {
        saveSettings(Alarm(1, fadeSeconds = 0))
        PlanStore(app).save(listOf(planAt(1, Instant.now().minusSeconds(2_400))))
        fireLate(1, Duration.ofMinutes(40))
        waitUntil("the alarm to ring") { RingService.isRinging && alarmSoundPlaying() }
        assertFalse("Beside the ringing alarm", texts().any { "40 min late" in it })
        RingService.dismiss(app)
        waitUntil("the text about the delay") { texts().any { "40 min late" in it } }
        assertEquals(listOf(40L), PhoneLogStore(app).load().delays.map { it / 60 })
        assertFalse(HealthCheck(app).run(checkNotNull(settingsNow())).single { it.title == R.string.health_last }.ok)
    }

    @Test
    fun aSecondLateAlarmIsNotLostBehindTheFirst() {
        saveSettings(Alarm(1, fadeSeconds = 0), Alarm(2, fadeSeconds = 0))
        PlanStore(app).save(listOf(planAt(1, Instant.now().minusSeconds(3_000)), planAt(2, Instant.now().minusSeconds(2_400))))
        fireLate(1, Duration.ofMinutes(50))
        // The first one has already moved the second one to the next day, but its own system alarm brings it back.
        fireLate(2, Duration.ofMinutes(40))
        waitUntil("both alarms") { RingService.ring.value?.alarmIds?.toSet() == setOf(1, 2) }
    }

    @Test
    fun aRestartOrAChangedClockStillMeansMissed() {
        saveSettings(Alarm(1, fadeSeconds = 0))
        for (case in 1..3) {
            PlanStore(app).save(listOf(planAt(1, Instant.now().minusSeconds(if (case == 3) 12_000 else 2_400))))
            when (case) {
                1 -> fireLate(1, Duration.ofMinutes(40), bootCount = boot() - 1)
                2 -> fireLate(1, Duration.ofMinutes(40), clockMoved = Duration.ofMinutes(60))
                else -> fireLate(1, Duration.ofMinutes(200))
            }
            Thread.sleep(1_500)
            assertFalse("Case $case", RingService.isRinging)
            waitUntil("the missed alarm, case $case") { texts().any { "did not ring" in it } }
            app.getSystemService(NotificationManager::class.java).cancelAll()
        }
        // Only the last one was the phone's fault, so only that one is remembered.
        assertEquals(1, PhoneLogStore(app).load().delays.size)
    }

    @Test
    fun aLostSystemAlarmIsNoticedAndSetAgain() {
        saveSettings(Alarm(1))
        val scheduler = AlarmScheduler(app)
        scheduler.rescheduleAll()
        assertFalse(scheduler.systemAlarmIsLost())
        // The same as a battery manager that cancels it behind the back of the app.
        val pending = android.app.PendingIntent.getBroadcast(
            app, 2, AlarmReceiver.fireIntent(app, 1, null), android.app.PendingIntent.FLAG_NO_CREATE or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        app.getSystemService(AlarmManager::class.java).cancel(checkNotNull(pending))
        assertTrue(scheduler.systemAlarmIsLost())
        scheduler.rescheduleAll()
        assertFalse(scheduler.systemAlarmIsLost())
    }

    /** With a full storage the app can forget that an alarm was turned off. Another alarm must not bring it back. */
    @Test
    fun anAlarmOnTimeDoesNotBringBackAnOldOne() {
        saveSettings(Alarm(1, fadeSeconds = 0), Alarm(2, fadeSeconds = 0))
        PlanStore(app).save(listOf(planAt(1, Instant.now().minusSeconds(9_000)), planAt(2, Instant.now())))
        fireLate(2, Duration.ZERO)
        waitUntil("the alarm to ring") { RingService.isRinging }
        repeat(35) {
            Thread.sleep(200)
            assertEquals(listOf(2), RingService.ring.value?.alarmIds)
        }
    }

    @Test
    fun homeSaysThatAnAlarmWasLostUntilItIsChecked() {
        assumeTrue("Just started", SystemClock.elapsedRealtime() > 200_000)
        saveSettings(Alarm(1))
        PlanStore(app).save(listOf(planAt(1, Instant.now().plusSeconds(3_600))))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor(text(R.string.lost_banner))
        compose.onNodeWithText(text(R.string.check)).performClick()
        waitFor(text(R.string.phone_steps_intro))
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor(text(R.string.add_alarm))
        compose.onNodeWithText(text(R.string.lost_banner)).assertDoesNotExist()
    }

    @Test
    fun deletingAllDataRemovesTheDelays() {
        PhoneLogStore(app).addDelay(Duration.ofMinutes(3))
        AlarmScheduler(app).cancelEverything()
        assertEquals(emptyList<Long>(), PhoneLogStore(app).load().delays)
    }

    /** On a phone without the maker's screens the way out has to exist. */
    @Test
    fun everyFixButtonOpensSomething() {
        val fixes = HealthCheck(app).run(checkNotNull(settingsNow() ?: AppSettings())).mapNotNull { (it.fix as? Fix.Open)?.intent }
        (fixes + PhoneMaker.appInfo(app.packageName)).forEach { assertTrue("$it", canOpen(it)) }
        if (PhoneMaker.of(Build.MANUFACTURER) == PhoneMaker.OTHER) {
            PhoneMaker.entries.flatMap { it.screens(app.packageName) }.forEach { assertFalse("${it.intent}", canOpen(it.intent)) }
        }
    }

    private fun canOpen(intent: Intent) = app.packageManager.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0)) != null

    @Test
    fun theStepsForAnotherPhoneCanBePicked() {
        show { PhoneStepsScreen(PhoneMaker.SAMSUNG, { }, { }, { }) }
        compose.onNodeWithText(text(R.string.open_never_sleeping)).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("maker_XIAOMI").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.maker_xiaomi)).performScrollTo().assertIsDisplayed()
        // Xiaomi's own screens cannot exist on a Samsung.
        compose.onNodeWithText(text(R.string.open_autostart)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.open_app_info)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun setupHasAThirdStepOnlyWhereTheMakerStopsApps() {
        var finished = 0
        show { SetupScreen(berlin, false, { }, { _, _, _, _ -> true }, { finished++ }, PhoneMaker.XIAOMI) }
        compose.onNodeWithText(text(R.string.next)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.keep_it)).assertDoesNotExist()
        // "Not now" stands there as long as a permission is missing.
        compose.onNode(hasText(text(R.string.next)) or hasText(text(R.string.not_now))).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.open_autostart)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.next)).performScrollTo().performClick()
        compose.onNodeWithTag("first_alarm").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.keep_it)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, finished) }
    }

    @Test
    fun theStepsOpenFromTheHealthCheck() {
        saveSettings(Alarm(1))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor(text(R.string.settings))
        compose.onNodeWithText(text(R.string.settings)).performClick()
        compose.onNodeWithText(text(R.string.check)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.phone_steps_open)).performScrollTo().performClick()
        waitFor(text(R.string.phone_steps_intro))
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(8_000) { compose.onAllNodes(hasTestTag("health_${R.string.health_next}")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun settingsNow() = SettingsStore(app).load().valueOrNull()

    private fun text(id: Int) = app.getString(id)

    private fun waitFor(text: String) =
        compose.waitUntil(8_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario!!.onActivity { activity -> activity.setContent { SunAlarmTheme { content() } } }
        compose.waitForIdle()
    }
}
