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
    /** Null means the sound bundled with the app. */
    val soundUri: String? = null,
    val vibrate: Boolean = true,
    val snoozeMinutes: Int = 10,
    val fadeSeconds: Int = 60,
    /** One sunrise day on which this alarm stays silent. Afterwards it has no effect. */
    val skipDate: LocalDate? = null,
    /** Asks some minutes after Dismiss if the person is awake, and rings once more without an answer. */
    val wakeCheck: Boolean = false,
) {
    val limitsConflict: Boolean
        get() = notBefore != null && notAfter != null && notBefore.isAfter(notAfter)

    /** The day this alarm leaves out, if that day is still ahead. */
    fun skippedDay(today: LocalDate): LocalDate? = skipDate?.takeIf { it >= today && it.dayOfWeek in days }

    val isValid: Boolean
        get() = id in 1..MAX_ID &&
            offsetMinutes in -MAX_OFFSET..MAX_OFFSET && offsetMinutes % OFFSET_STEP == 0 &&
            days.isNotEmpty() && !limitsConflict &&
            snoozeMinutes in SNOOZE_CHOICES && fadeSeconds in 0..MAX_FADE &&
            (soundUri == null || isAllowedSound(soundUri))

    companion object {
        const val MAX_ID = 9_999
        const val MAX_ALARMS = 50
        const val MAX_OFFSET = 120
        const val OFFSET_STEP = 5
        const val MAX_FADE = 120
        val SNOOZE_CHOICES = listOf(5, 10, 15)

        /** Only content URIs, which the system checks for access. No files and no web addresses. */
        fun isAllowedSound(uri: String): Boolean = uri.startsWith("content://") && uri.length in 12..1_000
    }
}

enum class NoSunrise { POLAR_DAY, POLAR_NIGHT, NO_LOCATION }

enum class LimitHit { NOT_BEFORE, NOT_AFTER }

/** One planned ring. [date] is the sunrise day the ring belongs to. */
data class Occurrence(
    val date: LocalDate,
    val trigger: Instant,
    val sunrise: Instant?,
    val noSunrise: NoSunrise? = null,
    val limitHit: LimitHit? = null,
    /** True when the planned moment was kept although the place or time zone has changed. */
    val kept: Boolean = false,
)
