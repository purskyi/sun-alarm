package app.sunalarm.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.sunalarm.R
import app.sunalarm.domain.Place
import app.sunalarm.health.PhoneMaker

/**
 * Two short steps: where, then how the alarm may show itself. A third one follows on phones whose maker stops apps,
 * because those settings are the main thing a person can do there.
 */
@Composable
fun SetupScreen(
    place: Place?,
    locating: Boolean,
    onLocate: () -> Unit,
    onPlace: (Double, Double, String?, Place.Source) -> Boolean,
    onFinish: () -> Unit,
    maker: PhoneMaker = PhoneMaker.own(),
    onMessage: (Int) -> Unit = { },
) {
    var step by rememberSaveable { mutableIntStateOf(1) }
    val steps = if (maker.stopsApps) 3 else 2
    BackHandler(step > 1) { step-- }
    val colors = SunColors.at((step - 1) * 30f)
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
                                else -> R.string.phone_steps_setup
                            },
                        ),
                        Modifier.padding(top = 8.dp).semantics { heading() }, colors.ink,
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
                } else {
                    if (step == 2) {
                        PermissionStep()
                    } else {
                        Text(stringResource(R.string.phone_steps_intro))
                        Text(stringResource(R.string.phone_steps_later))
                        PhoneSteps(maker, maker, onMessage)
                    }
                    if (step < steps) {
                        MainButton(stringResource(R.string.next), { step++ }, Modifier.fillMaxWidth())
                    } else {
                        Text(stringResource(R.string.setup_first_alarm), Modifier.padding(top = 8.dp))
                        MainButton(stringResource(R.string.finish_setup), onFinish, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionStep() {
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
    val ask = rememberLauncherForActivityResult(RequestPermission()) { notifications = it }

    Text(stringResource(R.string.setup_notifications_why))
    if (!notifications) {
        SideButton(
            stringResource(R.string.allow_notifications), { ask.launch(Manifest.permission.POST_NOTIFICATIONS) },
            Modifier.fillMaxWidth(),
        )
    }
    if (!fullScreen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        Text(stringResource(R.string.setup_full_screen_why))
        SideButton(
            stringResource(R.string.allow_full_screen),
            {
                openSafely(
                    context,
                    Intent(
                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.fromParts("package", context.packageName, null),
                    ),
                )
            },
            Modifier.fillMaxWidth(),
        )
    }
}
