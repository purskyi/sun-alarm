package app.sunalarm

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.sunalarm.domain.PlannedRing
import app.sunalarm.ui.formatDayAndTime
import app.sunalarm.alarm.Upcoming
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.RingingScreen
import app.sunalarm.data.AppSettings
import app.sunalarm.data.PlanStore
import app.sunalarm.data.SettingsStore
import app.sunalarm.data.valueOrNull
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.Pause
import app.sunalarm.domain.Place
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.Snooze
import app.sunalarm.domain.WakeCheck
import app.sunalarm.health.HealthCheck
import app.sunalarm.health.PhoneMaker
import app.sunalarm.ui.Banner
import app.sunalarm.ui.EditScreen
import app.sunalarm.ui.HealthScreen
import app.sunalarm.ui.HomeScreen
import app.sunalarm.ui.PauseScreen
import app.sunalarm.ui.PhoneStepsScreen
import app.sunalarm.ui.PrivacyScreen
import app.sunalarm.ui.SettingsScreen
import app.sunalarm.ui.SetupScreen
import app.sunalarm.ui.SunAlarmTheme
import app.sunalarm.ui.shortDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalTime

/** Every screen: what it does, and how it fits on small, large, sideways and large-text displays. */
@RunWith(AndroidJUnit4::class)
class ScreensTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(CleanApp()).around(compose)

    private var scenario: ActivityScenario<MainActivity>? = null

    private fun open() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
    }

    private fun settings(): AppSettings = checkNotNull(SettingsStore(app).load().valueOrNull())

    private fun text(id: Int, vararg values: Any) = app.getString(id, *values)

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(8_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    @After
    fun close() {
        scenario?.close()
        shell("settings delete system time_12_24")
    }

    @Test
    fun setupWithACityShowsTheFirstAlarm() {
        open()
        waitFor(hasText(text(R.string.setup_welcome)))
        compose.onNodeWithText(text(R.string.choose_city)).performScrollTo().performClick()
        waitFor(hasTestTag("city_search"))
        compose.onNodeWithTag("city_search").performTextInput("Berl")
        waitFor(hasText("Berlin", substring = true) and hasClickAction() and !hasTestTag("city_search"))
        compose.onNode(hasText("Berlin", substring = true) and hasClickAction() and !hasTestTag("city_search")).performClick()
        waitFor(hasTestTag("place"))
        compose.onNodeWithText(text(R.string.next)).performScrollTo().performClick()
        compose.onNode(hasText(text(R.string.next)) or hasText(text(R.string.not_now))).performScrollTo().performClick()
        // Phones whose maker stops apps have one more step.
        if (PhoneMaker.own().stopsApps) compose.onNodeWithText(text(R.string.next)).performScrollTo().performClick()
        compose.onNodeWithTag("first_alarm").performScrollTo().assert(hasText(":", substring = true))
        compose.onNodeWithText(text(R.string.keep_it)).performScrollTo().performClick()
        waitFor(hasTestTag("next_time"))
        waitUntil("the first alarm") { settings().alarms.size == 1 && plans().single().rings.isNotEmpty() }
        assertEquals(52.52, settings().place!!.latitude, 0.0)
        assertEquals(0, settings().alarms.single().offsetMinutes)
    }

    @Test
    fun wrongCoordinatesAreRefusedAndGoodOnesAreRounded() {
        open()
        waitFor(hasText(text(R.string.setup_welcome)))
        compose.onNodeWithText(text(R.string.enter_coordinates)).performScrollTo().performClick()
        compose.onNodeWithTag("latitude").performScrollTo().performTextInput("91")
        compose.onNodeWithTag("longitude").performScrollTo().performTextInput("30,523456")
        compose.onNodeWithText(text(R.string.save)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.coordinates_invalid)).assertExists()
        assertTrue(SettingsStore(app).load().valueOrNull()?.place == null)
        compose.onNodeWithTag("latitude").performScrollTo().performSemanticsAction(SemanticsActions.SetText) {
            it(androidx.compose.ui.text.AnnotatedString("50.450123"))
        }
        compose.onNodeWithText(text(R.string.save)).performScrollTo().performClick()
        waitFor(hasTestTag("place"))
        waitUntil("the place") { SettingsStore(app).load().valueOrNull()?.place != null }
        assertEquals(50.45, settings().place!!.latitude, 0.0)
        assertEquals(30.52, settings().place!!.longitude, 0.0)
    }

    @Test
    fun editChangesTheOffsetAndSaves() {
        saveSettings(Alarm(id = 1, offsetMinutes = -30))
        open()
        waitFor(hasTestTag("alarm_1"))
        compose.onNodeWithTag("alarm_1").performScrollTo().performClick()
        compose.onNodeWithTag("offset").assert(hasRange(-30f))
        // What TalkBack does when the person moves the slider.
        compose.onNodeWithTag("offset").performSemanticsAction(SemanticsActions.SetProgress) { it(45f) }
        compose.onNodeWithTag("offset").assert(hasRange(45f))
        compose.onNodeWithContentDescription(text(R.string.later)).performScrollTo().performClick()
        compose.onNodeWithTag("offset").assert(hasRange(50f))
        compose.onNodeWithText(text(R.string.save)).performClick()
        waitUntil("the saved offset") { settings().alarms.single().offsetMinutes == 50 }
        waitFor(hasTestTag("alarm_1"))
        // It says when it rings.
        waitFor(hasText("Rings ", substring = true))
    }

    @Test
    fun backAsksOnlyWhenSomethingChanged() {
        saveSettings(Alarm(id = 1, offsetMinutes = -30))
        open()
        fun openEdit() {
            waitFor(hasTestTag("alarm_1"))
            compose.onNodeWithTag("alarm_1").performScrollTo().performClick()
            waitFor(hasTestTag("offset"))
        }
        openEdit()
        compose.onNodeWithText(text(R.string.back)).performClick()
        openEdit()
        compose.onNodeWithTag("offset").performSemanticsAction(SemanticsActions.SetProgress) { it(45f) }
        compose.onNodeWithText(text(R.string.back)).performClick()
        waitFor(hasText(text(R.string.save_question)))
        compose.onNodeWithText(text(R.string.do_not_save)).performClick()
        openEdit()
        compose.onNodeWithTag("offset").assert(hasRange(-30f))
        compose.onNodeWithTag("offset").performSemanticsAction(SemanticsActions.SetProgress) { it(45f) }
        compose.waitForIdle()
        // The back gesture asks too.
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor(hasText(text(R.string.save_question)))
        assertEquals(-30, settings().alarms.single().offsetMinutes)
        compose.onAllNodes(hasText(text(R.string.save)) and hasClickAction()).onLast().performClick()
        waitUntil("the saved offset") { settings().alarms.single().offsetMinutes == 45 }
    }

    @Test
    fun aDeletedAlarmComesBackWithUndo() {
        val alarm = Alarm(id = 2, offsetMinutes = 20, label = "Swim")
        saveSettings(Alarm(id = 1), alarm)
        open()
        waitFor(hasTestTag("alarm_2"))
        compose.onNodeWithTag("alarm_2").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.delete)).performScrollTo().performClick()
        waitUntil("the deletion") { settings().alarms.size == 1 && !AlarmScheduler(app).isArmed(2) }
        waitFor(hasText(text(R.string.undo)))
        compose.onNodeWithText(text(R.string.undo)).performClick()
        waitUntil("the alarm") { settings().alarms.lastOrNull() == alarm && AlarmScheduler(app).isArmed(2) }
    }

    @Test
    fun thePreviewSaysSoAndBackClosesIt() {
        saveSettings(Alarm(id = 1))
        open()
        waitFor(hasTestTag("alarm_1"))
        compose.onNodeWithTag("alarm_1").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.preview)).performClick()
        waitFor(hasText(text(R.string.preview_silent)))
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor(hasTestTag("edit_time"))
    }

    @Test
    fun slidingTheSunChangesTheOffset() {
        saveSettings(Alarm(id = 1, offsetMinutes = 0))
        open()
        waitFor(hasTestTag("alarm_1"))
        compose.onNodeWithTag("alarm_1").performScrollTo().performClick()
        compose.onNodeWithTag("offset").performTouchInput {
            down(center.copy(y = height - 90.dp.toPx()))
            repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(width * 0.03f, 0f)) }
            up()
        }
        compose.waitForIdle()
        val value = compose.onNodeWithTag("offset").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertTrue("Offset is $value", value > 0f && value % 5f == 0f)
    }

    @Test
    fun anAlarmNeedsAtLeastOneDay() {
        open()
        saveDraftWith(Alarm(id = 1, days = emptySet()))
        compose.onNodeWithText(text(R.string.choose_a_day)).assertExists()
        compose.onNodeWithText(text(R.string.save)).assertIsNotEnabled()
    }

    @Test
    fun conflictingLimitsCannotBeSaved() {
        open()
        saveDraftWith(Alarm(id = 1, notBefore = LocalTime.of(8, 0), notAfter = LocalTime.of(6, 0)))
        compose.onNodeWithText(text(R.string.limits_conflict)).assertExists()
        compose.onNodeWithText(text(R.string.save)).assertIsNotEnabled()
    }

    @Test
    fun addSwitchOffAndDelete() {
        saveSettings(Alarm(id = 1))
        open()
        waitFor(hasText(text(R.string.add_alarm)))
        compose.onNodeWithText(text(R.string.add_alarm)).performClick()
        compose.onNodeWithText(text(R.string.save)).performClick()
        waitUntil("the second alarm") { settings().alarms.size == 2 }
        waitFor(hasTestTag("alarm_2"))
        compose.onNodeWithTag("alarm_2").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.delete)).performScrollTo().performClick()
        waitUntil("the deletion") { settings().alarms.map { it.id } == listOf(1) }
        waitFor(hasTestTag("alarm_1"))
        compose.onNode(hasContentDescription("Alarm at", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
            .performScrollTo().performClick()
        waitUntil("switched off") { !settings().alarms.single().enabled && plans().isEmpty() }
        waitFor(hasText(text(R.string.no_alarm_on)))
    }

    private fun switch(label: String) =
        compose.onNode(hasContentDescription(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))

    private fun openSkipOrPause() {
        waitFor(hasText(text(R.string.skip_or_pause)))
        compose.onNodeWithText(text(R.string.skip_or_pause)).performScrollTo().performClick()
        waitFor(hasText(text(R.string.pause_title)))
    }

    @Test
    fun wakeCheckIsSavedFromTheEditScreen() {
        saveSettings(Alarm(id = 1))
        open()
        waitFor(hasTestTag("alarm_1"))
        compose.onNodeWithTag("alarm_1").performScrollTo().performClick()
        switch(text(R.string.wake_check)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.save)).performClick()
        waitUntil("the saved alarm") { settings().alarms.single().wakeCheck }
    }

    @Test
    fun oneRingIsSkippedAndBroughtBackFromSkipOrPause() {
        saveSettings(Alarm(id = 1))
        open()
        waitUntil("the plan") { plans().singleOrNull()?.rings?.size == 7 }
        val first = plans().single().rings.first()
        openSkipOrPause()
        val row = hasContentDescription(shortDate(app, first.date), substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)
        compose.onNode(row).performScrollTo().assertIsOff().performClick()
        waitUntil("the saved skip") { settings().alarms.single().skipDate == first.date }
        waitUntil("the new plan") { plans().single().rings.first().date > first.date }
        // The label keeps naming the skipped day, although the next ring is now a day later.
        waitFor(row)
        compose.onNode(row).assertIsOn().performClick()
        waitUntil("the old plan") { plans().single().rings.first() == first }
    }

    @Test
    fun aPauseIsStartedShownOnHomeAndEnded() {
        saveSettings(Alarm(id = 1))
        open()
        waitUntil("the plan") { plans().singleOrNull()?.rings?.size == 7 }
        val before = plans().single().rings
        val pause = Pause.suggested(java.time.LocalDate.now())
        openSkipOrPause()
        compose.onNodeWithText(text(R.string.pause_start, shortDate(app, pause.until))).performScrollTo().performClick()
        waitUntil("the saved pause") { settings().pause == pause }
        waitUntil("a plan without quiet days") { plans().single().let { it.pause == pause && it.rings.none { ring -> ring.date in pause } } }
        assertTrue(plans().single().rings.any { it.date > pause.until })
        waitFor(hasText(text(R.string.paused_until, shortDate(app, pause.until))))

        openSkipOrPause()
        compose.onNodeWithText(text(R.string.pause_end)).performScrollTo().performClick()
        waitUntil("no pause") { settings().pause == null && plans().single().rings == before }
    }

    @Test
    fun extraSafetySwitchesAreSaved() {
        saveSettings(Alarm(id = 1))
        open()
        waitFor(hasText(text(R.string.settings)))
        compose.onNodeWithText(text(R.string.settings)).performClick()
        switch(text(R.string.evening_check)).performScrollTo().assertIsOn().performClick()
        switch(text(R.string.loud)).performScrollTo().assertIsOff().performClick()
        waitUntil("both switches") { settings().let { !it.eveningCheck && it.loud } }
        // The plan, which is all that can be read before the first unlock, knows it too.
        waitUntil("the plan") { plans().single().loud }
    }

    @Test
    fun theHomeScreenAsksIfThePersonIsAwake() {
        saveSettings(Alarm(id = 1, wakeCheck = true))
        val soon = Instant.now().plusSeconds(400)
        PlanStore(app).save(
            listOf(RingPlan(1, emptyList(), null, false, 5, 0, snooze = Snooze(soon, SystemClock.elapsedRealtime() + 400_000, 0), check = WakeCheck.ASKING)),
        )
        open()
        waitFor(hasText(text(R.string.awake_yes)))
        compose.onNodeWithText(text(R.string.awake_yes)).performClick()
        waitUntil("the answer") { plans().single().let { it.snooze == null && it.check == WakeCheck.DONE } }
        compose.waitUntil(8_000) { compose.onAllNodes(hasText(text(R.string.awake_yes))).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun homeShowsAWaitingSnooze() {
        saveSettings(Alarm(id = 1))
        AlarmScheduler(app).rescheduleAll()
        AlarmScheduler(app).snooze(1, 10)
        val again = checkNotNull(plans().single().snooze).until
        open()
        waitFor(hasText(text(R.string.again_snoozed)))
        waitFor(hasContentDescription(text(R.string.next_alarm, formatDayAndTime(app, again, java.time.ZoneId.systemDefault()))))
    }

    /** After a new location the scheduler can keep a moment that a fresh calculation would not give. */
    @Test
    fun homeShowsWhatIsPlannedAndNotANewCalculation() {
        open()
        val soon = Instant.now().plusSeconds(7_200)
        val day = soon.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val alarm = Alarm(id = 1)
        val planned = Upcoming(mapOf(1 to PlannedRing(day, soon)))
        show { HomeScreen(AppSettings(true, berlin, alarms = listOf(alarm)), planned, emptyList(), { }, { }, { }, { }, { }, { _, _ -> }, { }) }
        val label = text(R.string.next_alarm, formatDayAndTime(app, soon, java.time.ZoneId.systemDefault()))
        compose.onNodeWithTag("next_time").assert(hasContentDescription(label))
        compose.onNodeWithText(app.getString(R.string.next_today).substringBefore(","), substring = true).assertIsDisplayed()
    }

    @Test
    fun savingAnAlarmThatIsOffSwitchesItOn() {
        saveSettings(Alarm(id = 1, enabled = false))
        open()
        waitFor(hasTestTag("alarm_1"))
        compose.onNodeWithTag("alarm_1").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.save)).performClick()
        waitUntil("the alarm to be on") { settings().alarms.single().enabled && plans().singleOrNull()?.rings?.isNotEmpty() == true }
    }

    @Test
    fun deleteAllMyDataAsksFirstAndGoesBackToSetup() {
        saveSettings(Alarm(id = 1))
        open()
        waitFor(hasText(text(R.string.settings)))
        compose.onNodeWithText(text(R.string.settings)).performClick()
        compose.onNodeWithText(text(R.string.delete_data)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.delete_data_question)).assertIsDisplayed()
        assertEquals(1, settings().alarms.size)
        compose.onNodeWithText(text(R.string.delete)).performClick()
        waitFor(hasText(text(R.string.setup_welcome)))
        assertNull(SettingsStore(app).load().valueOrNull())
    }

    @Test
    fun thePrivacyPolicyOpensFromSettings() {
        saveSettings(Alarm(id = 1))
        open()
        waitFor(hasText(text(R.string.settings)))
        compose.onNodeWithText(text(R.string.settings)).performClick()
        compose.onNodeWithText(text(R.string.privacy_policy)).performScrollTo().performClick()
        waitFor(hasText("Sun Alarm privacy policy"))
        compose.onNodeWithText("Delete all my data", substring = true).performScrollTo().assertIsDisplayed()
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor(hasText(text(R.string.privacy_policy)))
    }

    @Test
    fun healthScreenListsEveryCheckAndFixesOnlyProblems() {
        saveSettings(Alarm(id = 1))
        open()
        waitFor(hasText(text(R.string.settings)))
        compose.onNodeWithText(text(R.string.settings)).performClick()
        compose.onNodeWithText(text(R.string.check)).performScrollTo().performClick()
        val items = HealthCheck(app).run(settings())
        assertTrue(items.size >= 8)
        compose.onNodeWithTag("health_summary").performScrollTo().assertIsDisplayed()
        items.forEach { item ->
            compose.onNodeWithTag("health_${item.title}").performScrollTo().assertIsDisplayed()
            val fix = compose.onNodeWithContentDescription("${text(R.string.fix)} ${text(item.title)}")
            if (item.ok) fix.assertDoesNotExist() else fix.assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun rotationKeepsTheAlarmBeingEdited() {
        saveSettings(Alarm(id = 1))
        open()
        waitFor(hasTestTag("alarm_1"))
        compose.onNodeWithTag("alarm_1").performScrollTo().performClick()
        compose.onNodeWithTag("offset").performSemanticsAction(SemanticsActions.SetProgress) { it(-90f) }
        scenario!!.recreate()
        waitFor(hasTestTag("offset"))
        compose.onNodeWithTag("offset").assert(hasRange(-90f))
    }

    @Test
    fun timesFollowThe12And24HourSetting() {
        saveSettings(Alarm(id = 1, notBefore = LocalTime.of(6, 0), notAfter = LocalTime.of(6, 0)))
        shell("settings put system time_12_24 12")
        open()
        waitFor(hasTestTag("next_time"))
        compose.onNodeWithTag("next_time").assert(hasContentDescription("6:00", substring = true))
        scenario!!.close()
        shell("settings put system time_12_24 24")
        open()
        waitFor(hasTestTag("next_time"))
        compose.onNodeWithTag("next_time").assert(hasContentDescription("06:00", substring = true))
    }

    @Test
    fun ringingScreenDismissesBySlideAndByButton() {
        open()
        var dismissed = 0
        var snoozed = 0
        show {
            RingingScreen(Instant.now(), 10, 60, { }, { snoozed++ }, { dismissed++ })
        }
        compose.onNodeWithTag("snooze").performClick()
        compose.runOnIdle { assertEquals(1, snoozed) }
        // A tap or a short slide must not switch the alarm off.
        compose.onNodeWithTag("dismiss").performTouchInput { down(centerLeft.copy(x = 30f)); moveBy(center.copy(y = 0f) / 2f); up() }
        compose.runOnIdle { assertEquals(0, dismissed) }
        compose.onNodeWithTag("dismiss").performTouchInput { swipeRight(startX = 30f, endX = right - 5f, durationMillis = 400) }
        compose.runOnIdle { assertEquals(1, dismissed) }
        // TalkBack and switch access press it like a normal button.
        compose.onNodeWithTag("dismiss").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(2, dismissed) }
    }

    /** On a phone set to Arabic or Hebrew everything is mirrored, so the sun starts at the right and slides to the left. */
    @Test
    fun theSlideWorksOnARightToLeftPhone() {
        open()
        var dismissed = 0
        show {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                RingingScreen(Instant.now(), 10, 60, { }, { }, { dismissed++ })
            }
        }
        compose.onNodeWithTag("dismiss").performTouchInput { down(centerRight.copy(x = right - 30f)); moveBy(-center.copy(y = 0f) / 2f); up() }
        compose.runOnIdle { assertEquals("A short slide", 0, dismissed) }
        compose.onNodeWithTag("dismiss").performTouchInput { swipeLeft(startX = right - 30f, endX = 5f, durationMillis = 400) }
        compose.runOnIdle { assertEquals("A full slide", 1, dismissed) }
    }

    @Test
    fun slidingTheSunWorksOnARightToLeftPhone() {
        open()
        var alarm = Alarm(id = 1, offsetMinutes = 0)
        show {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                EditScreen(alarm, AppSettings(true, berlin, alarms = listOf(alarm)), { alarm = it }, { }, { }, null, { }, { })
            }
        }
        // The path of the sun is a picture of the morning and is not mirrored: later is always to the right.
        compose.onNodeWithTag("offset").performTouchInput { swipeRight(startX = center.x, endX = center.x + width / 5f, durationMillis = 400) }
        compose.runOnIdle { assertTrue("Offset ${alarm.offsetMinutes}", alarm.offsetMinutes > 0) }
    }

    /** Five columns on a narrow phone have no room for "10:53 AM" in large letters, and AM or PM got lost. */
    @Test
    fun largeTextGivesEachOfTheFiveDaysTheFullWidth() {
        open()
        val settings = AppSettings(setupDone = true, place = berlin, alarms = listOf(Alarm(id = 1)))
        val tomorrow = java.time.LocalDate.now().plusDays(1).dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
        show {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 533.dp)) then DeviceConfigurationOverride.FontScale(2f),
            ) { HomeScreen(settings, Upcoming(), emptyList(), { }, { }, { }, { }, { }, { _, _ -> }, { }) }
        }
        compose.onNode(hasContentDescription(tomorrow, substring = true)).performScrollTo().assertWidthIsAtLeast(250.dp)
    }

    /** Draws each screen in each size, checks that the main parts can be reached, and saves a picture. */
    @Test
    fun everyScreenFitsEveryDisplay() {
        open()
        val settings = AppSettings(
            setupDone = true, place = berlin,
            alarms = listOf(Alarm(id = 1, skipDate = java.time.LocalDate.now().plusDays(1)), Alarm(id = 2, offsetMinutes = 20, enabled = false), Alarm(id = 3, days = setOf(java.time.DayOfWeek.SATURDAY))),
        )
        val paused = settings.copy(pause = Pause.create(java.time.LocalDate.now(), java.time.LocalDate.now().plusDays(9)))
        val health = HealthCheck(app).run(settings)
        val screens = mapOf<String, Pair<@Composable () -> Unit, () -> Unit>>(
            "setup" to (@Composable { SetupScreen(null, false, { }, { _, _, _, _ -> true }, { }) } to {
                compose.onNodeWithText(text(R.string.enter_coordinates)).performScrollTo().assertIsDisplayed()
            }),
            "home" to (@Composable { HomeScreen(settings, Upcoming(), listOf(Banner.AWAKE, Banner.VOLUME), { }, { }, { }, { }, { }, { _, _ -> }, { }) } to {
                compose.onNodeWithTag("next_time").assertIsDisplayed()
                compose.onNodeWithText(text(R.string.add_alarm)).assertIsDisplayed()
                compose.onNodeWithText(text(R.string.awake_yes)).assertIsDisplayed()
                // One row, and only the most urgent message.
                compose.onNodeWithText(text(R.string.fix)).assertDoesNotExist()
                compose.onNodeWithText(text(R.string.skip_or_pause)).performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("alarm_3").performScrollTo().assertIsDisplayed()
            }),
            "home_paused" to (@Composable { HomeScreen(paused, Upcoming(), emptyList(), { }, { }, { }, { }, { }, { _, _ -> }, { }) } to {
                compose.onNodeWithTag("next_time").assertIsDisplayed()
                compose.onNodeWithText(text(R.string.pause_end)).assertIsDisplayed()
                compose.onNodeWithText(text(R.string.add_alarm)).assertIsDisplayed()
            }),
            "skip_or_pause" to (@Composable { PauseScreen(paused, Upcoming(), { _, _ -> }, { }, { }) } to {
                compose.onNodeWithText(text(R.string.pause_end)).performScrollTo().assertIsDisplayed()
            }),
            "edit" to (@Composable { EditScreen(settings.alarms[0], settings, { }, { }, { }, { }, { }, { }) } to {
                compose.onNodeWithText(text(R.string.save)).assertIsDisplayed()
                compose.onNodeWithText(text(R.string.delete)).performScrollTo().assertIsDisplayed()
            }),
            "settings" to (@Composable { SettingsScreen(settings, false, { }, { _, _, _, _ -> true }, { }, { }, { }, { }, { }, { }, { }, { }) } to {
                compose.onNodeWithText(text(R.string.delete_data)).performScrollTo().assertIsDisplayed()
            }),
            "privacy" to (@Composable { PrivacyScreen { } } to {
                compose.onNodeWithText("Contact").performScrollTo().assertIsDisplayed()
            }),
            "health" to (@Composable { HealthScreen(health, { }, { }, { }, { }, { }, { }, { }) } to {
                compose.onNodeWithText(text(R.string.test_alarm)).performScrollTo().assertIsDisplayed()
            }),
            "phone" to (@Composable { PhoneStepsScreen(PhoneMaker.XIAOMI, { }, { }, { }) } to {
                compose.onNodeWithText(text(R.string.open_other_permissions)).performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("maker_OTHER").performScrollTo().assertIsDisplayed()
            }),
            "ringing" to (@Composable { RingingScreen(Instant.now(), 10, 60, { }, { }, { }) } to {
                // No scrolling here: a sleepy person must see both at once.
                compose.onNodeWithTag("snooze").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                compose.onNodeWithTag("dismiss").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            }),
        )
        val displays = listOf(
            Display("small", DpSize(320.dp, 533.dp), 1f), Display("small_200", DpSize(320.dp, 533.dp), 2f),
            Display("phone", DpSize(400.dp, 860.dp), 1f), Display("phone_200", DpSize(400.dp, 860.dp), 2f),
            Display("sideways", DpSize(780.dp, 360.dp), 1f), Display("sideways_200", DpSize(780.dp, 360.dp), 2f),
            Display("unfolded", DpSize(673.dp, 841.dp), 1f), Display("tablet", DpSize(1280.dp, 800.dp), 1f),
            Display("tablet_200", DpSize(1280.dp, 800.dp), 2f),
        )
        val folder = File(app.externalMediaDirs.first(), "screens").apply { mkdirs() }
        for ((screen, parts) in screens) for (display in displays) {
            show {
                DeviceConfigurationOverride(
                    DeviceConfigurationOverride.ForcedSize(display.size) then DeviceConfigurationOverride.FontScale(display.font),
                ) { Box(Modifier.testTag("frame")) { parts.first() } }
            }
            compose.onNodeWithTag("frame").captureToImage().asAndroidBitmap().let { picture ->
                File(folder, "${screen}_${display.name}.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            try {
                parts.second()
            } catch (e: AssertionError) {
                throw AssertionError("$screen on ${display.name}: ${e.message}", e)
            }
        }
    }

    private data class Display(val name: String, val size: DpSize, val font: Float)

    private fun hasRange(value: Float) =
        SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(value, -120f..120f, 47))

    private fun show(content: @Composable () -> Unit) {
        scenario!!.onActivity { activity -> activity.setContent { SunAlarmTheme { androidx.compose.runtime.key(content) { content() } } } }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    private fun saveDraftWith(alarm: Alarm) = show {
        EditScreen(alarm, AppSettings(true, berlin, alarms = listOf(alarm)), { }, { }, { }, null, { }, { })
    }
}
