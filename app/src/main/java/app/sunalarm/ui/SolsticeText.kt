package app.sunalarm.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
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

/** Home speaks of a special day this many days ahead. */
const val SOLSTICE_NOTICE_DAYS = 7

fun solsticeName(kind: Solstice): Int = when (kind) {
    Solstice.LONGEST -> R.string.longest_day
    Solstice.SHORTEST -> R.string.shortest_day
    Solstice.EQUAL_GETTING_LONGER, Solstice.EQUAL_GETTING_SHORTER -> R.string.equal_day
}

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
    val date = context.getString(R.string.solstice_when, whenText, shortDate(context, day.date))
    return (listOf(date) + solsticeDetails(context, day, place, today = away == 0)).joinToString(" ")
}

/** How long the sun is up, and on the day itself what comes next. */
fun solsticeDetails(context: Context, day: SolsticeDay, place: Place, today: Boolean): List<String> {
    val daylight = SolsticeCalculator.daylight(day.date, place)
    val next = when (day.kind) {
        Solstice.LONGEST -> R.string.days_get_shorter
        Solstice.SHORTEST -> R.string.days_get_longer
        Solstice.EQUAL_GETTING_LONGER -> R.string.days_overtake_nights
        Solstice.EQUAL_GETTING_SHORTER -> R.string.nights_overtake_days
    }
    // Where the sun stays up or down for weeks, tomorrow looks just like today.
    return listOfNotNull(daylightText(context, daylight), if (today && daylight is Daylight.Lasts) context.getString(next) else null)
}

/** A tap plays the animation of the day. */
@Composable
fun SolsticeRow(day: SolsticeDay, today: LocalDate, place: Place, onWatch: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onWatch).padding(vertical = 14.dp).testTag("solstice"),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(stringResource(solsticeName(day.kind)), style = MaterialTheme.typography.titleSmall)
        Text(
            solsticeText(LocalContext.current, day, today, place), color = Look.SoftInk, style = MaterialTheme.typography.bodySmall,
        )
    }
    Text(stringResource(R.string.watch), textDecoration = TextDecoration.Underline, style = MaterialTheme.typography.titleSmall)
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
