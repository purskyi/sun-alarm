package app.sunalarm.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.sunalarm.R
import app.sunalarm.data.AppSettings
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmCalculator
import app.sunalarm.domain.Place
import app.sunalarm.health.PhoneMaker
import java.time.LocalTime
import java.time.ZoneId

/**
 * Where, how the alarm may show itself, and when the first one rings. One more step comes before the last on phones
 * whose maker stops apps, because those settings are the main thing a person can do there.
 */
@Composable
fun SetupScreen(
    place: Place?,
    locating: Boolean,
    onLocate: () -> Unit,
    onPlace: (Double, Double, String?, Place.Source) -> Boolean,
    /** True when the person wants to change the first alarm at once. */
    onFinish: (change: Boolean) -> Unit,
    maker: PhoneMaker = PhoneMaker.own(),
    onMessage: (Int) -> Unit = { },
    fallbackTime: LocalTime = AppSettings().fallbackTime,
) {
    var step by rememberSaveable { mutableIntStateOf(1) }
    val steps = if (maker.stopsApps) 4 else 3
    BackHandler(step > 1) { step-- }
    val colors = SunColors.at((step - 1) * 30f, Look.dark)
    NavigationIcons(white = Look.dark)
    val scroll = rememberScrollState()
    LaunchedEffect(step) { scroll.scrollTo(0) }

    Box(Modifier.fillMaxSize().background(Look.Paper).imePadding(), contentAlignment = Alignment.TopStart) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth()) {
                SunScene(SunPath.MORNING, { 0.5f + (step - 1) * 0.12f }, { colors }, Modifier.matchParentSize())
                Column(
                    Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(start = Look.Margin, end = Look.Margin, top = 16.dp, bottom = 276.dp),
                ) {
                    Text(stringResource(R.string.setup_step, step, steps), color = colors.ink, style = MaterialTheme.typography.labelLarge)
                    Text(
                        stringResource(
                            when (step) {
                                1 -> R.string.setup_welcome
                                2 -> R.string.setup_notifications
                                steps -> R.string.setup_first
                                else -> R.string.phone_steps_setup
                            },
                        ),
                        Modifier.fillMaxWidth().padding(top = 8.dp).semantics { heading() }, colors.ink,
                        style = MaterialTheme.typography.headlineMedium,
                    )
                }
            }
            Column(
                Modifier.widthIn(max = 640.dp).padding(horizontal = Look.Margin, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (step == 1) {
                    Text(stringResource(R.string.location_why))
                    PlacePicker(place, locating, onLocate, onPlace)
                    if (place != null) MainButton(stringResource(R.string.next), { step = 2 }, Modifier.fillMaxWidth())
                } else if (step == 2) {
                    PermissionStep { step++ }
                } else if (step < steps) {
                    Text(stringResource(R.string.phone_steps_intro))
                    Text(stringResource(R.string.phone_steps_later))
                    PhoneSteps(maker, maker, onMessage)
                    MainButton(stringResource(R.string.next), { step++ })
                } else {
                    FirstAlarm(place, fallbackTime)
                    MainButton(stringResource(R.string.keep_it), { onFinish(false) })
                    SideButton(stringResource(R.string.change), { onFinish(true) }, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** The exact time, because in summer it can be before 5 in the morning. */
@Composable
private fun FirstAlarm(place: Place?, fallbackTime: LocalTime) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val now by currentTime()
    val alarm = Alarm(id = 1)
    val ring = remember(place, now, zone) { AlarmCalculator.upcoming(alarm, now, place, zone, fallbackTime, 1, pause = null).first() }
    Text(formatDayAndTime(context, ring.trigger, zone), Modifier.fillMaxWidth().testTag("first_alarm"), style = MaterialTheme.typography.headlineMedium)
    if (ring.sunrise == null) Text(spokenLine(context, alarm, ring, zone)) else Text(stringResource(R.string.setup_first_alarm))
}

/** The permission is the strong button until it is given. "Not now" stays possible. */
@Composable
private fun PermissionStep(onDone: () -> Unit) {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(NotificationManager::class.java) }
    val hasNotifications = {
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val hasFullScreen = {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || manager.canUseFullScreenIntent()
    }
    var notifications by remember { mutableStateOf(hasNotifications()) }
    var fullScreen by remember { mutableStateOf(hasFullScreen()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notifications = hasNotifications()
        fullScreen = hasFullScreen()
    }
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) {
        notifications = it
        refused = !it
    }
    val activity = LocalActivity.current
    val allow = {
        // After two refusals Android stops asking, so the settings screen is the only way left.
        if (refused && activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == false) {
            openSafely(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        } else {
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        Unit
    }

    Text(stringResource(R.string.setup_notifications_why))
    when {
        !notifications -> MainButton(stringResource(R.string.allow_notifications), allow)
        !fullScreen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
            Text(stringResource(R.string.setup_full_screen_why))
            MainButton(
                stringResource(R.string.allow_full_screen),
                {
                    openSafely(
                        context,
                        Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.fromParts("package", context.packageName, null)),
                    )
                },
            )
        }
        else -> {
            MainButton(stringResource(R.string.next), onDone)
            return
        }
    }
    SideButton(stringResource(R.string.not_now), onDone, Modifier.fillMaxWidth())
}
