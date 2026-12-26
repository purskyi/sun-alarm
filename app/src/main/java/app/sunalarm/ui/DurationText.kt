package app.sunalarm.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.sunalarm.R
import app.sunalarm.clock.momentNow
import app.sunalarm.domain.Moment
import kotlinx.coroutines.delay
import java.util.Locale

/** "4:05" or "1:04:05". Parts of a second are left out. */
fun formatDuration(locale: Locale, ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    return if (seconds >= 3_600) {
        "%d:%02d:%02d".format(locale, seconds / 3_600, seconds / 60 % 60, seconds % 60)
    } else {
        "%d:%02d".format(locale, seconds / 60, seconds % 60)
    }
}

/** What is left on a timer. Rounded up, so that 0:00 appears exactly at the end. */
fun formatLeft(locale: Locale, ms: Long): String = formatDuration(locale, (ms + 999).coerceAtLeast(0))

/** With tenths or hundredths of a second, for the stopwatch. */
fun formatExact(locale: Locale, ms: Long, digits: Int): String {
    val part = if (digits == 1) ms % 1_000 / 100 else ms % 1_000 / 10
    return formatDuration(locale, ms) + "." + "%0${digits}d".format(locale, part)
}

/** "7 h 59 min", "5 h" or "30 min". */
fun hoursText(context: Context, minutes: Long): String = when {
    minutes < 60 -> context.getString(R.string.minutes_short, minutes.toInt())
    minutes % 60 == 0L -> context.getString(R.string.only_hours, (minutes / 60).toInt())
    else -> context.getString(R.string.hours_minutes, (minutes / 60).toInt(), (minutes % 60).toInt())
}

/** "2 min 5 s", for small differences. */
fun secondsText(context: Context, seconds: Long): String = when {
    seconds < 60 -> context.getString(R.string.only_seconds, seconds.toInt())
    seconds >= 3_600 -> hoursText(context, seconds / 60)
    else -> context.getString(R.string.minutes_seconds, (seconds / 60).toInt(), (seconds % 60).toInt())
}

/** The current moment. It moves on every [stepMs] while something is [running] and the screen is visible. */
@Composable
fun currentMoment(running: Boolean, stepMs: Long): State<Moment> {
    val context = LocalContext.current
    val now = remember { mutableStateOf(momentNow(context)) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, running) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            do {
                now.value = momentNow(context)
                delay(stepMs)
            } while (running)
        }
    }
    return now
}
