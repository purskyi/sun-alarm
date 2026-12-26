package app.sunalarm

import app.sunalarm.domain.Countdown
import app.sunalarm.domain.Countdown.Phase
import app.sunalarm.domain.Moment
import app.sunalarm.domain.Stopwatch
import app.sunalarm.ui.formatDuration
import app.sunalarm.ui.formatExact
import app.sunalarm.ui.formatLeft
import app.sunalarm.ui.typedText
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.util.Locale

class TimerAndStopwatchTest {
    private val start = Moment(Instant.parse("2026-12-26T10:00:00Z"), 5_000_000, boot = 7)

    /** The same phone some time later, with the clock put forward or back by hand. */
    private fun later(ms: Long, clockChange: Long = 0) = start.plus(ms).let { it.copy(wall = it.wall.plusMillis(clockChange)) }

    /** After a restart the time since the start of the phone begins again. */
    private fun afterRestart(ms: Long) = Moment(start.wall.plusMillis(ms), 20_000, boot = 8)

    @Test
    fun aTimerRunsAndEnds() {
        val timer = Countdown.start(60_000, start)
        assertEquals(60_000, timer.leftMs(start))
        assertEquals(Phase.RUNNING, timer.phase(later(59_999)))
        assertEquals(Phase.ENDED, timer.phase(later(60_000)))
        assertEquals(Phase.ENDED, timer.phase(later(60_000 + Countdown.RING_LIMIT_MS - 1)))
        assertEquals(Phase.MISSED, timer.phase(later(60_000 + Countdown.RING_LIMIT_MS)))
    }

    @Test
    fun changingTheClockDoesNotMoveATimer() {
        val timer = Countdown.start(60_000, start)
        listOf(-86_400_000L, -3_600_000, 3_600_000, 86_400_000).forEach { change ->
            val now = later(20_000, change)
            assertEquals(40_000, timer.leftMs(now))
            val again = timer.rebased(now)
            assertEquals(start.elapsedMs + 60_000, again.end!!.elapsedMs)
            // The shown end follows the new clock, and a restart afterwards counts from it.
            assertEquals(now.wall.plusMillis(40_000), again.end.wall)
        }
    }

    @Test
    fun aTimerSurvivesARestart() {
        val timer = Countdown.start(600_000, start)
        assertEquals(300_000, timer.leftMs(afterRestart(300_000)))
        assertEquals(Phase.ENDED, timer.phase(afterRestart(700_000)))
        assertEquals(Phase.MISSED, timer.phase(afterRestart(600_000 + Countdown.RING_LIMIT_MS)))
        val again = timer.rebased(afterRestart(300_000))
        assertEquals(20_000L + 300_000, again.end!!.elapsedMs)
        assertEquals(8, again.end.boot)
        // A clock that starts too early after the restart cannot make the timer longer than it was.
        assertEquals(600_000, timer.leftMs(afterRestart(-9_000_000)))
    }

    @Test
    fun aPausedTimerStandsStill() {
        val paused = Countdown.start(60_000, start).pause(later(15_000))
        assertEquals(Phase.PAUSED, paused.phase(later(9_000_000)))
        assertEquals(45_000, paused.leftMs(afterRestart(9_000_000)))
        assertEquals(paused, paused.pause(later(20_000)))
        val resumed = paused.resume(later(100_000))
        assertEquals(45_000, resumed.leftMs(later(100_000)))
        assertEquals(Phase.ENDED, resumed.phase(later(145_000)))
        // A timer that has ended cannot be paused, or it would stop ringing without being turned off.
        val ended = Countdown.start(60_000, start)
        assertEquals(ended, ended.pause(later(61_000)))
    }

    @Test
    fun oneMoreMinute() {
        val timer = Countdown.start(60_000, start)
        val running = timer.plusMinute(later(30_000))
        assertEquals(90_000, running.leftMs(later(30_000)))
        assertEquals(90_000, running.totalMs)
        assertEquals(60_000, timer.plusMinute(later(200_000)).leftMs(later(200_000)))
        assertEquals(105_000, timer.pause(later(15_000)).plusMinute(later(500_000)).leftMs(later(900_000)))
        val longest = Countdown.start(Countdown.LONGEST_MS, start).plusMinute(start)
        assertEquals(Countdown.LONGEST_MS, longest.leftMs(start))
    }

    @Test
    fun typedDigitsBecomeATime() {
        assertEquals(0, Countdown.fromDigits(""))
        assertEquals(5_000, Countdown.fromDigits("5"))
        assertEquals(90_000, Countdown.fromDigits("130"))
        assertEquals(90_000, Countdown.fromDigits("90"))
        assertEquals(3_723_000, Countdown.fromDigits("10203"))
        assertEquals(Countdown.LONGEST_MS, Countdown.fromDigits("999999"))
        listOf(1_000L, 60_000, 300_000, 3_600_000, 86_399_000, Countdown.LONGEST_MS).forEach {
            assertEquals(it, Countdown.fromDigits(Countdown.toDigits(it)))
        }
        assertEquals("00:00", typedText(""))
        assertEquals("00:90", typedText("90"))
        assertEquals("01:02:03", typedText("10203"))
    }

    @Test
    fun theStopwatchCountsStopsAndGoesOn() {
        val running = Stopwatch().start(start)
        assertEquals(12_345, running.elapsedMs(later(12_345)))
        assertEquals(12_345, running.elapsedMs(later(12_345, clockChange = -3_600_000)))
        assertEquals(running, running.start(later(5)))
        val stopped = running.stop(later(10_000))
        assertEquals(10_000, stopped.elapsedMs(later(99_000)))
        assertEquals(11_000, stopped.start(later(50_000)).elapsedMs(later(51_000)))
        assertEquals(70_000, running.elapsedMs(afterRestart(70_000)))
        assertEquals(0, running.elapsedMs(afterRestart(-70_000)))
    }

    @Test
    fun lapsAddUp() {
        var watch = Stopwatch().start(start).lap(later(10_000)).lap(later(25_000)).lap(later(26_500))
        assertEquals(listOf(10_000L, 15_000L, 1_500L), watch.lapLengths())
        assertEquals(watch.laps.last(), watch.lapLengths().sum())
        assertEquals(watch.laps, watch.stop(later(30_000)).lap(later(31_000)).laps)
        repeat(300) { watch = watch.lap(later(40_000L + it)) }
        assertEquals(Stopwatch.MAX_LAPS, watch.laps.size)
    }

    @Test
    fun timesAreWrittenClearly() {
        assertEquals("0:00", formatDuration(Locale.ROOT, 0))
        assertEquals("4:05", formatDuration(Locale.ROOT, 245_999))
        assertEquals("1:04:05", formatDuration(Locale.ROOT, 3_845_000))
        assertEquals("0:01", formatLeft(Locale.ROOT, 1))
        assertEquals("0:00", formatLeft(Locale.ROOT, 0))
        assertEquals("0:00", formatLeft(Locale.ROOT, -5_000))
        assertEquals("5:00", formatLeft(Locale.ROOT, 300_000))
        assertEquals("0:34.7", formatExact(Locale.ROOT, 34_729, 1))
        assertEquals("0:34.02", formatExact(Locale.ROOT, 34_029, 2))
    }
}
