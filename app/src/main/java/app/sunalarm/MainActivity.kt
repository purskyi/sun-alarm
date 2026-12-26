package app.sunalarm

import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.sunalarm.alarm.RingService
import app.sunalarm.alarm.RingTitle
import app.sunalarm.alarm.RingingActivity
import app.sunalarm.alarm.RingingScreen
import app.sunalarm.clock.ClockModel
import app.sunalarm.clock.TimerActivity
import app.sunalarm.clock.TimerService
import app.sunalarm.data.AppSettings
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.SolsticeDay
import app.sunalarm.health.HealthCheck
import app.sunalarm.health.PhoneMaker
import app.sunalarm.health.PhoneNotice
import app.sunalarm.ui.Banner
import app.sunalarm.ui.ClockScreen
import app.sunalarm.ui.EditScreen
import app.sunalarm.ui.HealthScreen
import app.sunalarm.ui.HomeScreen
import app.sunalarm.ui.Look
import app.sunalarm.ui.PauseScreen
import app.sunalarm.ui.PhoneStepsScreen
import app.sunalarm.ui.PrivacyScreen
import app.sunalarm.ui.SettingsScreen
import app.sunalarm.ui.SetupScreen
import app.sunalarm.ui.SpecialDayOverlay
import app.sunalarm.ui.SpecialDaysScreen
import app.sunalarm.ui.StatusIcons
import app.sunalarm.ui.StopwatchScreen
import app.sunalarm.ui.SunAlarmTheme
import app.sunalarm.ui.SunColors
import app.sunalarm.ui.Tab
import app.sunalarm.ui.TimerScreen
import app.sunalarm.ui.editSky
import app.sunalarm.ui.ringsText
import app.sunalarm.ui.specialDayToPlay
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()
    private val clock: ClockModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        val light = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, Look.Black.toArgb())
        enableEdgeToEdge(dark, light)
        super.onCreate(savedInstanceState)
        // The volume keys change the alarm volume while the app is open.
        volumeControlStream = AudioManager.STREAM_ALARM
        // While this screen is visible Android shows only a small notification, so open the ringing screen here.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                RingService.ring.collect { ring ->
                    if (ring != null) {
                        startActivity(
                            RingingActivity.intent(
                                this@MainActivity, ring.startedAt, ring.snoozeMinutes, ring.fadeSeconds,
                                RingTitle.text(this@MainActivity, ring.alarmIds, ring.startedAt),
                            ),
                        )
                    } else {
                        model.onPlanMayHaveChanged()
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(PLAN_CHECK_MS)
                    model.onPlanMayHaveChanged()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // The screen of an alarm comes first. The timer shows its own as soon as the alarm is off.
                combine(TimerService.ringing, RingService.ring) { end, ring -> end.takeIf { ring == null } }.distinctUntilChanged().collect { end ->
                    if (end != null) startActivity(TimerActivity.intent(this@MainActivity, end))
                }
            }
        }
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            SunAlarmTheme(state.look.isDark(LocalConfiguration.current)) { SunAlarmRoot(model, clock) }
        }
    }

    override fun onResume() {
        super.onResume()
        model.onOpen()
        clock.onOpen()
    }

    private companion object {
        const val PLAN_CHECK_MS = 15_000L
    }
}

private enum class Route { HOME, EDIT, PREVIEW, SETTINGS, HEALTH, PRIVACY, PHONE, SKIP_OR_PAUSE, CLOCK, TIMER, STOPWATCH, SPECIAL_DAYS }

private val OWN_SKY = setOf(Route.HOME, Route.CLOCK, Route.TIMER, Route.STOPWATCH, Route.SPECIAL_DAYS)

@Composable
private fun SunAlarmRoot(model: AppViewModel, clock: ClockModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val draft by model.draft.collectAsStateWithLifecycle()
    var route by rememberSaveable { mutableStateOf(Route.HOME) }
    // Settings, the timer and the stopwatch go back to the main screen they were opened from.
    var tab by rememberSaveable { mutableStateOf(Tab.ALARM) }
    val main = if (tab == Tab.CLOCK) Route.CLOCK else Route.HOME
    // The steps for the phone open from Home and from the health check, and Back returns there.
    var beforePhone by rememberSaveable { mutableStateOf(Route.HEALTH) }
    // The travel message and the health check lead straight to the location.
    var openPlace by rememberSaveable { mutableStateOf(false) }
    val openSettings = { atPlace: Boolean ->
        openPlace = atPlace
        route = Route.SETTINGS
    }
    val openPhone = {
        if (route != Route.PHONE) beforePhone = route
        route = Route.PHONE
    }
    val context = LocalContext.current
    val resources = LocalResources.current
    val settings = state.settings
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            val text = if (it.ringsAt == null) resources.getString(it.text) else ringsText(context, it.ringsAt, ZoneId.systemDefault())
            val undo = it.deleted?.let { resources.getString(R.string.undo) }
            val answer = snackbar.showSnackbar(text, undo, duration = if (undo == null) SnackbarDuration.Short else SnackbarDuration.Long)
            if (answer == SnackbarResult.ActionPerformed) it.deleted?.let(model::restore)
            model.messageShown()
        }
    }

    // Health is read again on every return to the app, because permissions can change at any time.
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val health = remember(refresh, settings, state.scheduleVersion) { HealthCheck(context).run(settings) }
    val (homeBanners, problem) = remember(health, state.upcoming, state.phoneNotices) {
        banners(settings, context, state.upcoming.waitingForAnswer != null, state.phoneNotices)
    }
    val sky = when {
        !settings.setupDone -> 0f
        route == Route.EDIT -> draft?.let { editSky(it, settings, Instant.now(), ZoneId.systemDefault()) }
        route == Route.PREVIEW -> -120f
        else -> null
    }
    // The screens with a sky of their own set the icons themselves.
    if (!settings.setupDone || route !in OWN_SKY) {
        StatusIcons(white = if (sky == null) Look.dark else SunColors.at(sky, Look.dark).whiteInk, screen = route)
    }
    val onTab = { chosen: Tab ->
        tab = chosen
        route = if (chosen == Tab.CLOCK) Route.CLOCK else Route.HOME
    }
    val countdown by clock.countdown.collectAsStateWithLifecycle()
    val watch by clock.stopwatch.collectAsStateWithLifecycle()
    val cities by clock.cities.collectAsStateWithLifecycle()

    BackHandler(route != Route.HOME && settings.setupDone) {
        if (route == Route.CLOCK) tab = Tab.ALARM
        route = when (route) {
            Route.HEALTH, Route.PRIVACY -> Route.SETTINGS
            Route.PREVIEW -> Route.EDIT
            Route.SETTINGS, Route.TIMER, Route.STOPWATCH, Route.SPECIAL_DAYS -> main
            Route.PHONE -> beforePhone
            else -> Route.HOME
        }
    }

    // A special day plays once when the app is opened, but never in front of a question that decides about an alarm.
    val place = settings.place
    var specialDay by remember { mutableStateOf<SolsticeDay?>(null) }
    LaunchedEffect(refresh, state.loaded, settings.setupDone) {
        val free = state.loaded && settings.setupDone && route == main && Banner.AWAKE !in homeBanners && !RingService.isRinging
        if (free && place != null) specialDay = specialDayToPlay(context, place)
    }

    Box(Modifier.fillMaxSize().background(Look.Paper)) {
        val alarm = draft
        when {
            !state.loaded -> Unit
            !settings.setupDone -> SetupScreen(
                settings.place, state.locating, model::locate, model::setPlace,
                onFinish = { change ->
                    onTab(Tab.ALARM)
                    model.finishSetup()
                    if (change) {
                        model.edit(Alarm(id = 1))
                        route = Route.EDIT
                    }
                },
                onMessage = model::show,
                fallbackTime = settings.fallbackTime,
            )
            route == Route.EDIT && alarm != null -> EditScreen(
                alarm, settings, model::setDraft, model::show,
                onSave = {
                    // The screen shows when it rings, so a saved alarm is on, as in every clock app.
                    model.saveAlarm(alarm.copy(enabled = true))
                    route = Route.HOME
                },
                onDelete = if (alarm.id == 0) {
                    null
                } else {
                    {
                        model.deleteAlarm(alarm.id)
                        route = Route.HOME
                    }
                },
                onPreview = { route = Route.PREVIEW },
                onBack = { route = Route.HOME },
                changed = model.draftChanged,
            )
            route == Route.PREVIEW && alarm != null -> Preview(alarm) { route = Route.EDIT }
            route == Route.SETTINGS -> SettingsScreen(
                settings, state.locating, model::locate, model::setPlace, model::setFallbackTime, model::setEveningCheck, model::setLoud, model::setEarlyNotice,
                look = state.look,
                onLook = model::setLook,
                onHealth = { route = Route.HEALTH },
                onPolicy = { route = Route.PRIVACY },
                onDeleteAll = {
                    model.deleteAllData()
                    clock.deleteEverything()
                },
                onBack = { route = main },
                openPlace = openPlace,
            )
            route == Route.SKIP_OR_PAUSE -> PauseScreen(settings, state.upcoming, model::setSkip, model::setPause) { route = Route.HOME }
            route == Route.PRIVACY -> PrivacyScreen { route = Route.SETTINGS }
            route == Route.HEALTH -> HealthScreen(
                health, { refresh++ }, model::reschedule, { openSettings(true) }, model::show, openPhone, model::testAlarm,
                onBack = { route = Route.SETTINGS },
            )
            route == Route.CLOCK -> ClockScreen(
                settings.place, cities, countdown, clock.lastTyped, watch, onTab,
                onSettings = { openSettings(false) },
                onTimer = { route = Route.TIMER },
                onStartTimer = {
                    clock.startTimer(clock.lastTyped)
                    route = Route.TIMER
                },
                onStopwatch = { route = Route.STOPWATCH },
                onStartStopwatch = {
                    clock.toggleStopwatch()
                    route = Route.STOPWATCH
                },
                onAdd = { if (!clock.addCity(it)) model.show(R.string.too_many_cities) },
                onRemove = clock::removeCity,
                onSpecialDays = { route = Route.SPECIAL_DAYS },
            )
            route == Route.TIMER -> TimerScreen(
                countdown, clock.lastTyped, { route = main }, clock::startTimer, clock::pauseTimer, clock::resumeTimer, clock::addMinute,
                clock::stopTimer,
            )
            route == Route.STOPWATCH -> StopwatchScreen(watch, { route = main }, clock::toggleStopwatch, clock::lap, clock::resetStopwatch)
            route == Route.PHONE -> PhoneStepsScreen(PhoneMaker.own(), model::show, model::testAlarm, onBack = { route = beforePhone })
            route == Route.SPECIAL_DAYS && place != null -> SpecialDaysScreen(place) { route = main }
            else -> HomeScreen(
                settings, state.upcoming, homeBanners,
                onBanner = {
                    when (it) {
                        Banner.AWAKE -> model.confirmAwake()
                        Banner.TRAVEL -> openSettings(true)
                        Banner.PROBLEM, Banner.VOLUME -> route = Route.HEALTH
                        Banner.LOST, Banner.STOPPED, Banner.UPDATED -> {
                            model.noticeSeen(PhoneNotice.valueOf(it.name))
                            openPhone()
                        }
                    }
                },
                onEdit = {
                    model.edit(it ?: Alarm(id = 0))
                    route = Route.EDIT
                },
                onToggle = model::switchAlarm,
                onSettings = { openSettings(false) },
                onSkipOrPause = { route = Route.SKIP_OR_PAUSE },
                onSkip = { alarm, date -> model.setSkip(alarm.id, date) },
                onEndPause = { model.setPause(null) },
                onTab = onTab,
                countdown = countdown,
                onTimer = { route = Route.TIMER },
                onSpecialDays = { route = Route.SPECIAL_DAYS },
                problem = problem,
            )
        }
        specialDay?.let { day -> if (place != null) SpecialDayOverlay(day, place) { specialDay = null } }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}

private fun banners(
    settings: AppSettings,
    context: Context,
    waitingForAnswer: Boolean,
    notices: Set<PhoneNotice>,
): Pair<List<Banner>, Int> {
    val problems = HealthCheck(context).serious(settings).map { it.title }
    val problem = problems.firstOrNull { it != R.string.health_volume }
    val banners = buildList {
        if (waitingForAnswer) add(Banner.AWAKE)
        if (R.string.health_volume in problems) add(Banner.VOLUME)
        if (problem != null) add(Banner.PROBLEM)
        notices.sorted().forEach { add(Banner.valueOf(it.name)) }
        val offset = ZoneId.systemDefault().rules.getStandardOffset(Instant.now()).totalSeconds
        val saved = settings.place?.standardOffsetSeconds
        if (saved != null && saved != offset) add(Banner.TRAVEL)
    }
    return banners to problemText(problem)
}

/** Names what is wrong, so that the person knows it before opening the health check. */
private fun problemText(title: Int?): Int = when (title) {
    R.string.health_notifications -> R.string.problem_notifications
    R.string.health_full_screen -> R.string.problem_full_screen
    R.string.health_exact -> R.string.problem_exact
    R.string.health_dnd -> R.string.problem_dnd
    R.string.health_background -> R.string.problem_background
    R.string.health_storage -> R.string.problem_storage
    R.string.health_next -> R.string.problem_next
    else -> R.string.problem_banner
}

/** The ringing screen without sound, faster than in the morning. */
@Composable
private fun Preview(alarm: Alarm, onEnd: () -> Unit) {
    val start = remember { Instant.now() }
    RingingScreen(
        start, alarm.snoozeMinutes, fadeSeconds = 12, onBrightness = { }, onSnooze = onEnd, onDismiss = onEnd,
        title = stringResource(R.string.preview_silent), onBack = onEnd,
    )
}
