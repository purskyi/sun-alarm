package app.sunalarm

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.util.SizeF
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.sunalarm.alarm.AlarmReceiver
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.RingService
import app.sunalarm.data.PlanStore
import app.sunalarm.domain.Alarm
import app.sunalarm.ui.formatTime
import app.sunalarm.widget.NextRing
import app.sunalarm.widget.NextSunrise
import app.sunalarm.widget.SunWidget
import app.sunalarm.widget.WidgetFacts
import app.sunalarm.widget.WidgetViews
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The widget on a real home screen host, in its own process. This test plays the launcher. */
@RunWith(AndroidJUnit4::class)
class WidgetTest {
    @get:Rule
    val clean = CleanApp()

    private val manager = AppWidgetManager.getInstance(app)
    private var host: AppWidgetHost? = null

    @After
    fun removeWidgets() {
        host?.deleteHost()
        shell("appwidget revokebind --package ${app.packageName} --user 0")
    }

    private fun <T> onMain(action: () -> T): T {
        var result: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(action) }
        return result!!.getOrThrow()
    }

    /** Puts the widget on a home screen, as a launcher does. */
    private fun addWidget(vararg sizes: SizeF = arrayOf(SizeF(320f, 150f), SizeF(600f, 90f))): AppWidgetHostView {
        shell("appwidget grantbind --package ${app.packageName} --user 0")
        val host = AppWidgetHost(app, 77).also { this.host = it }
        val id = host.allocateAppWidgetId()
        val options = Bundle().apply { putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, ArrayList(sizes.toList())) }
        assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(app, SunWidget::class.java), options))
        return onMain {
            host.startListening()
            host.createView(app, id, manager.getAppWidgetInfo(id))
        }
    }

    private fun AppWidgetHostView.spoken(): String =
        onMain { findViewById<View>(android.R.id.background)?.contentDescription?.toString().orEmpty() }

    /** The time that Home shows. */
    private fun nextRingText(): String {
        val upcoming = AlarmScheduler(app).upcoming()
        return formatTime(app, (upcoming.rings.values.map { it.trigger } + listOfNotNull(upcoming.again)).min(), ZoneId.systemDefault())
    }

    private fun waitFor(view: AppWidgetHostView, text: String) = waitUntil("the widget to say $text", 60) { view.spoken().contains(text) }

    @Test
    fun followsEveryChangeOfTheAlarm() {
        val scheduler = AlarmScheduler(app)
        saveSettings(Alarm(id = 1, offsetMinutes = -30))
        scheduler.rescheduleAll()
        val view = addWidget()
        waitFor(view, nextRingText())
        val before = plans().single().rings

        // Edited
        saveSettings(Alarm(id = 1, offsetMinutes = 95))
        scheduler.onAlarmChanged(1)
        assertFalse(before.first().trigger == plans().single().rings.first().trigger)
        waitFor(view, nextRingText())

        // Switched off, and then everything deleted
        saveSettings(Alarm(id = 1, enabled = false))
        scheduler.onAlarmChanged(1)
        waitFor(view, app.getString(R.string.no_alarm_on))
        scheduler.cancelEverything()
        waitFor(view, app.getString(R.string.no_place))
    }

    /** A snooze, the question "Are you awake?" and the answer. Whatever Home says is next, the widget says too. */
    @Test
    fun showsTheSameTimeAsHome() {
        val scheduler = AlarmScheduler(app)
        // Only on a day some time away, so that the snooze always comes first.
        val day = LocalDate.now().plusDays(3)
        saveSettings(Alarm(id = 1, days = setOf(day.dayOfWeek), wakeCheck = true))
        scheduler.rescheduleAll()
        val view = addWidget()
        val ordinary = nextRingText()
        waitFor(view, dayOfMonth(day))
        waitFor(view, ordinary)

        scheduler.snooze(1, 10)
        val snoozed = nextRingText()
        waitFor(view, snoozed)
        assertTrue(view.spoken(), view.spoken().contains(app.getString(R.string.rings_again)))

        scheduler.startWakeCheck(listOf(1))
        assertEquals(1, scheduler.waitingForAnswer())
        waitFor(view, nextRingText())
        assertTrue(view.spoken(), view.spoken().contains(app.getString(R.string.rings_again)))

        scheduler.confirmAwake(1)
        assertEquals(ordinary, nextRingText())
        waitFor(view, dayOfMonth(day))
        waitFor(view, ordinary)
    }

    /** The alarm really rings, is snoozed, rings again and is dismissed, all with the widget on the home screen. */
    @Test
    fun followsARealRing() {
        planDueNow(1)
        val view = addWidget()
        waitFor(view, nextRingText())
        fire()
        waitUntil("the alarm to ring") { RingService.isRinging }
        waitUntil("the sound") { alarmSoundPlaying() }

        app.startService(RingService.intent(app, RingService.ACTION_SNOOZE))
        waitUntil("the snooze") { !RingService.isRinging && plans().single().snooze != null }
        waitFor(view, app.getString(R.string.rings_again))
        waitFor(view, nextRingText())

        // Bring the snooze forward to now instead of waiting five minutes.
        PlanStore(app).save(
            plans().map { it.copy(snooze = it.snooze!!.copy(until = Instant.now(), untilElapsedMs = SystemClock.elapsedRealtime())) },
        )
        fire()
        waitUntil("the second ring") { RingService.isRinging }
        app.startService(RingService.intent(app, RingService.ACTION_DISMISS))
        waitUntil("the alarm to stop") { !RingService.isRinging && !alarmSoundPlaying() }
        waitUntil("the widget to forget the snooze", 60) { !view.spoken().contains(app.getString(R.string.rings_again)) }
        waitFor(view, dayOfMonth(plans().single().let { plan -> plan.rings.first { it.date != plan.handledDate }.date }))
        waitFor(view, nextRingText())
        assertTrue(AlarmScheduler(app).isArmed(1))
    }

    private fun fire() = AlarmReceiver().onReceive(
        app, Intent(AlarmReceiver.ACTION_FIRE).putExtra(AlarmReceiver.EXTRA_ID, 1),
    )

    @Test
    fun aSkippedRingMovesToTheNextDay() {
        saveSettings(Alarm(id = 1))
        AlarmScheduler(app).rescheduleAll()
        val view = addWidget()
        val first = plans().single().rings.first().date
        waitFor(view, dayOfMonth(first))
        saveSettings(Alarm(id = 1, skipDate = first))
        AlarmScheduler(app).onAlarmChanged(1)
        waitFor(view, dayOfMonth(first.plusDays(1)))
    }

    private fun dayOfMonth(date: LocalDate) = " ${date.dayOfMonth}"

    @Test
    fun drawsAPictureWithoutTheNameOfThePlace() {
        saveSettings(Alarm(id = 1))
        AlarmScheduler(app).rescheduleAll()
        val view = addWidget()
        waitFor(view, nextRingText())
        onMain { assertNotNull(view.findViewById<android.widget.ImageView>(R.id.widget_picture).drawable) }
        listOf("Berlin", "52.5", "13.4").forEach { assertFalse(view.spoken(), view.spoken().contains(it)) }
    }

    @Test
    fun aHugeWidgetIsNotRefused() {
        saveSettings(Alarm(id = 1))
        AlarmScheduler(app).rescheduleAll()
        val view = addWidget(*Array(6) { SizeF(1_000f + it, 1_400f) })
        waitFor(view, nextRingText())
        onMain { assertNotNull(view.findViewById<android.widget.ImageView>(R.id.widget_picture).drawable) }
    }

    /** The system alarms are the same with and without a widget, and nothing of the widget wakes the phone. */
    @Test
    fun leavesTheAlarmAlone() {
        saveSettings(Alarm(id = 1, offsetMinutes = -30))
        val scheduler = AlarmScheduler(app)
        scheduler.rescheduleAll()
        val clock = app.getSystemService(android.app.AlarmManager::class.java)
        val before = clock.nextAlarmClock?.triggerTime
        val stored = plans()
        val view = addWidget()
        waitFor(view, nextRingText())
        scheduler.rescheduleAll()
        SystemClock.sleep(1_000)
        assertEquals(before, clock.nextAlarmClock?.triggerTime)
        assertEquals(stored, plans())
        assertTrue(scheduler.isArmed(1))
        val alarms = shell("dumpsys alarm").lines()
        val own = alarms.filter { it.contains(SunWidget.ACTION_REFRESH) }
        assertTrue("The widget has asked for its next update", own.isNotEmpty())
        assertTrue(own.joinToString(), own.none { it.contains("*walarm*") })
    }

    /** Without a widget nothing is sent, so no second process starts for people who do not use it. */
    @Test
    fun nothingRunsWithoutAWidget() {
        shell("am kill-all")
        assumeTrue(SunWidget.widgetIds(app).isEmpty())
        saveSettings(Alarm(id = 1))
        AlarmScheduler(app).rescheduleAll()
        SystemClock.sleep(1_500)
        assertFalse(shell("ps -A -o NAME").lines().any { it.trim() == "${app.packageName}:widget" })
    }

    @Test
    fun readsThePlanAndTheSettings() {
        saveSettings(Alarm(id = 1))
        AlarmScheduler(app).rescheduleAll()
        val facts = SunWidget.readFacts(app)
        assertEquals(NextRing.At(plans().single().rings.first().trigger), facts.ring)
        assertTrue(facts.sunrise is NextSunrise.At)
        PlanStore(app).delete()
        assertEquals(NextRing.Unknown, SunWidget.readFacts(app).ring)
    }

    /** Every kind of fact, drawn and shown as a launcher does it. */
    @Test
    fun everyStateCanBeShown() {
        val now = Instant.now()
        val rings = listOf(NextRing.At(now.plusSeconds(40_000)), NextRing.Off, NextRing.Unknown)
        val sunrises = listOf(NextSunrise.At(now.plusSeconds(42_000)), NextSunrise.None, NextSunrise.NoPlace, NextSunrise.Hidden)
        for (ring in rings) for (sunrise in sunrises) {
            val views = WidgetViews(app, WidgetFacts(ring, sunrise, -30f, now.plusSeconds(60)))
            onMain {
                val picture = views.pictures(listOf(SizeF(300f, 140f))).apply(app, FrameLayout(app))
                picture.measure(exactly(600), exactly(280))
                picture.layout(0, 0, 600, 280)
                picture.draw(android.graphics.Canvas(Bitmap.createBitmap(600, 280, Bitmap.Config.ARGB_8888)))
                assertTrue(picture.contentDescription.isNotBlank())
                assertTrue(picture.hasOnClickListeners())
                val words = views.wordsOnly().apply(app, FrameLayout(app))
                assertEquals(View.VISIBLE, words.findViewById<View>(R.id.widget_words).visibility)
                assertTrue(words.findViewById<TextView>(R.id.widget_big).text.isNotBlank())
            }
        }
    }

    private fun exactly(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

    @Test
    fun unusualIntentsAndSizesAreHarmless() {
        saveSettings(Alarm(id = 1))
        AlarmScheduler(app).rescheduleAll()
        val stored = plans()
        listOf(
            Intent(), Intent("something.else"), Intent(SunWidget.ACTION_REFRESH), Intent(Intent.ACTION_LOCALE_CHANGED),
            Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(-1, 0, 999)),
            Intent(AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 12_345),
        ).forEach { onMain { SunWidget().onReceive(app, it) } }
        assertEquals(stored, plans())

        assertEquals(1, SunWidget.sizes(null).size)
        assertEquals(1, SunWidget.sizes(Bundle()).size)
        val limits = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 150)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 300)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 80)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 160)
        }
        assertEquals(listOf(SizeF(150f, 160f), SizeF(300f, 80f)), SunWidget.sizes(limits))
        val many = Bundle().apply {
            putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, ArrayList((0..40).map { SizeF(it * 10f, 100f) }))
        }
        assertTrue(SunWidget.sizes(many).size in 1..16)
    }
}
