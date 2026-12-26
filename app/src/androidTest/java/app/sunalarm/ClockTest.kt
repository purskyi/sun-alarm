package app.sunalarm

import android.app.NotificationManager
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.sunalarm.alarm.AlarmReceiver
import app.sunalarm.alarm.Notifications
import app.sunalarm.alarm.RingService
import app.sunalarm.alarm.RingingScreen
import app.sunalarm.clock.ClockStore
import app.sunalarm.clock.TimerActivity
import app.sunalarm.clock.TimerControl
import app.sunalarm.clock.TimerEndedScreen
import app.sunalarm.clock.TimerNotifications
import app.sunalarm.clock.TimerReceiver
import app.sunalarm.clock.TimerService
import app.sunalarm.clock.TimerStore
import app.sunalarm.clock.momentNow
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.Countdown
import app.sunalarm.domain.Solstice
import app.sunalarm.domain.SolsticeCalculator
import app.sunalarm.domain.Stopwatch
import app.sunalarm.location.Cities
import app.sunalarm.ui.ClockScreen
import app.sunalarm.ui.StopwatchScreen
import app.sunalarm.ui.SunAlarmTheme
import app.sunalarm.ui.TimerScreen
import app.sunalarm.ui.SpecialDayOverlay
import app.sunalarm.ui.SpecialDayStore
import app.sunalarm.ui.SpecialDaysScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/** The timer beside a ringing alarm, and the clock, timer and stopwatch screens. */
@RunWith(AndroidJUnit4::class)
class ClockTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(CleanApp()).around(compose)

    private val timer = TimerControl(app)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun close() {
        scenario?.close()
        timer.deleteEverything()
        ClockStore(app).delete()
        waitUntil("the timer to be silent") { TimerService.ringing.value == null }
    }

    private fun waitForTimer() = waitUntil("the timer to ring") { TimerService.ringing.value != null }

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(8_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun text(id: Int, vararg values: Any) = app.getString(id, *values)

    private fun fireAlarm() {
        planDueNow(1)
        AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, 1))
        waitUntil("the alarm to ring") { RingService.isRinging }
    }

    private fun timerNotification() = notifications.activeNotifications
        .firstOrNull { it.id == TimerNotifications.ID_RINGING }?.notification

    @Test
    fun theTimerRingsAtItsEndAndStops() {
        timer.start(3_000)
        waitForTimer()
        waitUntil("the sound") { alarmSoundPlaying() }
        assertTrue(timerNotification()!!.fullScreenIntent != null)
        app.startService(TimerService.intent(app, TimerService.ACTION_STOP))
        waitUntil("silence") { TimerService.ringing.value == null && !alarmSoundPlaying() }
        assertNull(TimerStore(app).load())
    }

    @Test
    fun oneMoreMinuteStopsTheSoundAndRunsOn() {
        timer.start(1_000)
        waitForTimer()
        app.startService(TimerService.intent(app, TimerService.ACTION_PLUS))
        waitUntil("silence") { TimerService.ringing.value == null && !alarmSoundPlaying() }
        assertTrue(TimerStore(app).load()!!.leftMs(momentNow(app)) in 50_000..60_000)
    }

    private fun shownIds() = notifications.activeNotifications.map { it.id }.toSet()

    /** The alarm comes first: the timer waits without sound, screen or notification, and goes on afterwards. */
    @Test
    fun anAlarmSilencesTheTimerAndNotTheOtherWayRound() {
        timer.start(1_000)
        waitForTimer()
        fireAlarm()
        waitUntil("the timer to give way") { TimerService.ringing.value == null && shownIds() == setOf(Notifications.ID_RINGING) }
        waitUntil("the sound of the alarm") { alarmSoundPlaying() }
        assertTrue(RingService.isRinging)
        RingService.dismiss(app)
        waitUntil("the alarm to end") { !RingService.isRinging }
        waitUntil("the timer to go on") { TimerService.ringing.value != null && timerNotification()?.fullScreenIntent != null && alarmSoundPlaying() }
    }

    /** A grouped notification does not open the screen of the timer, so an older notice goes and comes back. */
    @Test
    fun aMissedAlarmMakesRoomForTheTimerAndComesBack() {
        fun missedShown() = notifications.activeNotifications.any { it.notification.channelId == Notifications.CHANNEL_MISSED }
        Notifications.showMissed(app, 7, java.time.Instant.now(), R.string.missed_unanswered)
        waitUntil("the missed alarm") { missedShown() }
        timer.start(1_000)
        waitForTimer()
        waitUntil("only the timer") { shownIds() == setOf(TimerNotifications.ID_RINGING) }
        // An alarm takes over. The notice stays away until both are over.
        fireAlarm()
        waitUntil("only the alarm") { shownIds() == setOf(Notifications.ID_RINGING) }
        RingService.dismiss(app)
        waitForTimer()
        app.startService(TimerService.intent(app, TimerService.ACTION_STOP))
        waitUntil("the missed alarm to come back") { TimerService.ringing.value == null && missedShown() }
    }

    /** Its notification goes when the alarm rings, but the timer itself runs on and is heard after the alarm. */
    @Test
    fun aTimerThatEndsDuringAnAlarmRingsAfterIt() {
        timer.start(6_000)
        waitUntil("the running timer") { TimerNotifications.ID_RUNNING in shownIds() }
        fireAlarm()
        waitUntil("only the alarm") { shownIds() == setOf(Notifications.ID_RINGING) }
        Thread.sleep(8_000)
        assertNull(TimerService.ringing.value)
        assertEquals(setOf(Notifications.ID_RINGING), shownIds())
        assertTrue(alarmSoundPlaying())
        RingService.dismiss(app)
        waitForTimer()
        waitUntil("the sound of the timer") { alarmSoundPlaying() }
    }

    @Test
    fun aRunningTimerShowsAgainAfterTheAlarm() {
        timer.start(60_000)
        fireAlarm()
        waitUntil("only the alarm") { shownIds() == setOf(Notifications.ID_RINGING) }
        // Changes in the meantime stay away from the alarm too.
        timer.plusMinute()
        Thread.sleep(1_000)
        assertEquals(setOf(Notifications.ID_RINGING), shownIds())
        RingService.dismiss(app)
        waitUntil("the running timer") { TimerNotifications.ID_RUNNING in shownIds() }
        assertTrue(TimerStore(app).load()!!.leftMs(momentNow(app)) in 60_000..120_000)
    }

    @Test
    fun aTimerStoppedDuringAnAlarmStaysStopped() {
        fireAlarm()
        timer.start(1_000)
        Thread.sleep(2_000)
        timer.stop()
        assertTrue("Stopping the timer stopped the alarm", RingService.isRinging)
        RingService.dismiss(app)
        waitUntil("the alarm to end") { !RingService.isRinging }
        Thread.sleep(1_500)
        assertNull(TimerService.ringing.value)
        assertFalse(TimerNotifications.ID_RUNNING in shownIds())
    }

    /** The stopwatch has no notification. It only remembers when it began. */
    @Test
    fun theStopwatchRunsOnWhileAnAlarmRings() {
        ClockStore(app).saveStopwatch(Stopwatch().start(momentNow(app)))
        fireAlarm()
        assertEquals(setOf(Notifications.ID_RINGING), shownIds())
        RingService.dismiss(app)
        waitUntil("the alarm to end") { !RingService.isRinging }
        assertTrue(ClockStore(app).loadStopwatch().elapsedMs(momentNow(app)) > 0)
    }

    @Test
    fun aClockChangeOrRestartKeepsTheTimer() {
        timer.start(60_000)
        val end = TimerStore(app).load()!!.end!!.elapsedMs
        listOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
            .forEach { TimerReceiver().onReceive(app, Intent(it)) }
        assertTrue(kotlin.math.abs(TimerStore(app).load()!!.end!!.elapsedMs - end) < 50)
    }

    @Test
    fun aTimerFromLongAgoIsReportedAndDoesNotRing() {
        val long = momentNow(app).plus(-Countdown.RING_LIMIT_MS - 60_000)
        TimerStore(app).save(Countdown(60_000, long), 60_000)
        timer.refresh()
        Thread.sleep(1_000)
        assertNull(TimerService.ringing.value)
        assertNull(TimerStore(app).load())
        assertTrue(notifications.activeNotifications.any { it.notification.channelId == TimerNotifications.CHANNEL_ENDED })
    }

    /** The shell user stands for another app. */
    @Test
    fun anotherAppCannotControlTheTimer() {
        timer.start(60_000)
        shell("am broadcast -n ${app.packageName}/${TimerReceiver::class.java.name} -a ${TimerReceiver.ACTION_STOP}")
        shell("am start-foreground-service -n ${app.packageName}/${TimerService::class.java.name} -a ${TimerService.ACTION_RING}")
        Thread.sleep(1_500)
        assertTrue(TimerStore(app).load() != null)
        assertNull(TimerService.ringing.value)
        runCatching { shell("am start -n ${app.packageName}/${TimerActivity::class.java.name}") }
        assertFalse(shell("dumpsys activity activities").contains("TimerActivity"))
    }

    @Test
    fun theTimerStartsFromTheClockScreenAndShowsOnHome() {
        saveSettings(Alarm(id = 1))
        open()
        waitFor(hasTestTag("tab_CLOCK"))
        compose.onNodeWithTag("tab_CLOCK").performClick()
        compose.onNodeWithTag("open_${text(R.string.timer)}").performScrollTo().performClick()
        listOf("1", "3", "0").forEach { compose.onNodeWithTag("key_$it").performScrollTo().performClick() }
        compose.onNodeWithText(text(R.string.start)).performClick()
        waitFor(hasText(text(R.string.pause)))
        assertEquals(90_000L, TimerStore(app).load()!!.totalMs)
        repeat(2) { scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() } }
        waitFor(hasText(text(R.string.open)))
        compose.onNodeWithTag("next_time").assertIsDisplayed()
    }

    /** Both buttons are there and work from the first moment of the animation, on every special day. */
    @Test
    fun theSpecialDayNeverCoversSnoozeAndDismiss() {
        open()
        for (kind in Solstice.entries) {
            var snoozed = 0
            show { RingingScreen(java.time.Instant.now(), 10, 60, { }, { snoozed++ }, { }, solstice = kind, playDay = true) }
            compose.onNodeWithTag("dismiss").assertIsDisplayed()
            compose.onNodeWithTag("snooze").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals("$kind", 1, snoozed) }
        }
    }

    @Test
    fun theSpecialDayGoesAwayWithATap() {
        open()
        for (day in SolsticeCalculator.following(LocalDate.now(), berlin, ZoneId.systemDefault())) {
            var ended = false
            show { SpecialDayOverlay(day, berlin) { ended = true } }
            compose.onNodeWithTag("special_day").performClick()
            compose.waitUntil(1_000) { ended }
        }
    }

    @Test
    fun aSpecialDayPlaysByItselfOnlyOnce() {
        val today = LocalDate.now()
        val store = SpecialDayStore(app, SpecialDayStore.APP)
        assertTrue(store.firstTime(today))
        assertFalse(store.firstTime(today))
        assertTrue(store.firstTime(today.plusDays(1)))
    }

    @Test
    fun theNewScreensFitEveryDisplay() {
        open()
        val now = momentNow(app)
        val cities = listOf("Tokyo", "Ho Chi Minh City", "New York").map { name -> Cities.all.first { it.name == name } }
        val watch = Stopwatch(since = now, laps = listOf(34_720, 71_050))
        val screens = mapOf<String, Pair<@Composable () -> Unit, () -> Unit>>(
            "clock" to (@Composable { ClockScreen(berlin, cities, null, 300_000, watch, { }, { }, { }, { }, { }, { }, { }, { }) } to {
                compose.onNodeWithTag("clock_time").assertIsDisplayed()
                compose.onNodeWithTag("solstice").performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("city_New York").performScrollTo().assertIsDisplayed()
            }),
            "timer_set" to (@Composable { TimerScreen(null, 300_000, { }, { }, { }, { }, { }, { }) } to {
                compose.onNodeWithText(text(R.string.start)).assertIsDisplayed()
                compose.onNodeWithTag("key_0").performScrollTo().assertIsDisplayed()
            }),
            "timer_running" to (@Composable { TimerScreen(Countdown.start(300_000, now), 300_000, { }, { }, { }, { }, { }, { }) } to {
                compose.onNodeWithText(text(R.string.pause)).assertIsDisplayed()
                compose.onNodeWithText(text(R.string.stop)).performScrollTo().assertIsDisplayed()
            }),
            "stopwatch" to (@Composable { StopwatchScreen(Stopwatch(90_000, null, watch.laps), { }, { }, { }, { }) } to {
                compose.onNodeWithTag("lap_1").performScrollTo().assertIsDisplayed()
            }),
            "timer_ended" to (@Composable { TimerEndedScreen(System.currentTimeMillis() - 12_000, { }, { }) } to {
                compose.onNodeWithTag("timer_stop").performScrollTo().assertIsDisplayed()
            }),
            "special_days" to (@Composable { SpecialDaysScreen(berlin) { } } to {
                compose.onNodeWithTag("special_day_date").assertIsDisplayed()
                compose.onAllNodes(hasTestTag("solstice"))[3].performScrollTo().assertIsDisplayed()
            }),
            "longest_day" to (@Composable {
                RingingScreen(java.time.Instant.now(), 10, 60, { }, { }, { }, solstice = Solstice.LONGEST)
            } to {
                compose.onNodeWithTag("snooze").assertIsDisplayed()
                compose.onNodeWithTag("dismiss").assertIsDisplayed()
            }),
        )
        val displays = listOf(
            DpSize(320.dp, 533.dp) to 1f, DpSize(320.dp, 533.dp) to 2f, DpSize(400.dp, 860.dp) to 1f, DpSize(400.dp, 860.dp) to 2f,
            DpSize(780.dp, 360.dp) to 1f, DpSize(780.dp, 360.dp) to 2f, DpSize(1280.dp, 800.dp) to 1f,
        )
        screens.forEach { (name, screen) ->
            displays.forEach { (size, font) ->
                show {
                    // A new key, so that no screen starts where the one before was scrolled to.
                    key(name, size, font) {
                        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size) then DeviceConfigurationOverride.FontScale(font)) { screen.first() }
                    }
                }
                runCatching(screen.second).onFailure { throw AssertionError("$name at $size, text x$font", it) }
            }
        }
    }

    private fun open() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
    }

    private fun show(content: @Composable () -> Unit) {
        scenario!!.onActivity { it.setContent { SunAlarmTheme(content = content) } }
        compose.waitForIdle()
    }
}
