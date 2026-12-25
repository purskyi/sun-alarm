package app.sunalarm

import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Rect
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.sunalarm.alarm.AlarmReceiver
import app.sunalarm.alarm.RingService
import app.sunalarm.alarm.RingingActivity
import app.sunalarm.domain.Alarm
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * Looks at the screens the way a screen reader does: through the accessibility tree of the whole phone,
 * with touch exploration switched on. TalkBack itself is not part of these emulator images.
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityTest {
    @get:Rule
    val clean = CleanApp()

    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val density = app.resources.displayMetrics.density
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun actAsAScreenReader() {
        touchExploration(true)
        val manager = app.getSystemService(AccessibilityManager::class.java)
        waitUntil("touch exploration") { manager.isTouchExplorationEnabled }
    }

    @After
    fun stop() {
        scenario?.close()
        touchExploration(false)
    }

    private fun touchExploration(on: Boolean) {
        automation.serviceInfo = automation.serviceInfo.apply {
            val flag = AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE
            flags = (if (on) flags or flag else flags and flag.inv()) or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
    }

    private fun nodes(): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null) return
            result += node
            for (i in 0 until node.childCount) collect(node.getChild(i))
        }
        collect(automation.rootInActiveWindow?.takeIf { it.packageName == app.packageName })
        return result
    }

    /** What a screen reader says for a control: its own words, or those of the parts that cannot be chosen themselves. */
    private fun spoken(node: AccessibilityNodeInfo): String {
        val own = node.contentDescription ?: node.text
        if (!own.isNullOrBlank()) return own.toString()
        return (0 until node.childCount).mapNotNull(node::getChild).filterNot { it.isClickable }.joinToString(" ") { spoken(it) }.trim()
    }

    private fun find(words: String) = nodes().firstOrNull { it.isClickable && spoken(it).startsWith(words) }

    private fun waitFor(words: String): AccessibilityNodeInfo {
        waitUntil("\"$words\" for a screen reader") { find(words) != null }
        return find(words)!!
    }

    private fun press(words: String) =
        assertTrue("Cannot press $words", waitFor(words).performAction(AccessibilityNodeInfo.ACTION_CLICK))

    /** Every control in view has words, and is at least 48 dp in both directions unless it is cut off by the edge. */
    private fun checkControls(screen: String) {
        val height = app.resources.displayMetrics.heightPixels
        val controls = nodes().filter { it.isVisibleToUser && (it.isClickable || it.isCheckable) }
        assertTrue("$screen has no controls", controls.isNotEmpty())
        val problems = controls.flatMap { node ->
            val box = Rect().also(node::getBoundsInScreen)
            val name = spoken(node)
            val limit = 47.5f * density
            listOfNotNull(
                "a control without words at $box".takeIf { name.isBlank() },
                "\"$name\" is only ${(box.width() / density).toInt()} dp wide".takeIf { box.width() < limit },
                "\"$name\" is only ${(box.height() / density).toInt()} dp high".takeIf { box.height() < limit && box.bottom < height * 0.85 && box.top > 0 },
            )
        }
        assertEquals("$screen: $problems", 0, problems.size)
        val twice = controls.groupBy { spoken(it) }.filter { it.value.size > 1 }.keys
        assertTrue("$screen: controls that sound the same: $twice", twice.isEmpty())
    }

    private fun text(id: Int, vararg values: Any) = app.getString(id, *values)

    @Test
    fun everyControlOnEveryScreenHasWordsAndIsLargeEnough() {
        saveSettings(Alarm(id = 1), Alarm(id = 2, offsetMinutes = 20))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor(text(R.string.add_alarm))
        checkControls("Home")
        press(text(R.string.add_alarm))
        waitFor(text(R.string.save))
        checkControls("Edit")
        scrollThrough("Edit")
        press(text(R.string.back))
        press(text(R.string.settings))
        waitFor(text(R.string.check))
        checkControls("Settings")
        scrollThrough("Settings")
        press(text(R.string.check))
        waitUntil("the health check") { nodes().any { spoken(it).startsWith(text(R.string.fix)) } }
        checkControls("Health check")
        scrollThrough("Health check")
    }

    private fun scrollThrough(screen: String) {
        repeat(6) {
            val list = nodes().firstOrNull { it.isScrollable } ?: return
            if (!list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return@repeat
            Thread.sleep(500)
            checkControls("$screen, further down")
        }
        repeat(6) { nodes().firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) }
        Thread.sleep(500)
    }

    private fun openRinging() {
        planDueNow(1)
        app.startForegroundService(RingService.intent(app, RingService.ACTION_RING).putExtra(AlarmReceiver.EXTRA_ID, 1))
        waitUntil("the ring") { RingService.isRinging }
        app.startActivity(RingingActivity.intent(app, Instant.now(), 5, 0))
    }

    @Test
    fun aScreenReaderCanTurnTheAlarmOff() {
        openRinging()
        waitFor(text(R.string.snooze_for, 5))
        checkControls("Ringing")
        press(text(R.string.dismiss))
        waitUntil("silence") { !RingService.isRinging }
        waitUntil("the ringing screen to close") { find(text(R.string.dismiss)) == null }
    }

    @Test
    fun aScreenReaderCanSnooze() {
        openRinging()
        press(text(R.string.snooze_for, 5))
        waitUntil("silence") { !RingService.isRinging }
        assertNotNull(plans().single().snooze)
    }

    @Test
    fun switchAccessCanTurnTheAlarmOffWithoutASlide() {
        touchExploration(false)
        waitUntil("normal touch") { !app.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled }
        openRinging()
        press(text(R.string.dismiss))
        waitUntil("silence") { !RingService.isRinging }
    }

    @Test
    fun aKeyboardCanTurnTheAlarmOff() {
        touchExploration(false)
        waitUntil("normal touch") { !app.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled }
        openRinging()
        waitFor(text(R.string.dismiss))
        // Two controls take turns. One Tab at a time, and refresh(), because Android may hand out old focus information.
        fun onDismiss() = nodes().any { it.refresh() && it.isFocused && spoken(it).startsWith(text(R.string.dismiss)) }
        val reached = (1..3).any {
            shell("input keyevent KEYCODE_TAB")
            Thread.sleep(1_500)
            onDismiss()
        }
        assertTrue("The Tab key never reaches Dismiss", reached)
        shell("input keyevent KEYCODE_ENTER")
        waitUntil("silence") { !RingService.isRinging }
        assertEquals("Snoozed instead", null, plans().single().snooze)
    }
}
