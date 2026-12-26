package app.sunalarm.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.sunalarm.R
import app.sunalarm.data.SettingsStore
import app.sunalarm.data.valueOrNull
import app.sunalarm.domain.Daylight
import app.sunalarm.domain.Place
import app.sunalarm.domain.Solstice
import app.sunalarm.domain.SolsticeCalculator
import app.sunalarm.domain.SolsticeDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** Home speaks of the longest or shortest day this many days ahead. */
const val SOLSTICE_NOTICE_DAYS = 7

fun solsticeName(kind: Solstice): Int = if (kind == Solstice.LONGEST) R.string.longest_day else R.string.shortest_day

fun daylightText(context: Context, daylight: Daylight): String = when (daylight) {
    is Daylight.Lasts -> context.getString(R.string.daylight_length, hoursText(context, daylight.length.toMinutes()))
    Daylight.AllDay -> context.getString(R.string.daylight_all_day)
    Daylight.None -> context.getString(R.string.daylight_none)
}

/** Which day it is, how long the sun is up, and what comes next. */
fun solsticeText(context: Context, day: SolsticeDay, today: LocalDate, place: Place): String {
    val away = day.daysFrom(today).toInt()
    val whenText = when (away) {
        0 -> context.getString(R.string.today)
        1 -> context.getString(R.string.tomorrow)
        else -> context.getString(R.string.in_days, away)
    }
    val daylight = SolsticeCalculator.daylight(day.date, place)
    val next = if (day.kind == Solstice.LONGEST) R.string.days_get_shorter else R.string.days_get_longer
    return listOfNotNull(
        context.getString(R.string.solstice_when, whenText, shortDate(context, day.date)),
        daylightText(context, daylight),
        // Where the sun stays up or down for weeks, tomorrow looks just like today.
        if (away == 0 && daylight is Daylight.Lasts) context.getString(next) else null,
    ).joinToString(" ")
}

@Composable
fun SolsticeRow(day: SolsticeDay, today: LocalDate, place: Place) =
    Column(Modifier.padding(vertical = 14.dp).semantics(mergeDescendants = true) { }.testTag("solstice")) {
        Text(stringResource(solsticeName(day.kind)), style = MaterialTheme.typography.titleSmall)
        Text(
            solsticeText(LocalContext.current, day, today, place), color = Look.SoftInk, style = MaterialTheme.typography.bodySmall,
        )
    }

/**
 * For the ringing screen. Null on ordinary days, and also before the first unlock after a restart, when the place cannot
 * be read yet. The length of the day is not shown there, because it would tell anyone roughly where the phone lives.
 */
suspend fun solsticeToday(context: Context): Solstice? = withContext(Dispatchers.IO) {
    runCatching {
        SettingsStore(context).load().valueOrNull()?.place?.let { SolsticeCalculator.on(LocalDate.now(), it, ZoneId.systemDefault()) }
    }.getOrNull()
}
