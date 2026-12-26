package app.sunalarm.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Bundle
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.sunalarm.R
import app.sunalarm.data.LookStore
import app.sunalarm.data.PlanStore
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.Solstice
import app.sunalarm.ui.BigClock
import app.sunalarm.ui.DayMotion
import app.sunalarm.ui.DayScene
import app.sunalarm.ui.Look
import app.sunalarm.ui.SpecialDayStore
import app.sunalarm.ui.StatusIcons
import app.sunalarm.ui.SunAlarmTheme
import app.sunalarm.ui.SunColors
import app.sunalarm.ui.SunPath
import app.sunalarm.ui.SunScene
import app.sunalarm.ui.currentTime
import app.sunalarm.ui.dayMoment
import app.sunalarm.ui.formatTime
import app.sunalarm.ui.reducedMotion
import app.sunalarm.ui.solsticeName
import app.sunalarm.ui.solsticeToday
import app.sunalarm.ui.sunriseNear
import app.sunalarm.ui.sunriseNearText
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * The screen over the lock screen. It offers only Snooze and Dismiss and opens nothing else.
 * It runs in its own process and only sends commands to [RingService], which keeps ringing without it.
 */
class RingingActivity : ComponentActivity() {
    private val ended = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_ALARM
        ContextCompat.registerReceiver(
            this, ended, IntentFilter(RingService.ACTION_ENDED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        show(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        show(intent)
    }

    override fun onDestroy() {
        unregisterReceiver(ended)
        super.onDestroy()
    }

    private fun show(intent: Intent) {
        val now = System.currentTimeMillis()
        val startedAt = Instant.ofEpochMilli(
            intent.getLongExtra(EXTRA_STARTED, now).coerceIn(now - RingService.RING_LIMIT_MS, now),
        )
        val snooze = intent.getIntExtra(EXTRA_SNOOZE, 10).takeIf { it in Alarm.SNOOZE_CHOICES } ?: 10
        val fade = intent.getIntExtra(EXTRA_FADE, 60).coerceIn(0, Alarm.MAX_FADE)
        val title = mutableStateOf(intent.getStringExtra(EXTRA_TITLE))
        // Read once, so that the picture does not change under a finger when the phone turns light at sunrise.
        val dark = LookStore(this).load().isDark(resources.configuration)
        setContent {
            SunAlarmTheme(dark) {
                CloseWhenSilent { title.value = it }
                var play by rememberSaveable { mutableStateOf(false) }
                val solstice by produceState<Solstice?>(null) {
                    val today = solsticeToday(this@RingingActivity) ?: return@produceState
                    if (SpecialDayStore(this@RingingActivity, SpecialDayStore.RINGING).firstTime(LocalDate.now())) play = true
                    value = today
                }
                val sunrise by produceState<Instant?>(null) { value = sunriseNear(this@RingingActivity, Instant.now()) }
                RingingScreen(
                    startedAt, snooze, fade, ::setBrightness,
                    onSnooze = { send(RingService.ACTION_SNOOZE) },
                    onDismiss = { send(RingService.ACTION_DISMISS) },
                    title = title.value,
                    solstice = solstice,
                    playDay = play,
                    sunrise = sunrise,
                )
            }
        }
    }

    /**
     * Closes a left-over screen if the service has stopped without telling us. A missing file is not enough to know
     * that, because a full phone cannot save it, so the service is asked. It answers with ACTION_ENDED.
     * Also passes on the new title when a second alarm joins the ring.
     */
    @Composable
    private fun CloseWhenSilent(onTitle: (String) -> Unit) {
        LaunchedEffect(Unit) {
            val store = PlanStore(this@RingingActivity)
            var ids = store.loadActive()?.alarmIds
            while (true) {
                delay(2_000)
                val active = store.loadActive()
                if (active != null) {
                    if (active.alarmIds != ids) onTitle(RingTitle.text(this@RingingActivity, active.alarmIds, active.startedAt))
                    ids = active.alarmIds
                    continue
                }
                runCatching { startService(RingService.intent(this@RingingActivity, RingService.ACTION_CHECK)) }
                delay(13_000)
            }
        }
    }

    private fun send(action: String) {
        runCatching { startService(RingService.intent(this, action)) }
        finish()
    }

    private fun setBrightness(level: Float) {
        window.attributes = window.attributes.apply { screenBrightness = level.coerceIn(0.02f, 1f) }
    }

    companion object {
        private const val EXTRA_STARTED = "started_at"
        private const val EXTRA_SNOOZE = "snooze_minutes"
        private const val EXTRA_FADE = "fade_seconds"
        private const val EXTRA_TITLE = "title"

        fun intent(context: Context, startedAt: Instant, snoozeMinutes: Int, fadeSeconds: Int, title: String? = null): Intent =
            Intent(context, RingingActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
                .putExtra(EXTRA_STARTED, startedAt.toEpochMilli())
                .putExtra(EXTRA_SNOOZE, snoozeMinutes)
                .putExtra(EXTRA_FADE, fadeSeconds)
                .putExtra(EXTRA_TITLE, title)

        /** [extras] are those of another intent for this screen. */
        fun intent(context: Context, extras: Bundle): Intent = Intent(context, RingingActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION).putExtras(extras)
    }
}

@Composable
fun RingingScreen(
    startedAt: Instant,
    snoozeMinutes: Int,
    fadeSeconds: Int,
    onBrightness: (Float) -> Unit,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
    solstice: Solstice? = null,
    /** Shows the animation of the special day once, behind the time and the buttons. */
    playDay: Boolean = false,
    sunrise: Instant? = null,
    /** Only for the preview. */
    onBack: (() -> Unit)? = null,
) {
    // Back does nothing while an alarm rings, so it cannot be hidden by accident.
    BackHandler { onBack?.invoke() }
    val context = LocalContext.current
    val now by currentTime()
    val still = reducedMotion()
    var progress by remember { mutableFloatStateOf(if (still) 1f else 0f) }
    var slid by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(startedAt, fadeSeconds, still) {
        val length = fadeSeconds.coerceAtLeast(5) * 1_000f
        do {
            val part = (Duration.between(startedAt, Instant.now()).toMillis() / length).coerceIn(0f, 1f)
            if (!still) progress = part
            // Brightness grows with the sound, also when the picture stands still.
            onBrightness(0.05f + 0.95f * part)
            delay(if (still) 1_000 else 50)
        } while (part < 1f)
    }
    // From two hours before sunrise to one hour after it. Sliding the button lifts the sun as well.
    val minutes = { maxOf(-120f + 180f * progress, -120f + 240f * slid) }
    // The special day lies between the usual picture and the buttons, and goes as soon as the person slides to turn off.
    val moment by dayMoment(solstice?.takeIf { playDay || still }, still)
    val dayAlpha = { if (solstice == null || slid > 0) 0f else if (still) 1f else DayMotion.alpha(moment) }
    val dark = Look.dark
    val ink by remember(solstice, still, dark) {
        derivedStateOf {
            (if (solstice != null && dayAlpha() > 0.5f) DayMotion.at(solstice, moment, dark).colors else SunColors.at(minutes(), dark)).ink
        }
    }

    StatusIcons(white = ink == Look.White, navigationToo = true)
    val clock: @Composable (Modifier, TextUnit, Boolean) -> Unit = { modifier, largest, room ->
        Column(modifier.padding(vertical = 16.dp)) {
            Text(
                title ?: stringResource(R.string.ringing_title), Modifier.padding(horizontal = Look.Margin).testTag("ringing_title"), ink,
                style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            BigClock(formatTime(context, now, ZoneId.systemDefault()), ink, largest, Modifier.testTag("ringing_time"))
            sunrise?.takeIf { room }?.let { sunriseNearText(context, it, now) }?.let {
                Text(it, Modifier.padding(horizontal = Look.Margin).testTag("ringing_sunrise"), ink, style = MaterialTheme.typography.titleMedium)
            }
            if (solstice != null && room) {
                Text(
                    stringResource(solsticeName(solstice)), Modifier.padding(horizontal = Look.Margin).testTag("ringing_solstice"), ink,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
    val buttons: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.padding(horizontal = Look.Margin, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            RoundButton(stringResource(R.string.snooze_for, snoozeMinutes), onSnooze, Modifier.testTag("snooze"))
            val screenReader = remember {
                context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
            }
            if (screenReader) {
                RoundButton(stringResource(R.string.dismiss), onDismiss, Modifier.testTag("dismiss"))
            } else {
                SlideToDismiss({ SunColors.at(minutes(), dark).sun }, { slid = it }, onDismiss, Modifier.testTag("dismiss"))
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        SunScene(SunPath.MORNING, { (minutes() + 120) / 240 }, { SunColors.at(minutes(), dark) }, Modifier.fillMaxSize(), raised = true, solstice = solstice)
        if (solstice != null) {
            BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = dayAlpha() }) {
                DayScene(solstice, { moment }, Modifier.fillMaxSize(), raised = true, beside = maxHeight < 480.dp && maxWidth > maxHeight)
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            // On a small phone with large text the buttons need the space more than the name of the day.
            val room = maxHeight / LocalDensity.current.fontScale >= 400.dp
            // Both buttons are always in view, also on a phone held sideways.
            if (maxHeight < 480.dp && maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    clock(Modifier.weight(1f).verticalScroll(rememberScrollState()), 72.sp, true)
                    buttons(Modifier.weight(1f).verticalScroll(rememberScrollState()))
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    clock(Modifier, 134.sp, room)
                    buttons(Modifier.widthIn(max = 480.dp).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
fun RoundButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) = Box(
    modifier.fillMaxWidth().background(Look.White, CircleShape).clip(CircleShape)
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 24.dp, vertical = 12.dp),
    contentAlignment = Alignment.Center,
) { Text(text, color = Look.Black, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge) }

private val PRESS_KEYS = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

/** A sun to slide to the other side. Switch and keyboard users get it as a normal button. */
@Composable
private fun SlideToDismiss(sun: () -> Color, onSlide: (Float) -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.dismiss)
    var moved by remember { mutableFloatStateOf(0f) }
    var done by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    // The black track would disappear on a dark sky, so there it always has an outline.
    val edge = if (focused || Look.dark) Look.White else Color.Transparent
    BoxWithConstraints(
        modifier.fillMaxWidth().height(72.dp).background(Look.Black, CircleShape)
            .border(if (focused) 4.dp else 2.dp, edge, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent {
                if (it.key !in PRESS_KEYS) return@onKeyEvent false
                if (it.type == KeyEventType.KeyUp) onDismiss()
                true
            }
            .focusable()
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = label
                onClick(label) {
                    onDismiss()
                    true
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val limit = with(LocalDensity.current) { (maxWidth - 72.dp).toPx() }
        Text(
            stringResource(R.string.slide_to_dismiss), Modifier.fillMaxWidth().padding(start = 80.dp, end = 24.dp),
            // The lines follow the size of the letters, so that two of them fit into the track with large text.
            color = Look.White, style = MaterialTheme.typography.titleLarge.copy(lineHeight = 1.15.em), maxLines = 2,
            autoSize = TextAutoSize.StepBased(10.sp, 20.sp, 1.sp),
        )
        Box(
            Modifier.offset { IntOffset(moved.roundToInt(), 0) }.size(72.dp)
                .drawBehind { drawCircle(sun()) }
                .draggable(
                    rememberDraggableState {
                        moved = (moved + it).coerceIn(0f, limit)
                        onSlide(moved / limit)
                    },
                    Orientation.Horizontal,
                    // On a right-to-left phone the sun starts at the right, so sliding to the left counts as forward.
                    reverseDirection = LocalLayoutDirection.current == LayoutDirection.Rtl,
                    onDragStopped = {
                        if (moved > limit * 0.8f && !done) {
                            done = true
                            onDismiss()
                        } else {
                            moved = 0f
                            onSlide(0f)
                        }
                    },
                ),
        )
    }
}
