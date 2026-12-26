package app.sunalarm.ui

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sunalarm.domain.Solstice
import kotlin.math.PI
import kotlin.math.sin

/** True when the person switched animations off in the accessibility or developer settings. */
@Composable
fun reducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

/** The line the sun follows. Both take a value from 0 at the left end to 1 at the right end. */
enum class SunPath {
    /** Two hours before to two hours after sunrise, which lies in the middle. */
    MORNING {
        override fun height(part: Float) = rise(part * 240 - 120)
    },

    /** A whole day: below the horizon, sunrise, noon, sunset, and below it again. */
    DAY {
        override fun height(part: Float) = when {
            part < NIGHT -> -0.73f * sin((NIGHT - part) / NIGHT * PI.toFloat() / 2)
            part > 1 - NIGHT -> -0.73f * sin((part - 1 + NIGHT) / NIGHT * PI.toFloat() / 2)
            else -> sin((part - NIGHT) / (1 - 2 * NIGHT) * PI.toFloat())
        }
    };

    /** 1 at the top, 0 on the horizon, negative below it. */
    abstract fun height(part: Float): Float

    companion object {
        /** The share of [DAY] on each side that shows the night. */
        const val NIGHT = 0.16f

        private fun rise(minutes: Float) = (if (minutes < 0) 0.73f else 1f) * sin(minutes / 120 * PI.toFloat() / 2)
    }
}

/**
 * Flat sky, one line for the sun's path, the horizon, one round hill and the sun.
 * It only draws again when a value it reads changes, so it uses no power while nothing moves.
 * [onDrag] gets the new place on the path, and null when the finger is lifted.
 */
@Composable
fun SunScene(
    path: SunPath,
    part: () -> Float,
    colors: () -> SunColors,
    modifier: Modifier = Modifier,
    /** Puts the horizon near the middle, to leave room for buttons below it. */
    raised: Boolean = false,
    /** On the longest day the sun is larger and climbs as high as it can. On the shortest it is small and stays low. */
    solstice: Solstice? = null,
    onDrag: ((Float?) -> Unit)? = null,
) {
    val drag by rememberUpdatedState(onDrag)
    val dark = Look.dark
    val touch = if (onDrag == null) {
        Modifier
    } else {
        Modifier.pointerInput(solstice) {
            detectHorizontalDragGestures(onDragEnd = { drag?.invoke(null) }, onDragCancel = { drag?.invoke(null) }) { event, _ ->
                event.consume()
                val scene = Scene(Size(size.width.toFloat(), size.height.toFloat()), this, raised, solstice)
                drag?.invoke(((event.position.x - scene.left) / scene.width).coerceIn(0f, 1f))
            }
        }
    }
    Canvas(modifier.then(touch)) {
        // Decoration must never crash a screen. If drawing fails, a plain color stays.
        try {
            draw(path, part(), colors(), raised, solstice)
        } catch (_: RuntimeException) {
            drawRect(SunColors.at(0f, dark).sky)
        }
    }
}

/** Sizes from the design, made smaller when there is little height, as on a phone held sideways. */
internal class Scene(size: Size, density: Density, raised: Boolean, solstice: Solstice?) {
    val unit = with(density) { minOf(1.dp.toPx(), size.height / if (size.height < 480.dp.toPx()) 680f else 420f) }
    val radius = when (solstice) {
        Solstice.LONGEST -> 58
        Solstice.SHORTEST -> 34
        else -> 48
    } * unit
    val rise = (if (solstice == Solstice.SHORTEST) 52 else 96) * unit
    val horizon = with(density) {
        if (raised && size.height >= 480.dp.toPx()) maxOf(size.height * 0.474f, 330.dp.toPx()) else size.height - 120 * unit
    }
    val left = size.width * 0.185f
    val width = size.width * 0.63f
    val hillRadius = maxOf(470 * unit, size.width * 1.2f)
    val hillTop = horizon + 90 * unit
    val line = with(density) { 1.5.dp.toPx() }

    fun point(path: SunPath, part: Float) = Offset(left + width * part, horizon - rise * path.height(part))
}

private fun DrawScope.draw(path: SunPath, part: Float, colors: SunColors, raised: Boolean, solstice: Solstice?) {
    val scene = Scene(size, this, raised, solstice)
    val below = Size(size.width, size.height - scene.horizon)
    val ground = Offset(0f, scene.horizon)

    drawRect(colors.sky)
    val curve = Path()
    for (step in 0..60) {
        val point = scene.point(path, step / 60f)
        if (step == 0) curve.moveTo(point.x, point.y) else curve.lineTo(point.x, point.y)
    }
    drawPath(curve, colors.ink, style = Stroke(scene.line))
    drawRect(colors.ground, ground, below, alpha = 0.5f)
    clipRect(top = scene.horizon) {
        drawCircle(
            colors.ground, scene.hillRadius, Offset(size.width * 0.85f, scene.hillTop + scene.hillRadius), alpha = 0.55f,
        )
    }
    drawCircle(colors.sun, scene.radius, scene.point(path, part))
    drawRect(colors.ground, ground, below, alpha = 0.22f)
    drawLine(colors.ink, ground, Offset(size.width, scene.horizon), scene.line)
}
