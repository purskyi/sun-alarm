package app.sunalarm.ui

import app.sunalarm.domain.Solstice
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The short animation of each special day, as plain numbers for a moment from 0 to 1. [DayScene] draws them.
 * Lengths are in dp of the design, widths are shares of the picture.
 */
class DayMotion(
    val colors: SunColors,
    /** From 0 at the left edge to 1 at the right edge. */
    val x: Float,
    /** The centre of the sun above the horizon, or on equal days above the line in the middle. */
    val height: Float,
    val radius: Float,
    /** 0 while the horizon is at its usual place, 1 when it has left the picture at the bottom. */
    val fallen: Float = 0f,
    /** How much of the horizon shines, from 0 to 1. */
    val light: Float = 0f,
    /** How far the light and the dark half have come, from 0 to 1. */
    val halves: Float = 0f,
) {
    companion object {
        const val LENGTH_MS = 5_000

        /** The way a special day fades in and out over the usual picture. */
        fun alpha(moment: Float): Float = minOf(moment / 0.08f, (1 - moment) / 0.12f, 1f).coerceAtLeast(0f)

        fun at(kind: Solstice, moment: Float, dark: Boolean): DayMotion = when (kind) {
            Solstice.LONGEST -> longest(moment, dark)
            Solstice.SHORTEST -> shortest(moment, dark)
            Solstice.EQUAL_GETTING_LONGER -> equal(moment, dark, fromBelow = true)
            Solstice.EQUAL_GETTING_SHORTER -> equal(moment, dark, fromBelow = false)
        }

        /** The sun grows on a high, wide arc. Then the ground sinks away and daylight fills everything. */
        private fun longest(moment: Float, dark: Boolean): DayMotion {
            val angle = PI.toFloat() * (-0.1f + 0.6f * ease(moment / 0.75f))
            return DayMotion(
                SunColors.at(-10 + 130 * ease(moment / 0.8f), dark), 0.5f - 0.46f * cos(angle), 190 * sin(angle),
                radius = 40 + 70 * ease((moment - 0.25f) / 0.75f), fallen = ease((moment - 0.5f) / 0.5f),
            )
        }

        /** A small sun looks over the horizon and sinks. Then a thin line of light grows. */
        private fun shortest(moment: Float, dark: Boolean): DayMotion {
            val way = (moment / 0.6f).coerceIn(0f, 1f)
            val up = sin(PI.toFloat() * way)
            return DayMotion(
                SunColors.at(-75 + 45 * up, dark), 0.32f + 0.36f * way, -40 + 80 * up, radius = 30f, light = ease((moment - 0.6f) / 0.4f),
            )
        }

        /** A light and a dark half meet in the middle, and the sun stops on the line between them. */
        private fun equal(moment: Float, dark: Boolean, fromBelow: Boolean): DayMotion {
            val away = 420 * (1 - ease((moment - 0.25f) / 0.6f))
            return DayMotion(
                SunColors.at(0f, dark), 0.5f, if (fromBelow) -away else away, radius = 56f, halves = ease(moment / 0.4f),
            )
        }

        /** Starts and ends gently. */
        private fun ease(part: Float): Float = part.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

        /** The two halves of an equal day. */
        fun day(dark: Boolean): SunColors = SunColors.at(120f, dark)

        fun night(dark: Boolean): SunColors = SunColors.at(-120f, dark)
    }
}
