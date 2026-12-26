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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.sunalarm.alarm.RingService
import app.sunalarm.alarm.RingingActivity
import app.sunalarm.alarm.RingTitle
import app.sunalarm.alarm.RingingScreen
import app.sunalarm.clock.ClockModel
import app.sunalarm.clock.TimerActivity
import app.sunalarm.clock.TimerService
import app.sunalarm.data.AppSettings
import app.sunalarm.domain.Alarm
import app.sunalarm.health.HealthCheck
import app.sunalarm.health.PhoneMaker
import app.sunalarm.health.PhoneNotice
import app.sunalarm.ui.Banner
import app.sunalarm.ui.ClockScreen
import app.sunalarm.ui.EditScreen
import app.sunalarm.ui.HealthScreen
import app.sunalarm.ui.HomeScreen
import app.sunalarm.ui.Look
import app.sunalarm.ui.PhoneStepsScreen
import app.sunalarm.ui.PrivacyScreen
import app.sunalarm.ui.SettingsScreen
import app.sunalarm.ui.SetupScreen
import app.sunalarm.ui.StatusIcons
import app.sunalarm.ui.StopwatchScreen
import app.sunalarm.ui.SunAlarmTheme
import app.sunalarm.ui.SunColors
import app.sunalarm.ui.Tab
import app.sunalarm.ui.TimerScreen
import kotlinx.coroutines.delay
import app.sunalarm.ui.editSky
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()
    private val clock: ClockModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        val light = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, Look.Ink.toArgb())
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
        setContent { SunAlarmTheme { SunAlarmRoot(model, clock) } }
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

private enum class Route { HOME, EDIT, PREVIEW, SETTINGS, HEALTH, PRIVACY, PHONE, CLOCK, TIMER, STOPWATCH }

private val OWN_SKY = setOf(Route.HOME, Route.CLOCK, Route.TIMER, Route.STOPWATCH)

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
            snackbar.showSnackbar(resources.getString(it))
            model.messageShown()
        }
    }

    // Health is read again on every return to the app, because permissions can change at any time.
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val health = remember(refresh, settings, state.scheduleVersion) { HealthCheck(context).run(settings) }
    val homeBanners = remember(health, state.upcoming, state.phoneNotices) {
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
        StatusIcons(white = sky != null && SunColors.at(sky).ink == Look.Paper, screen = route)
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
            Route.SETTINGS, Route.TIMER, Route.STOPWATCH -> main
            Route.PHONE -> beforePhone
            else -> Route.HOME
        }
    }

    Box(Modifier.fillMaxSize().background(Look.Paper)) {
        val alarm = draft
        when {
            !state.loaded -> Unit
            !settings.setupDone -> SetupScreen(
                settings.place, state.locating, model::locate, model::setPlace,
                onFinish = {
                    onTab(Tab.ALARM)
                    model.finishSetup()
                },
                onMessage = model::show,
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
            )
            route == Route.PREVIEW && alarm != null -> Preview(alarm) { route = Route.EDIT }
            route == Route.SETTINGS -> SettingsScreen(
                settings, state.locating, model::locate, model::setPlace, model::setFallbackTime, model::setEveningCheck, model::setLoud,
                onHealth = { route = Route.HEALTH },
                onPolicy = { route = Route.PRIVACY },
                onDeleteAll = {
                    model.deleteAllData()
                    clock.deleteEverything()
                },
                onBack = { route = main },
            )
            route == Route.PRIVACY -> PrivacyScreen { route = Route.SETTINGS }
            route == Route.HEALTH -> HealthScreen(
                health, { refresh++ }, model::reschedule, { route = Route.SETTINGS }, model::show, openPhone, model::testAlarm,
                onBack = { route = Route.SETTINGS },
            )
            route == Route.CLOCK -> ClockScreen(
                settings.place, cities, countdown, clock.lastTyped, watch, onTab,
                onSettings = { route = Route.SETTINGS },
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
            )
            route == Route.TIMER -> TimerScreen(
                countdown, clock.lastTyped, { route = main }, clock::startTimer, clock::pauseTimer, clock::resumeTimer, clock::addMinute,
                clock::stopTimer,
            )
            route == Route.STOPWATCH -> StopwatchScreen(watch, { route = main }, clock::toggleStopwatch, clock::lap, clock::resetStopwatch)
            route == Route.PHONE -> PhoneStepsScreen(PhoneMaker.own(), model::show, model::testAlarm, onBack = { route = beforePhone })
            else -> HomeScreen(
                settings, state.upcoming, homeBanners,
                onBanner = {
                    when (it) {
                        Banner.AWAKE -> model.confirmAwake()
                        Banner.TRAVEL -> route = Route.SETTINGS
                        Banner.PROBLEM, Banner.VOLUME -> route = Route.HEALTH
                        Banner.LOST, Banner.STOPPED, Banner.UPDATED -> {
                            model.noticeSeen(PhoneNotice.valueOf(it.name))
                            openPhone()
                        }
                    }
                },
                onEdit = {
                    model.setDraft(it ?: Alarm(id = 0))
                    route = Route.EDIT
                },
                onToggle = model::switchAlarm,
                onSettings = { route = Route.SETTINGS },
                onTab = onTab,
                countdown = countdown,
                onTimer = { route = Route.TIMER },
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}

private fun banners(
    settings: AppSettings,
    context: Context,
    waitingForAnswer: Boolean,
    notices: Set<PhoneNotice>,
): List<Banner> = buildList {
    if (waitingForAnswer) add(Banner.AWAKE)
    val problems = HealthCheck(context).serious(settings).map { it.title }
    if (R.string.health_volume in problems) add(Banner.VOLUME)
    if (problems.any { it != R.string.health_volume }) add(Banner.PROBLEM)
    notices.sorted().forEach { add(Banner.valueOf(it.name)) }
    val offset = ZoneId.systemDefault().rules.getStandardOffset(Instant.now()).totalSeconds
    val saved = settings.place?.standardOffsetSeconds
    if (saved != null && saved != offset) add(Banner.TRAVEL)
}

/** The ringing screen without sound, faster than in the morning. */
@Composable
private fun Preview(alarm: Alarm, onEnd: () -> Unit) {
    val start = remember { Instant.now() }
    RingingScreen(start, alarm.snoozeMinutes, fadeSeconds = 12, onBrightness = { }, onSnooze = onEnd, onDismiss = onEnd, title = alarm.label)
}
