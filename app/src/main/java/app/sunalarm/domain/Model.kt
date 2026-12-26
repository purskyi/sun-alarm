package app.sunalarm.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.round

/** A saved place. Coordinates are always rounded, so the exact position is never stored. */
@ConsistentCopyVisibility
data class Place private constructor(
    val latitude: Double,
    val longitude: Double,
    val name: String?,
    val source: Source,
    val savedAt: Instant,
    /** The phone's offset from UTC, without daylight saving, when the place was saved. Shows travel. */
    val standardOffsetSeconds: Int,
) {
    enum class Source { DEVICE, CITY, MANUAL }

    /** A place from the future was saved while the clock was wrong, so its age is unknown and it counts as old. */
    fun isOlderThanAWeek(now: Instant): Boolean =
        now.isAfter(savedAt.plusSeconds(7 * 86_400L)) || now.isBefore(savedAt.minusSeconds(86_400L))

    companion object {
        const val MAX_NAME = 60

        /** Returns null when the coordinates are not a real position. */
        fun create(
            latitude: Double,
            longitude: Double,
            name: String?,
            source: Source,
            savedAt: Instant,
            standardOffsetSeconds: Int,
        ): Place? {
            if (!latitude.isFinite() || latitude !in -90.0..90.0) return null
            if (!longitude.isFinite() || longitude !in -180.0..180.0) return null
            return Place(
                roundTo2(latitude), roundTo2(longitude), name?.take(MAX_NAME), source, savedAt,
                standardOffsetSeconds.coerceIn(-64_800, 64_800),
            )
        }

        private fun roundTo2(value: Double): Double = round(value * 100) / 100 + 0.0
    }
}

data class Alarm(
    val id: Int,
    val enabled: Boolean = true,
    val offsetMinutes: Int = 0,
    val days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    val notBefore: LocalTime? = null,
    val notAfter: LocalTime? = null,
    /** Null means the music that comes with the app, [CHIMES] its chimes. Everything else is a sound of the phone. */
    val soundUri: String? = null,
    val vibrate: Boolean = true,
    val snoozeMinutes: Int = 10,
    val fadeSeconds: Int = 60,
    /** One sunrise day on which this alarm stays silent. Afterwards it has no effect. */
    val skipDate: LocalDate? = null,
    /** Asks some minutes after Dismiss if the person is awake, and rings once more without an answer. */
    val wakeCheck: Boolean = false,
    /** Rings at this time of day instead of following the sun. Offset, limits and place then have no effect. */
    val fixedTime: LocalTime? = null,
    /** The one date of a fixed-time alarm without repeat days. After that ring the alarm counts as off. */
    val onceDate: LocalDate? = null,
    /** The person's own words, shown when the alarm rings. */
    val label: String? = null,
) {
    /** True for a fixed-time alarm that rings on one date only. */
    val isOnce: Boolean get() = fixedTime != null && days.isEmpty()

    /** True when this alarm belongs to [date]. Does not look at [enabled]. */
    fun ringsOn(date: LocalDate): Boolean = date != skipDate && if (isOnce) date == onceDate else date.dayOfWeek in days

    val limitsConflict: Boolean
        get() = fixedTime == null && notBefore != null && notAfter != null && notBefore.isAfter(notAfter)

    /** The day this alarm leaves out, if that day is still ahead. */
    fun skippedDay(today: LocalDate): LocalDate? = skipDate?.takeIf { it >= today && it.dayOfWeek in days }

    val isValid: Boolean
        get() = id in 1..MAX_ID &&
            offsetMinutes in -MAX_OFFSET..MAX_OFFSET && offsetMinutes % OFFSET_STEP == 0 &&
            (days.isNotEmpty() || isOnce && onceDate != null) && !limitsConflict &&
            label == label?.let(::cleanLabel) &&
            snoozeMinutes in SNOOZE_CHOICES && fadeSeconds in 0..MAX_FADE &&
            (soundUri == null || isAllowedSound(soundUri))

    companion object {
        const val MAX_ID = 9_999
        const val MAX_ALARMS = 50
        const val MAX_OFFSET = 120
        const val OFFSET_STEP = 5
        const val MAX_FADE = 120
        const val MAX_LABEL = 40
        val SNOOZE_CHOICES = listOf(5, 10, 15)

        /** Not an address, because the numbers of sounds inside the app change with every version. */
        const val CHIMES = "chimes"

        /** One short line without control characters, or null when nothing is left. */
        fun cleanLabel(text: String): String? = text.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
            .take(MAX_LABEL).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }.trim().ifEmpty { null }

        /** The chimes of the app, or content URIs, which the system checks for access. No files and no web addresses. */
        fun isAllowedSound(uri: String): Boolean = uri == CHIMES || uri.startsWith("content://") && uri.length in 12..1_000
    }
}

enum class NoSunrise { POLAR_DAY, POLAR_NIGHT, NO_LOCATION }

enum class LimitHit { NOT_BEFORE, NOT_AFTER }

/** One planned ring. [date] is the day the ring belongs to. For a sunrise alarm that is the day of the sunrise. */
data class Occurrence(
    val date: LocalDate,
    val trigger: Instant,
    val sunrise: Instant?,
    val noSunrise: NoSunrise? = null,
    val limitHit: LimitHit? = null,
    /** True when the planned moment was kept although the place or time zone has changed. */
    val kept: Boolean = false,
)
