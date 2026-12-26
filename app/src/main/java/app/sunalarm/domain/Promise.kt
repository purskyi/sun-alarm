package app.sunalarm.domain

import java.time.Duration
import java.time.Instant

/**
 * The moment a system alarm was set for, in wall time and in time since boot. Only when both clocks agree
 * about how late it came was the phone itself late. Otherwise it was restarted or its clock was changed.
 */
data class Promise(val at: Instant, val elapsedMs: Long, val bootCount: Int) {
    /** How late the phone delivered the alarm, or null when that cannot be known. */
    fun delay(now: Instant, elapsedNowMs: Long, currentBoot: Int): Duration? {
        if (currentBoot != bootCount) return null
        val byClock = Duration.between(at, now)
        val sinceBoot = Duration.ofMillis(elapsedNowMs).minusMillis(elapsedMs)
        if ((byClock - sinceBoot).abs() > CLOCK_DRIFT) return null
        return maxOf(sinceBoot, Duration.ZERO)
    }

    companion object {
        /** Phones correct their clock by some seconds from time to time. That is not a changed clock. */
        val CLOCK_DRIFT: Duration = Duration.ofMinutes(2)

        /** From here on a notification says how late the alarm came. */
        val WORTH_TELLING: Duration = Duration.ofMinutes(5)
    }
}
