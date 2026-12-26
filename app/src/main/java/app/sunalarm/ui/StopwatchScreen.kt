package app.sunalarm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sunalarm.R
import app.sunalarm.domain.Stopwatch

/** A lap never breaks inside a number, also with large text on a small phone. */
private val LAP_SIZE = TextAutoSize.StepBased(8.sp, 16.sp, 0.5.sp)

/** The sun crosses the sky once a minute. Laps are listed with the newest first. */
@Composable
fun StopwatchScreen(watch: Stopwatch, onBack: () -> Unit, onToggle: () -> Unit, onLap: () -> Unit, onReset: () -> Unit) {
    val locale = locale(LocalContext.current)
    val now by currentMoment(watch.isRunning, stepMs = 50)
    val elapsed = watch.elapsedMs(now)
    val still = reducedMotion()
    val part = if (still) 0.5f else elapsed % 60_000 / 60_000f
    val colors = pathColors(part, Look.dark)
    StatusIcons(white = colors.whiteInk)
    TwoParts(
        scene = { SunScene(SunPath.DAY, { part }, { colors }, it) },
        header = { clockSize ->
            WordButton(stringResource(R.string.back), onBack, colors.ink)
            Text(
                stringResource(R.string.stopwatch), Modifier.padding(horizontal = Look.Margin), colors.ink,
                style = MaterialTheme.typography.labelLarge,
            )
            BigClock(formatExact(locale, elapsed, digits = 1), colors.ink, clockSize, Modifier.testTag("stopwatch_time"))
        },
        button = {
            val label = when {
                watch.isRunning -> R.string.stop
                elapsed > 0 -> R.string.resume
                else -> R.string.start
            }
            BottomButton(stringResource(label), onToggle, colors)
        },
    ) {
        Column(Modifier.padding(horizontal = Look.Margin, vertical = 20.dp)) {
            Row(Modifier.padding(bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SideButton(stringResource(R.string.lap), onLap, Modifier.weight(1f), watch.isRunning && watch.laps.size < Stopwatch.MAX_LAPS)
                SideButton(stringResource(R.string.reset), onReset, Modifier.weight(1f), !watch.isRunning && elapsed > 0)
            }
            val lengths = watch.lapLengths()
            for (index in watch.laps.indices.reversed()) {
                Rule()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics(mergeDescendants = true) { }.testTag("lap_${index + 1}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.lap_number, index + 1), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(
                        formatExact(locale, lengths[index], digits = 2), Modifier.weight(1f).padding(start = 8.dp),
                        textAlign = TextAlign.End, maxLines = 1, autoSize = LAP_SIZE,
                    )
                    Text(
                        formatExact(locale, watch.laps[index], digits = 2), Modifier.weight(1f).padding(start = 8.dp), Look.SoftInk,
                        textAlign = TextAlign.End, maxLines = 1, autoSize = LAP_SIZE,
                    )
                }
            }
        }
    }
}
