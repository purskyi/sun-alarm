package app.sunalarm

import android.app.NotificationManager
import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.sunalarm.alarm.AlarmReceiver
import app.sunalarm.alarm.Notifications
import app.sunalarm.alarm.RingService
import app.sunalarm.data.ActiveRing
import app.sunalarm.data.Loaded
import app.sunalarm.data.PlanStore
import app.sunalarm.data.SettingsStore
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.Place
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.Snooze
import app.sunalarm.domain.WakeCheck
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/** Private data must stay private, also at awkward moments. */
@RunWith(AndroidJUnit4::class)
class PrivacyTest {
    @get:Rule
    val clean = CleanApp()

    private var screen: ActivityScenario<MainActivity>? = null

    @After
    fun removeTestProvider() {
        screen?.close()
        shell("cmd location providers remove-test-provider fused")
        shell("cmd appops set com.android.shell android:mock_location default")
    }

    /** Shows that the simulated position really reaches the app. Without this the next test could pass for nothing. */
    @Test
    fun aPositionIsSavedWhenNothingIsDeleted() {
        val model = searchingModel()
        sendPosition()
        waitUntil("the position to be saved") { model.state.value.settings.place?.source == Place.Source.DEVICE }
        assertTrue(SettingsStore(app).load() is Loaded.Value)
    }

    /** Finding a position can take 25 seconds. If it arrives after "Delete all my data", it must not be saved. */
    @Test
    fun aPositionThatArrivesAfterDeletingIsNotSaved() {
        val model = searchingModel()
        onMain { model.deleteAllData() }
        waitUntil("the data to be deleted") { SettingsStore(app).load() == Loaded.Missing && !model.state.value.settings.setupDone }
        sendPosition()
        Thread.sleep(4_000)
        assertEquals(null, model.state.value.settings.place)
        assertEquals(Loaded.Missing, SettingsStore(app).load())
    }

    private fun searchingModel(): AppViewModel {
        saveSettings(Alarm(id = 1))
        shell("cmd location set-location-enabled true")
        shell("cmd appops set com.android.shell android:mock_location allow")
        shell("cmd location providers add-test-provider fused")
        shell("cmd location providers set-test-provider-enabled fused true")
        // Android gives a position only to an app that is open on the screen.
        lateinit var model: AppViewModel
        screen = ActivityScenario.launch(MainActivity::class.java).onActivity { model = ViewModelProvider(it)[AppViewModel::class.java] }
        waitUntil("the settings") { model.state.value.loaded }
        onMain { model.locate() }
        waitUntil("the search for a position") { model.state.value.locating }
        Thread.sleep(1_000)
        assertTrue("The search ended too early", model.state.value.locating)
        return model
    }

    private fun sendPosition() {
        shell("cmd location providers set-test-provider-location fused --location 48.21,16.37 --accuracy 100")
    }
    @Test
    fun theAddressOfAMissingSoundIsNotLogged() {
        shell("logcat -c")
        planDueNow(1, sound = "content://media/external/audio/media/99999998")
        AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, 1))
        waitUntil("the bundled sound") { alarmSoundPlaying() }
        val own = shell("logcat -d --pid=${android.os.Process.myPid()}")
        val leaks = own.lines().filter { "99999998" in it }
        assertTrue(leaks.take(3).joinToString("\n"), leaks.isEmpty())
    }

    /** Without an unlock, the lock screen allows only Snooze and Dismiss. */
    @Test
    fun theAwakeAnswerNeedsAnUnlock() {
        Notifications.showQuestion(app, 1, Instant.now())
        val manager = app.getSystemService(NotificationManager::class.java)
        waitUntil("the question") { manager.activeNotifications.isNotEmpty() }
        val question = manager.activeNotifications.single().notification
        assertTrue(question.actions.single().isAuthenticationRequired)
        assertTrue(question.contentIntent.isActivity)
    }

    /** The shell user stands for another app. */
    @Test
    fun anotherAppCannotAnswerContinueOrRepeatAnAlarm() {
        saveSettings(Alarm(id = 1, wakeCheck = true))
        val later = Snooze(Instant.now().plusSeconds(400), android.os.SystemClock.elapsedRealtime() + 400_000, -1)
        val store = PlanStore(app)
        store.save(listOf(RingPlan(1, emptyList(), null, true, 5, 0, snooze = later, check = WakeCheck.ASKING)))
        store.saveActive(ActiveRing(listOf(1), Instant.now(), 5, 0))
        listOf(
            AlarmReceiver.ACTION_AWAKE, AlarmReceiver.ACTION_GUARD, AlarmReceiver.ACTION_FIRE, AlarmReceiver.ACTION_FIRE_AGAIN,
            AlarmReceiver.ACTION_ASK, AlarmReceiver.ACTION_EVENING,
        ).forEach { shell("am broadcast -n ${app.packageName}/${AlarmReceiver::class.java.name} -a $it --ei alarm_id 1") }
        Thread.sleep(1_500)
        assertFalse(RingService.isRinging)
        assertEquals(WakeCheck.ASKING, plans().single { it.alarmId == 1 }.check)
        // The same intents work from inside, so the test would notice if Android let them through.
        AlarmReceiver().onReceive(app, Intent(AlarmReceiver.ACTION_AWAKE).putExtra(AlarmReceiver.EXTRA_ID, 1))
        assertEquals(WakeCheck.DONE, plans().single { it.alarmId == 1 }.check)
        store.saveActive(null)
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }
}
