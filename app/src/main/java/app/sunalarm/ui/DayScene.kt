package app.sunalarm.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.sunalarm.domain.Solstice
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Runs once from 0 to 1 for every new [play], then calls [onEnd]. Stays at 0 while [play] is null.
 * With animations switched off it shows the last picture at once and does not call [onEnd].
 */
@Composable
fun dayMoment(play: Any?, still: Boolean, onEnd: () -> Unit = { }): State<Float> {
    val moment = remember { Animatable(0f) }
    LaunchedEffect(play, still) {
        moment.snapTo(if (still && play != null) 1f else 0f)
        if (still || play == null) return@LaunchedEffect
        moment.animateTo(1f, tween(DayMotion.LENGTH_MS, easing = LinearEasing))
        // The last picture stays for a moment.
        delay(1_200)
        onEnd()
    }
    return moment.asState()
}

/** The picture of a special day. Flat color and thin lines, like [SunScene]. */
@Composable
fun DayScene(
    kind: Solstice,
    moment: () -> Float,
    modifier: Modifier = Modifier,
    raised: Boolean = false,
    /** Equal days: the light half beside the dark one, for a phone held sideways with the text at the start and buttons at the end. */
    beside: Boolean = false,
) {
    val dark = Look.dark
    Canvas(modifier) {
        // Decoration must never crash a screen.
        try {
            val motion = DayMotion.at(kind, moment(), dark)
            if (kind == Solstice.LONGEST || kind == Solstice.SHORTEST) drawTurn(kind, motion, raised, dark) else drawEqual(motion, beside, dark)
        } catch (_: RuntimeException) {
            drawRect(DayMotion.day(dark).sky)
        }
    }
}

private fun DrawScope.drawTurn(kind: Solstice, motion: DayMotion, raised: Boolean, dark: Boolean) {
    val usual = Scene(size, this, raised, null)
    val unit = usual.unit
    val colors = motion.colors
    val fall = (size.height - usual.horizon + usual.line) * motion.fallen
    val horizon = usual.horizon + fall
    // The view follows the sinking ground a little, so the large sun ends below the words.
    val base = usual.horizon + 0.38f * fall

    drawRect(colors.sky)
    if (kind == Solstice.LONGEST) {
        val arc = Path()
        for (step in 0..60) {
            val angle = PI.toFloat() * step / 60
            val point = Offset(size.width * (0.5f - 0.46f * cos(angle)), base - 190 * unit * sin(angle))
            if (step == 0) arc.moveTo(point.x, point.y) else arc.lineTo(point.x, point.y)
        }
        clipRect(bottom = horizon) { drawPath(arc, colors.ink, style = Stroke(usual.line)) }
    }
    clipRect(bottom = horizon) {
        drawCircle(colors.sun, motion.radius * unit, Offset(size.width * motion.x, base - motion.height * unit))
    }
    if (horizon >= size.height) return
    drawRect(colors.ground, Offset(0f, horizon), Size(size.width, size.height - horizon))
    drawLine(colors.ink, Offset(0f, horizon), Offset(size.width, horizon), usual.line)
    if (motion.light > 0) {
        val half = size.width / 2 * motion.light
        drawLine(SunColors.at(0f, dark).sun, Offset(size.width / 2 - half, horizon), Offset(size.width / 2 + half, horizon), 4 * unit)
    }
}

private fun DrawScope.drawEqual(motion: DayMotion, beside: Boolean, dark: Boolean) {
    val unit = Scene(size, this, false, null).unit
    val across = if (beside) size.width else size.height
    val along = if (beside) size.height else size.width
    // The text stands in the light half, so on a right-to-left phone held sideways the light comes from the right.
    val mirrored = beside && layoutDirection == LayoutDirection.Rtl
    val middle = across / 2
    val done = middle * motion.halves

    /** A band between two places across the picture. */
    fun band(from: Float, to: Float, draw: DrawScope.() -> Unit) {
        val low = if (mirrored) across - to else from
        val high = if (mirrored) across - from else to
        if (beside) clipRect(low, 0f, high, size.height, block = draw) else clipRect(0f, low, size.width, high, block = draw)
    }
    drawRect(motion.colors.sky)
    band(0f, done) { drawRect(DayMotion.day(dark).sky) }
    band(across - done, across) { drawRect(DayMotion.night(dark).sky) }

    val place = middle - motion.height * unit
    val shown = if (mirrored) across - place else place
    val sun = if (beside) Offset(shown, along / 2) else Offset(along * motion.x, shown)
    band(0f, middle) { drawCircle(SunColors.at(60f, dark).sun, motion.radius * unit, sun) }
    band(middle, across) { drawCircle(SunColors.at(-30f, dark).sun, motion.radius * unit, sun) }
    if (motion.halves >= 1f) {
        val line = 1.5.dp.toPx()
        if (beside) {
            drawLine(motion.colors.ink, Offset(middle, 0f), Offset(middle, size.height), line)
        } else {
            drawLine(motion.colors.ink, Offset(0f, middle), Offset(size.width, middle), line)
        }
    }
}
