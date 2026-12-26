package app.sunalarm.clock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import app.sunalarm.R
import app.sunalarm.alarm.RingingActivity
import app.sunalarm.alarm.RoundButton
import app.sunalarm.data.LookStore
import app.sunalarm.domain.Countdown
import app.sunalarm.ui.BigClock
import app.sunalarm.ui.Look
import app.sunalarm.ui.StatusIcons
import app.sunalarm.ui.SunAlarmTheme
import app.sunalarm.ui.SunColors
import app.sunalarm.ui.SunPath
import app.sunalarm.ui.SunScene
import app.sunalarm.ui.formatDuration
import app.sunalarm.ui.locale
import kotlinx.coroutines.delay
import java.time.Instant

/**
 * "Time is up", also over the lock screen. Like the screen of the alarm it runs in its own process and only sends
 * commands. [TimerService] closes it when an alarm starts, so it never covers one.
 */
class TimerActivity : ComponentActivity() {
    private val ended = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val alarm = intent.getBundleExtra(TimerService.EXTRA_ALARM)
            // Behind a dark screen Android opens the alarm by itself.
            if (alarm != null && !isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                runCatching { startActivity(RingingActivity.intent(context, alarm)) }
            }
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_ALARM
        ContextCompat.registerReceiver(this, ended, IntentFilter(TimerService.ACTION_ENDED), ContextCompat.RECEIVER_NOT_EXPORTED)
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
        val end = intent.getLongExtra(EXTRA_ENDED, now).coerceIn(now - Countdown.RING_LIMIT_MS, now)
        // Read once, so that the picture does not change under a finger when the phone turns light at sunrise.
        val dark = LookStore(this).load().isDark(resources.configuration)
        setContent {
            SunAlarmTheme(dark) {
                // Closes a left-over screen: the service answers with ACTION_ENDED when nothing rings, or when an alarm does.
                LaunchedEffect(Unit) {
                    while (true) {
                        send(TimerService.ACTION_CHECK)
                        delay(5_000)
                    }
                }
                TimerEndedScreen(end, onStop = { sendAndClose(TimerService.ACTION_STOP) }, onPlus = { sendAndClose(TimerService.ACTION_PLUS) })
            }
        }
    }

    private fun send(action: String) {
        runCatching { startService(TimerService.intent(this, action)) }
    }

    private fun sendAndClose(action: String) {
        send(action)
        finish()
    }

    companion object {
        private const val EXTRA_ENDED = "ended_at"

        fun intent(context: Context, endedAt: Instant): Intent = Intent(context, TimerActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
            .putExtra(EXTRA_ENDED, endedAt.toEpochMilli())
    }
}

/** The sun has set, because the time is over. The clock counts how long ago that was. */
@Composable
fun TimerEndedScreen(endedAtMs: Long, onStop: () -> Unit, onPlus: () -> Unit) {
    // Back does nothing, so the ringing cannot be hidden by accident.
    BackHandler { }
    var over by remember(endedAtMs) { mutableLongStateOf(System.currentTimeMillis() - endedAtMs) }
    LaunchedEffect(endedAtMs) {
        while (true) {
            over = (System.currentTimeMillis() - endedAtMs).coerceAtLeast(0)
            delay(250)
        }
    }
    val colors = SunColors.at(-60f, Look.dark)
    StatusIcons(white = true, navigationToo = true)
    Box(Modifier.fillMaxSize()) {
        SunScene(SunPath.DAY, { 1f }, { colors }, Modifier.fillMaxSize(), raised = true)
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val largest = if (maxHeight < 480.dp) 72.sp else 134.sp
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.padding(vertical = 16.dp)) {
                    Text(
                        stringResource(R.string.timer_ended), Modifier.padding(horizontal = Look.Margin), colors.ink,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    val time = "+" + formatDuration(locale(LocalContext.current), over)
                    BigClock(time, colors.ink, largest, Modifier.testTag("timer_over"))
                }
                Column(
                    Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = Look.Margin, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    RoundButton(stringResource(R.string.plus_minute), onPlus, Modifier.testTag("timer_plus"))
                    RoundButton(stringResource(R.string.stop), onStop, Modifier.testTag("timer_stop"))
                }
            }
        }
    }
}
