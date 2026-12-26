package app.sunalarm.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.util.SizeF
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import app.sunalarm.R
import app.sunalarm.ui.SunColors
import kotlin.math.roundToInt

/**
 * Draws the widget in the app's own font and style. Launchers cannot load a font from an app, so the widget is a picture.
 * The words are also given to the screen reader, see [SunWidget].
 */
class WidgetPainter(context: Context) {
    private val resources = context.resources
    private val small = text(600, 0f)
    private val big = text(700, -0.045f)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun text(weight: Int, tracking: Float) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        typeface = runCatching { interTight(weight) }.getOrDefault(Typeface.DEFAULT_BOLD)
        letterSpacing = tracking
    }

    private fun interTight(weight: Int): Typeface {
        val font = Font.Builder(resources, R.font.inter_tight).setWeight(weight).setFontVariationSettings("'wght' $weight").build()
        // The font has no Arabic or Chinese letters, for example. Those come from the phone.
        return Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).setSystemFallback("sans-serif").build()
    }

    private fun measure(text: String, size: Float, isBig: Boolean): Float =
        (if (isBig) big else small).apply { textSize = size }.measureText(text)

    fun layout(size: SizeF, words: WidgetWords, fromSunrise: Float): WidgetLayout =
        WidgetLayout.of(size.width, size.height, resources.configuration.fontScale, words, fromSunrise, ::measure)

    /** [scale] is the number of pixels for one dp. */
    fun paint(layout: WidgetLayout, fromSunrise: Float, scale: Float, dark: Boolean): Bitmap {
        val width = (layout.width * scale).roundToInt().coerceAtLeast(1)
        val bitmap = createBitmap(width, (layout.height * scale).roundToInt().coerceAtLeast(1))
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        draw(canvas, layout, SunColors.at(fromSunrise, dark))
        return bitmap
    }

    private fun draw(canvas: Canvas, layout: WidgetLayout, colors: SunColors) {
        canvas.drawColor(colors.sky.toArgb())
        if (layout.horizon != null && layout.curve != null && layout.sun != null) {
            scene(canvas, layout, layout.horizon, layout.curve, layout.sun, colors)
        }
        listOfNotNull(layout.label, layout.sunrise).forEach { write(canvas, it, small, colors.ink.toArgb()) }
        write(canvas, layout.big, big, colors.ink.toArgb())
    }

    /** The same picture as SunScene in the app, in the same order. */
    private fun scene(canvas: Canvas, layout: WidgetLayout, horizon: Float, curve: SunCurve, sun: Sun, colors: SunColors) {
        val ink = colors.ink.toArgb()
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = ink
        }
        if (curve.right > curve.left) {
            val path = Path()
            for (step in 0..60) {
                val part = step / 60f
                if (step == 0) path.moveTo(curve.x(part), curve.y(part)) else path.lineTo(curve.x(part), curve.y(part))
            }
            canvas.drawPath(path, line)
        }
        ground(canvas, layout, horizon, colors, 0.5f)
        fill.color = colors.ground.copy(alpha = 0.55f).toArgb()
        val hill = layout.width * 1.2f
        // The hill starts below the horizon, so it needs no clipping.
        canvas.drawCircle(layout.width * 0.85f, horizon + (layout.height - horizon) * 0.6f + hill, hill, fill)
        fill.color = colors.sun.toArgb()
        canvas.drawCircle(sun.x, sun.y, sun.radius, fill)
        ground(canvas, layout, horizon, colors, 0.22f)
        canvas.drawLine(0f, horizon, layout.width, horizon, line)
    }

    private fun ground(canvas: Canvas, layout: WidgetLayout, horizon: Float, colors: SunColors, alpha: Float) {
        fill.color = colors.ground.copy(alpha = alpha).toArgb()
        canvas.drawRect(0f, horizon, layout.width, layout.height, fill)
    }

    private fun write(canvas: Canvas, block: TextBlock, paint: Paint, color: Int) {
        paint.textSize = block.size
        paint.color = color
        val edge = Rect()
        block.lines.forEachIndexed { index, line ->
            // Letters have some air on their left. Without it, large and small lines start at exactly the same edge.
            paint.getTextBounds(line, 0, line.length, edge)
            canvas.drawText(line, block.left - edge.left, block.baseline(index), paint)
        }
    }
}
