package app.sunalarm

import app.sunalarm.domain.Solstice
import app.sunalarm.ui.DayMotion
import app.sunalarm.ui.Look
import app.sunalarm.ui.SunColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DayMotionTest {
    private val moments = (0..200).map { it / 200f }

    private fun all(kind: Solstice, dark: Boolean = false) = moments.map { DayMotion.at(kind, it, dark) }

    @Test
    fun nothingJumps() {
        for (kind in Solstice.entries) all(kind).zipWithNext().forEach { (a, b) ->
            assertTrue("$kind", kotlin.math.abs(a.height - b.height) < 12 && kotlin.math.abs(a.x - b.x) < 0.02f)
            assertTrue("$kind", kotlin.math.abs(a.radius - b.radius) < 2 && b.fallen >= a.fallen && b.light >= a.light && b.halves >= a.halves)
        }
    }

    @Test
    fun onTheLongestDayTheSunEndsLargeAndHighAndTheGroundIsGone() {
        val end = DayMotion.at(Solstice.LONGEST, 1f, false)
        assertEquals(1f, end.fallen, 0f)
        assertEquals(0.5f, end.x, 0.01f)
        assertEquals(all(Solstice.LONGEST).maxOf { it.height }, end.height, 0.1f)
        assertEquals(all(Solstice.LONGEST).maxOf { it.radius }, end.radius, 0f)
    }

    @Test
    fun onTheShortestDayTheSunStaysLowAndTheLineOfLightComesAfterIt() {
        val frames = all(Solstice.SHORTEST)
        assertTrue(frames.maxOf { it.height } < 45)
        assertTrue(frames.filter { it.light > 0 }.all { it.height + it.radius < 0 })
        assertEquals(1f, frames.last().light, 0f)
    }

    @Test
    fun onEqualDaysTheSunStopsOnTheLineAndComesFromTheRightSide() {
        for (kind in listOf(Solstice.EQUAL_GETTING_LONGER, Solstice.EQUAL_GETTING_SHORTER)) {
            assertEquals(0f, DayMotion.at(kind, 1f, false).height, 0f)
            assertEquals(1f, DayMotion.at(kind, 1f, false).halves, 0f)
        }
        assertTrue(DayMotion.at(Solstice.EQUAL_GETTING_LONGER, 0.4f, false).height < 0)
        assertTrue(DayMotion.at(Solstice.EQUAL_GETTING_SHORTER, 0.4f, false).height > 0)
    }

    /** The words stand on the sky, and on the longest day also on the sun. */
    @Test
    fun theWordsCanAlwaysBeRead() {
        for (dark in listOf(false, true)) {
            for (kind in Solstice.entries) for (motion in all(kind, dark)) {
                assertTrue("$kind $dark", SunColors.contrast(motion.colors.ink, motion.colors.sky) >= 4.5f)
            }
            // On equal days the text has the color of the beginning and stands in the light half.
            val ink = DayMotion.at(Solstice.EQUAL_GETTING_LONGER, 0f, dark).colors.ink
            assertTrue(SunColors.contrast(ink, DayMotion.day(dark).sky) >= 4.5f)
            assertEquals(if (dark) Look.White else Look.Black, ink)
        }
        val end = DayMotion.at(Solstice.LONGEST, 1f, false).colors
        assertTrue(SunColors.contrast(end.ink, end.sun) >= 4.5f)
    }

    @Test
    fun itFadesInAndOutCompletely() {
        assertEquals(0f, DayMotion.alpha(0f), 0f)
        assertEquals(1f, DayMotion.alpha(0.5f), 0f)
        assertEquals(0f, DayMotion.alpha(1f), 0f)
    }
}
