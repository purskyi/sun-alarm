package app.sunalarm

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.SizeF
import android.view.View
import android.widget.FrameLayout
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.RingingScreen
import app.sunalarm.data.LookChoice
import app.sunalarm.data.LookStore
import app.sunalarm.domain.Alarm
import app.sunalarm.ui.SunAlarmTheme
import app.sunalarm.widget.NextRing
import app.sunalarm.widget.NextSunrise
import app.sunalarm.widget.WidgetFacts
import app.sunalarm.widget.WidgetViews
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/** The choice between light and dark, on the screens, on the ringing screen and on the widget. */
@RunWith(AndroidJUnit4::class)
class DarkModeTest {
    @get:Rule(order = 0)
    val clean = CleanApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun close() {
        scenario?.close()
    }

    private fun open() {
        scenario?.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
    }

    private fun openSettings() {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(app.getString(R.string.settings))).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(app.getString(R.string.settings)).performClick()
        compose.onNodeWithTag("look_DARK").performScrollTo().assertIsDisplayed()
    }

    /** The lower left corner of Settings is empty. */
    private fun background(): Float = compose.onRoot().captureToImage().asAndroidBitmap().let { Color(it.getPixel(4, it.height / 2)).luminance() }

    @Test
    fun theChoiceIsUsedAtOnceAndKept() {
        saveSettings(Alarm(id = 1))
        open()
        openSettings()
        compose.onNodeWithTag("look_SYSTEM").assertIsOn()
        compose.onNodeWithTag("look_DARK").performClick()
        waitUntil("the choice to be saved") { LookStore(app).load() == LookChoice.DARK }
        compose.waitForIdle()
        assertTrue("${background()}", background() < 0.05f)

        compose.onNodeWithTag("look_LIGHT").performClick()
        waitUntil("the choice to be saved") { LookStore(app).load() == LookChoice.LIGHT }
        compose.waitForIdle()
        assertTrue("${background()}", background() > 0.9f)

        compose.onNodeWithTag("look_DARK").performClick()
        waitUntil("the choice to be saved") { LookStore(app).load() == LookChoice.DARK }
        open()
        openSettings()
        compose.onNodeWithTag("look_DARK").assertIsOn()
        assertTrue("${background()}", background() < 0.05f)
    }

    @Test
    fun deletingEverythingForgetsTheChoice() {
        LookStore(app).save(LookChoice.DARK)
        AlarmScheduler(app).cancelEverything()
        assertEquals(LookChoice.SYSTEM, LookStore(app).load())
    }

    @Test
    fun bothButtonsOfTheRingingScreenStandOutInTheDark() {
        open()
        show(dark = true) { RingingScreen(Instant.now(), 10, 60, { }, { }, { }) }
        val picture = compose.onRoot().captureToImage().asAndroidBitmap()
        for (tag in listOf("snooze", "dismiss")) {
            val node = compose.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode()
            val edge = node.boundsInRoot
            val x = edge.center.x.toInt()
            // Just inside the upper edge there is a white area or a white line, and outside it the dark ground.
            val inside = (1..4).maxOf { Color(picture.getPixel(x, edge.top.toInt() + it)).luminance() }
            val outside = Color(picture.getPixel(x, edge.top.toInt() - 6)).luminance()
            assertTrue("$tag: $inside on $outside", inside > 0.8f && outside < 0.1f)
        }
    }

    /** The launcher gets both versions, because the app is not told when the phone changes. */
    @Test
    fun theWidgetFollowsThePhoneOrTheChoice() {
        val now = Instant.now()
        val facts = WidgetFacts(NextRing.At(now.plusSeconds(3_600), again = false), NextSunrise.At(now.plusSeconds(3_600)), 60f, now.plusSeconds(60))
        fun sky(choice: LookChoice, night: Boolean): Float {
            val launcher = app.createConfigurationContext(
                Configuration(app.resources.configuration).apply {
                    val mode = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or mode
                },
            )
            return Color(draw(launcher, WidgetViews(app, facts, choice)).getPixel(300, 4)).luminance()
        }
        assertTrue(sky(LookChoice.SYSTEM, night = false) > 0.4f)
        assertTrue(sky(LookChoice.SYSTEM, night = true) < 0.1f)
        listOf(true, false).forEach { night ->
            assertTrue(sky(LookChoice.LIGHT, night) > 0.4f)
            assertTrue(sky(LookChoice.DARK, night) < 0.1f)
        }
    }

    private fun draw(launcher: Context, views: WidgetViews): Bitmap {
        val bitmap = Bitmap.createBitmap(600, 280, Bitmap.Config.ARGB_8888)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = views.pictures(listOf(SizeF(300f, 140f))).apply(launcher, FrameLayout(launcher))
            view.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(280, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, 600, 280)
            view.draw(Canvas(bitmap))
        }
        return bitmap
    }

    private fun show(dark: Boolean, content: @Composable () -> Unit) {
        scenario!!.onActivity { it.setContent { SunAlarmTheme(dark, content) } }
        compose.waitForIdle()
    }
}
