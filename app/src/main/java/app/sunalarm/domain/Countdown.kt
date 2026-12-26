package app.sunalarm.domain

import java.time.Duration
import java.time.Instant

/**
 * One moment on two clocks: the time of day, and the time since the phone started. The second one cannot be changed
 * by hand or by a time zone, but it begins again after a restart. [boot] tells if both are from the same start.
 */
data class Moment(val wall: Instant, val elapsedMs: Long, val boot: Int) {
    /** Milliseconds from [earlier] to this moment. Negative when [earlier] is really later. */
    fun since(earlier: Moment): Long =
        if (boot == earlier.boot) elapsedMs - earlier.elapsedMs else Duration.between(earlier.wall, wall).toMillis()

    fun plus(ms: Long): Moment = Moment(wall.plusMillis(ms), elapsedMs + ms, boot)
}

/** The timer. [end] is null while it is paused, and then [pausedMs] is what is left. */
data class Countdown(val totalMs: Long, val end: Moment?, val pausedMs: Long = 0) {
    enum class Phase { PAUSED, RUNNING, ENDED, MISSED }

    /** What is left. Below zero after the end. Never more than the whole time, even if the clock was put back. */
    fun leftMs(now: Moment): Long = (end?.since(now) ?: pausedMs).coerceAtMost(totalMs)

    fun phase(now: Moment): Phase {
        if (end == null) return Phase.PAUSED
        val left = leftMs(now)
        return when {
            left > 0 -> Phase.RUNNING
            left > -RING_LIMIT_MS -> Phase.ENDED
            else -> Phase.MISSED
        }
    }

    fun pause(now: Moment): Countdown = if (phase(now) == Phase.RUNNING) copy(end = null, pausedMs = leftMs(now)) else this

    fun resume(now: Moment): Countdown = if (end == null) copy(end = now.plus(pausedMs), pausedMs = 0) else this

    /** One more minute. After the end the minute counts from now. */
    fun plusMinute(now: Moment): Countdown {
        val left = (leftMs(now).coerceAtLeast(0) + MINUTE_MS).coerceAtMost(LONGEST_MS)
        val total = maxOf(totalMs, left)
        return if (end == null) copy(totalMs = total, pausedMs = left) else copy(totalMs = total, end = now.plus(left))
    }

    /** The same end, expressed in the clocks of [now]. Needed after a restart and after a clock change. */
    fun rebased(now: Moment): Countdown = if (end == null) this else copy(end = now.plus(leftMs(now)))

    companion object {
        const val MINUTE_MS = 60_000L
        const val LONGEST_MS = 359_999_000L

        /** Rings this long. A timer that ended longer ago is only reported. */
        const val RING_LIMIT_MS = 10 * MINUTE_MS

        fun start(totalMs: Long, now: Moment): Countdown {
            val total = totalMs.coerceIn(1_000, LONGEST_MS)
            return Countdown(total, now.plus(total))
        }

        /** The time typed on the keys, such as "130" for 1 min 30 s. The last two digits are seconds, then minutes, then hours. */
        fun fromDigits(digits: String): Long {
            val (hours, minutes, seconds) = digits.filter { it in '0'..'9' }.takeLast(6).padStart(6, '0').chunked(2).map(String::toLong)
            return ((hours * 3_600 + minutes * 60 + seconds) * 1_000).coerceAtMost(LONGEST_MS)
        }

        fun toDigits(ms: Long): String {
            val seconds = ms / 1_000
            return "%02d%02d%02d".format(java.util.Locale.ROOT, seconds / 3_600, seconds / 60 % 60, seconds % 60).trimStart('0')
        }
    }
}

/** [laps] holds the whole time at each press of Lap, oldest first. */
data class Stopwatch(val beforeMs: Long = 0, val since: Moment? = null, val laps: List<Long> = emptyList()) {
    val isRunning: Boolean get() = since != null

    fun elapsedMs(now: Moment): Long = beforeMs + (since?.let { now.since(it).coerceAtLeast(0) } ?: 0)

    fun start(now: Moment): Stopwatch = if (isRunning) this else copy(since = now)

    fun stop(now: Moment): Stopwatch = copy(beforeMs = elapsedMs(now), since = null)

    fun lap(now: Moment): Stopwatch = if (isRunning && laps.size < MAX_LAPS) copy(laps = laps + elapsedMs(now)) else this

    /** The length of each lap, oldest first. */
    fun lapLengths(): List<Long> = laps.mapIndexed { index, total -> total - if (index == 0) 0 else laps[index - 1] }

    companion object {
        const val MAX_LAPS = 200
    }
}
