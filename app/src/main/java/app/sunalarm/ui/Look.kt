package app.sunalarm.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.sunalarm.R

/** The colors of everything that is not sky or sun. */
class Panel(
    val dark: Boolean,
    val paper: Color,
    val ink: Color,
    val softInk: Color,
    val quiet: Color,
    /** Dialogs. In the dark they are a little lighter than the screen behind them, because a shadow cannot be seen there. */
    val raised: Color,
    val good: Color,
    val bad: Color,
    /** Behind a message on Home. Its text is white in both. */
    val notice: Color,
    val warning: Color,
) {
    companion object {
        val LIGHT = Panel(
            dark = false, paper = Look.White, ink = Look.Black, softInk = Color(0xFF55535F), quiet = Color(0xFFECECEC),
            raised = Look.White, good = Color(0xFF14683F), bad = Color(0xFFB3261E),
            notice = Look.Black, warning = Color(0xFFB3261E),
        )
        val DARK = Panel(
            dark = true, paper = Color(0xFF0F0E17), ink = Color(0xFFF3F1F7), softInk = Color(0xFFABA8B8), quiet = Color(0xFF2A2838),
            raised = Color(0xFF1D1B29), good = Color(0xFF6FD6A2), bad = Color(0xFFFF9B90),
            notice = Color(0xFF3B3850), warning = Color(0xFF9C2018),
        )

        fun of(dark: Boolean): Panel = if (dark) DARK else LIGHT
    }
}

private val LocalPanel = staticCompositionLocalOf { Panel.LIGHT }

/**
 * Every color, font and shape in the app. Change the look here.
 * Swiss style: flat color, one sans-serif, everything flush left, thin rules, one accent that follows the sun.
 *
 * [Paper], [Ink] and the other panel colors turn around in dark mode. [White] and [Black] never change. They are for text on the
 * sky and on the sun, see [SunColors.ink] and [SunColors.onSun].
 */
object Look {
    val White = Color(0xFFFFFFFF)
    val Black = Color(0xFF0B0A14)

    /** True in dark mode. [SunColors.at] needs it for the sky. */
    val dark: Boolean @Composable @ReadOnlyComposable get() = LocalPanel.current.dark
    val Paper: Color @Composable @ReadOnlyComposable get() = LocalPanel.current.paper
    val Ink: Color @Composable @ReadOnlyComposable get() = LocalPanel.current.ink
    val SoftInk: Color @Composable @ReadOnlyComposable get() = LocalPanel.current.softInk
    val Quiet: Color @Composable @ReadOnlyComposable get() = LocalPanel.current.quiet
    val Good: Color @Composable @ReadOnlyComposable get() = LocalPanel.current.good
    val Bad: Color @Composable @ReadOnlyComposable get() = LocalPanel.current.bad
    val Notice: Color @Composable @ReadOnlyComposable get() = LocalPanel.current.notice
    val Warning: Color @Composable @ReadOnlyComposable get() = LocalPanel.current.warning

    /** The left and right margin of every screen. */
    val Margin = 24.dp

    @OptIn(ExperimentalTextApi::class)
    private fun font(weight: Int) = Font(
        R.font.inter_tight, FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
    )
    val Face = FontFamily(font(500), font(600), font(700))

    /** The big clock. Figures all have the same width, so the time does not jump while it changes. */
    val Clock = TextStyle(
        fontFamily = Face, fontWeight = FontWeight.Bold, letterSpacing = (-0.06).em, fontFeatureSettings = "tnum",
    )
}

/** Sky and sun at one moment, with colors for text on top of them. */
data class SunColors(val sky: Color, val sun: Color) {
    val ink: Color get() = inkOn(sky)
    val onSun: Color get() = inkOn(sun)

    /** True when text and icons on the sky are white. */
    val whiteInk: Boolean get() = ink == Look.White
    val ground: Color get() = lerpRgb(sky, if (whiteInk) Look.Black else Look.White, 0.45f)

    companion object {
        /** [darkSky] is the same hour in dark mode: the same hue, but never bright. The sun keeps its color. */
        private class Stop(val minutes: Float, val sky: Color, val sun: Color, val darkSky: Color)

        private val stops = listOf(
            Stop(-120f, Color(0xFF17163A), Color(0xFF8E2F5F), Color(0xFF100F2A)),
            Stop(-60f, Color(0xFF3A2968), Color(0xFFD23C5C), Color(0xFF211645)),
            Stop(-30f, Color(0xFF8A3B78), Color(0xFFFF5A3C), Color(0xFF47193F)),
            Stop(0f, Color(0xFFF47C48), Color(0xFFFFC22E), Color(0xFF6B2F1C)),
            Stop(60f, Color(0xFF8FCDF0), Color(0xFFFFDE4A), Color(0xFF1D4460)),
            Stop(120f, Color(0xFFCFE8F7), Color(0xFFFFE600), Color(0xFF2B5876)),
        )

        /** Colors for a number of minutes from sunrise. Outside the range the first or last color stays. */
        fun at(minutes: Float, dark: Boolean): SunColors {
            val value = minutes.coerceIn(stops.first().minutes, stops.last().minutes)
            val index = stops.indexOfLast { it.minutes <= value }.coerceIn(0, stops.size - 2)
            val from = stops[index]
            val to = stops[index + 1]
            val part = (value - from.minutes) / (to.minutes - from.minutes)
            val sky = if (dark) lerpRgb(from.darkSky, to.darkSky, part) else lerpRgb(from.sky, to.sky, part)
            return SunColors(sky, lerpRgb(from.sun, to.sun, part))
        }

        /** White or near-black, whichever is easier to read on [color]. */
        fun inkOn(color: Color): Color = if (contrast(color, Look.White) > contrast(color, Look.Black)) Look.White else Look.Black

        fun contrast(a: Color, b: Color): Float {
            val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
            return (light + 0.05f) / (dark + 0.05f)
        }

        /** Plain RGB mixing, as in the approved design. */
        private fun lerpRgb(a: Color, b: Color, part: Float) = Color(
            a.red + (b.red - a.red) * part, a.green + (b.green - a.green) * part, a.blue + (b.blue - a.blue) * part,
        )
    }
}

private fun scheme(panel: Panel): ColorScheme {
    val accent = SunColors.at(0f, panel.dark)
    return (if (panel.dark) darkColorScheme() else lightColorScheme()).copy(
        primary = panel.ink,
        onPrimary = panel.paper,
        primaryContainer = accent.sun,
        onPrimaryContainer = accent.onSun,
        secondary = panel.ink,
        onSecondary = panel.paper,
        secondaryContainer = panel.quiet,
        onSecondaryContainer = panel.ink,
        tertiary = panel.ink,
        onTertiary = panel.paper,
        tertiaryContainer = accent.sun,
        onTertiaryContainer = accent.onSun,
        background = panel.paper,
        onBackground = panel.ink,
        surface = panel.paper,
        onSurface = panel.ink,
        surfaceVariant = panel.quiet,
        onSurfaceVariant = panel.softInk,
        surfaceTint = panel.ink,
        surfaceContainerLowest = panel.paper,
        surfaceContainerLow = panel.paper,
        surfaceContainer = panel.paper,
        surfaceContainerHigh = panel.raised,
        surfaceContainerHighest = panel.quiet,
        outline = panel.ink,
        outlineVariant = panel.ink,
        inverseSurface = panel.ink,
        inverseOnSurface = panel.paper,
        // The word Undo stands on the inverse surface. The color of the sun cannot be read there when that is light.
        inversePrimary = if (panel.dark) panel.paper else accent.sun,
        error = panel.bad,
        onError = panel.paper,
    )
}

private val lightScheme = scheme(Panel.LIGHT)
private val darkScheme = scheme(Panel.DARK)

private fun type(size: Int, line: Int, weight: Int, tracking: Float = 0f) = TextStyle(
    fontFamily = Look.Face, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), letterSpacing = tracking.em,
    // Long words of other languages break at a syllable, with a hyphen.
    hyphens = Hyphens.Auto,
)

private val typography = Typography(
    displaySmall = type(36, 40, 700, -0.03f),
    headlineMedium = type(40, 42, 700, -0.035f),
    headlineSmall = type(24, 28, 700, -0.02f),
    titleLarge = type(20, 25, 700),
    titleMedium = type(18, 23, 600),
    titleSmall = type(16, 20, 600),
    bodyLarge = type(16, 22, 500),
    bodyMedium = type(16, 21, 500),
    bodySmall = type(14, 19, 500),
    labelLarge = type(18, 22, 600),
    labelMedium = type(16, 20, 700),
    labelSmall = type(14, 18, 600),
)

private val square = RoundedCornerShape(0.dp)

/** [dark] comes from the person's choice, see LookChoice. */
@Composable
fun SunAlarmTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val panel = Panel.of(dark)
    MaterialTheme(
        colorScheme = if (dark) darkScheme else lightScheme, typography = typography,
        shapes = Shapes(square, square, square, square, square),
    ) {
        // Text without a color of its own would stay black.
        CompositionLocalProvider(LocalPanel provides panel, LocalContentColor provides panel.ink, content = content)
    }
}
