package app.sunalarm.ui

import android.content.Context
import app.sunalarm.R
import app.sunalarm.data.SettingsStore
import app.sunalarm.data.valueOrNull
import app.sunalarm.domain.SolarCalculator
import app.sunalarm.domain.SunEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/** Farther away than this, the sunrise says nothing about the morning. */
private const val NEAR_MINUTES = 120L

/**
 * For the ringing screen. Null before the first unlock after a restart, when the place cannot be read. It is not kept
 * anywhere else, because the time of the sunrise tells roughly where the phone lives.
 */
suspend fun sunriseNear(context: Context, now: Instant): Instant? = withContext(Dispatchers.IO) {
    runCatching {
        SettingsStore(context).load().valueOrNull()?.place?.let { place ->
            val zone = ZoneId.systemDefault()
            val today = now.atZone(zone).toLocalDate()
            (-1L..1L).mapNotNull { SolarCalculator.sunrise(today.plusDays(it), place.latitude, place.longitude, zone) as? SunEvent.At }
                .map { it.instant }.firstOrNull { isNear(it, now) }
        }
    }.getOrNull()
}

private fun isNear(sunrise: Instant, now: Instant) = abs(Duration.between(now, sunrise).toMinutes()) <= NEAR_MINUTES

/** "Sunrise in 30 min", or null when the sunrise is far away. */
fun sunriseNearText(context: Context, sunrise: Instant, now: Instant): String? {
    if (!isNear(sunrise, now)) return null
    // Rounded to whole minutes, as the clock above it.
    val minutes = Math.round(Duration.between(now, sunrise).seconds / 60.0)
    return when {
        minutes > 0 -> context.getString(R.string.sunrise_in, hoursText(context, minutes))
        minutes < 0 -> context.getString(R.string.sunrise_ago, hoursText(context, -minutes))
        else -> context.getString(R.string.sunrise_now)
    }
}
