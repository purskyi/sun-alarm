package app.sunalarm.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.sunalarm.R

/**
 * Every color, font and shape in the app. Change the look here.
 * Swiss style: flat color, one sans-serif, everything flush left, thin rules, one accent that follows the sun.
 */
object Look {
    val Paper = Color(0xFFFFFFFF)
    val Ink = Color(0xFF0B0A14)
    val SoftInk = Color(0xFF55535F)
    val Quiet = Color(0xFFECECEC)
    val Good = Color(0xFF14683F)
    val Bad = Color(0xFFB3261E)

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
    val ground: Color get() = lerpRgb(sky, if (ink == Look.Paper) Look.Ink else Look.Paper, 0.45f)

    companion object {
        private class Stop(val minutes: Float, val sky: Color, val sun: Color)

        private val stops = listOf(
            Stop(-120f, Color(0xFF17163A), Color(0xFF8E2F5F)),
            Stop(-60f, Color(0xFF3A2968), Color(0xFFD23C5C)),
            Stop(-30f, Color(0xFF8A3B78), Color(0xFFFF5A3C)),
            Stop(0f, Color(0xFFF47C48), Color(0xFFFFC22E)),
            Stop(60f, Color(0xFF8FCDF0), Color(0xFFFFDE4A)),
            Stop(120f, Color(0xFFCFE8F7), Color(0xFFFFE600)),
        )

        /** Colors for a number of minutes from sunrise. Outside the range the first or last color stays. */
        fun at(minutes: Float): SunColors {
            val value = minutes.coerceIn(stops.first().minutes, stops.last().minutes)
            val index = stops.indexOfLast { it.minutes <= value }.coerceIn(0, stops.size - 2)
            val from = stops[index]
            val to = stops[index + 1]
            val part = (value - from.minutes) / (to.minutes - from.minutes)
            return SunColors(lerpRgb(from.sky, to.sky, part), lerpRgb(from.sun, to.sun, part))
        }

        /** White or near-black, whichever is easier to read on [color]. */
        fun inkOn(color: Color): Color = if (contrast(color, Look.Paper) > contrast(color, Look.Ink)) Look.Paper else Look.Ink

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

private val accent = SunColors.at(0f)

private val scheme = lightColorScheme(
    primary = Look.Ink,
    onPrimary = Look.Paper,
    primaryContainer = accent.sun,
    onPrimaryContainer = Look.Ink,
    secondary = Look.Ink,
    onSecondary = Look.Paper,
    secondaryContainer = Look.Quiet,
    onSecondaryContainer = Look.Ink,
    tertiary = Look.Ink,
    onTertiary = Look.Paper,
    tertiaryContainer = accent.sun,
    onTertiaryContainer = Look.Ink,
    background = Look.Paper,
    onBackground = Look.Ink,
    surface = Look.Paper,
    onSurface = Look.Ink,
    surfaceVariant = Look.Quiet,
    onSurfaceVariant = Look.SoftInk,
    surfaceContainerLowest = Look.Paper,
    surfaceContainerLow = Look.Paper,
    surfaceContainer = Look.Paper,
    surfaceContainerHigh = Look.Paper,
    surfaceContainerHighest = Look.Quiet,
    outline = Look.Ink,
    outlineVariant = Look.Ink,
    inverseSurface = Look.Ink,
    inverseOnSurface = Look.Paper,
    inversePrimary = accent.sun,
    error = Look.Bad,
    onError = Look.Paper,
)

private fun type(size: Int, line: Int, weight: Int, tracking: Float = 0f) = TextStyle(
    fontFamily = Look.Face, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), letterSpacing = tracking.em,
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

@Composable
fun SunAlarmTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = scheme, typography = typography,
    shapes = Shapes(square, square, square, square, square), content = content,
)
