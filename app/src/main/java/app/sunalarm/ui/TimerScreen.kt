package app.sunalarm.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.sunalarm.R
import app.sunalarm.domain.Countdown
import app.sunalarm.domain.Countdown.Phase
import java.time.ZoneId

@Composable
fun TimerScreen(
    countdown: Countdown?,
    lastTyped: Long,
    onBack: () -> Unit,
    onStart: (Long) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onPlus: () -> Unit,
    onStop: () -> Unit,
) = if (countdown == null) SetTimer(lastTyped, onBack, onStart) else RunningTimer(countdown, onBack, onPause, onResume, onPlus, onStop)

/** Type the time on large keys, or take one of the usual ones. */
@Composable
private fun SetTimer(lastTyped: Long, onBack: () -> Unit, onStart: (Long) -> Unit) {
    var digits by rememberSaveable { mutableStateOf(Countdown.toDigits(lastTyped)) }
    // The time from last time is a suggestion. The first key replaces it.
    var suggested by rememberSaveable { mutableStateOf(true) }
    val colors = SunColors.at(0f, Look.dark)
    StatusIcons(white = colors.whiteInk)
    val press = { key: String ->
        digits = ((if (suggested) "" else digits) + key).trimStart('0').takeLast(6)
        suggested = false
    }
    TwoParts(
        scene = { Box(it.background(colors.sky)) },
        header = { clockSize ->
            WordButton(stringResource(R.string.back), onBack, colors.ink)
            Text(
                stringResource(R.string.timer_set), Modifier.padding(horizontal = Look.Margin), colors.ink,
                style = MaterialTheme.typography.labelLarge,
            )
            BigClock(typedText(digits), colors.ink, clockSize, Modifier.testTag("timer_time"))
        },
        button = { BottomButton(stringResource(R.string.start), { onStart(Countdown.fromDigits(digits)) }, colors, Countdown.fromDigits(digits) > 0) },
        space = 12.dp,
    ) {
        Column(Modifier.padding(horizontal = Look.Margin, vertical = 14.dp)) {
            BoxWithConstraints(Modifier.padding(bottom = 14.dp)) {
                // Every button is at least 48 dp wide, so a narrow screen gets two rows.
                val inRow = if (maxWidth < 310.dp) 3 else PRESETS.size
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PRESETS.chunked(inRow).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { minutes ->
                                val ms = minutes * Countdown.MINUTE_MS
                                val spoken = stringResource(R.string.minutes_short, minutes)
                                Pill(
                                    "$minutes", Countdown.fromDigits(digits) == ms,
                                    {
                                        digits = Countdown.toDigits(ms)
                                        suggested = true
                                    },
                                    Modifier.weight(1f), spoken,
                                )
                            }
                        }
                    }
                }
            }
            // Number keys run from left to right in every language.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                KEYS.forEach { row ->
                    Rule()
                    Row(Modifier.fillMaxWidth()) { row.forEach { key -> Key(key, Modifier.weight(1f)) { press(key) } } }
                }
                Rule()
                Row(Modifier.fillMaxWidth()) {
                    Key("00", Modifier.weight(1f)) { press("00") }
                    Key("0", Modifier.weight(1f)) { press("0") }
                    Key("⌫", Modifier.weight(1f), stringResource(R.string.delete_digit)) {
                        digits = digits.dropLast(1)
                        suggested = false
                    }
                }
            }
        }
    }
}

private val PRESETS = listOf(1, 3, 5, 10, 15, 30)
private val KEYS = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"))

/** Shows exactly what was typed, such as "00:90", so that no digit seems to change by itself. */
fun typedText(digits: String): String = digits.padStart(if (digits.length > 4) 6 else 4, '0').chunked(2).joinToString(":")

@Composable
private fun Key(text: String, modifier: Modifier, spoken: String = text, onClick: () -> Unit) = Box(
    modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = 58.dp).semantics { contentDescription = spoken }.testTag("key_$text"),
    contentAlignment = Alignment.CenterStart,
) { Text(text, style = MaterialTheme.typography.headlineSmall) }

/** The sun crosses the sky once and sets when the time is up. */
@Composable
private fun RunningTimer(
    countdown: Countdown,
    onBack: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onPlus: () -> Unit,
    onStop: () -> Unit,
) {
    val context = LocalContext.current
    val now by currentMoment(running = countdown.end != null, stepMs = 100)
    val left = countdown.leftMs(now)
    val phase = countdown.phase(now)
    val part = SunPath.NIGHT + (1 - left.coerceAtLeast(0).toFloat() / countdown.totalMs) * (1 - 2 * SunPath.NIGHT)
    val colors = pathColors(part, Look.dark)
    StatusIcons(white = colors.whiteInk)
    TwoParts(
        scene = { SunScene(SunPath.DAY, { part }, { colors }, it) },
        header = { clockSize ->
            WordButton(stringResource(R.string.back), onBack, colors.ink)
            val end = countdown.end
            Text(
                when {
                    phase == Phase.ENDED || phase == Phase.MISSED -> stringResource(R.string.timer_ended)
                    end == null -> stringResource(R.string.timer_paused, formatLeft(locale(context), left))
                    else -> stringResource(R.string.timer_until, formatTime(context, end.wall, ZoneId.systemDefault()))
                },
                Modifier.padding(horizontal = Look.Margin).testTag("timer_state"), colors.ink,
                style = MaterialTheme.typography.labelLarge,
            )
            BigClock(formatLeft(locale(context), left), colors.ink, clockSize, Modifier.testTag("timer_time"))
        },
        button = {
            when (phase) {
                Phase.RUNNING -> BottomButton(stringResource(R.string.pause), onPause, colors)
                Phase.PAUSED -> BottomButton(stringResource(R.string.resume), onResume, colors)
                else -> BottomButton(stringResource(R.string.stop), onStop, colors)
            }
        },
    ) {
        Row(Modifier.padding(horizontal = Look.Margin, vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SideButton(stringResource(R.string.plus_minute), onPlus, Modifier.weight(1f))
            if (phase == Phase.RUNNING || phase == Phase.PAUSED) SideButton(stringResource(R.string.stop), onStop, Modifier.weight(1f))
        }
    }
}

/** The colors that belong to a place of the sun on its path through the day. */
fun pathColors(part: Float, dark: Boolean): SunColors = SunColors.at(SunPath.DAY.height(part) * 120, dark)
