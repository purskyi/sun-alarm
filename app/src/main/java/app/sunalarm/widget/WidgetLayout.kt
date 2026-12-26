package app.sunalarm.widget

import app.sunalarm.ui.SunPath
import kotlin.math.sqrt

/**
 * The words on the widget, already in the language and clock format of the phone.
 * Without a [label] the [big] text is a message instead of a time.
 */
data class WidgetWords(val label: String, val big: String, val sunrise: String) {
    /** A message can use two lines. A time such as "7:20 AM" stays together. */
    val bigLines: Int get() = if (label.isEmpty()) 2 else 1
}

/** One or two lines in one size. [top] is the upper edge of the capital letters. All values are in dp. */
data class TextBlock(val lines: List<String>, val size: Float, val left: Float, val top: Float, val width: Float) {
    val bottom: Float get() = top + height(size, lines.size)

    fun baseline(line: Int): Float = top + CAPITALS * size + line * LINE * size

    companion object {
        /** Measures of Inter Tight, as parts of the font size. */
        const val CAPITALS = 0.73f
        const val LINE = 1.1f

        fun height(size: Float, lines: Int): Float = (CAPITALS + (lines - 1) * LINE) * size
    }
}

data class Sun(val x: Float, val y: Float, val radius: Float) {
    val left: Float get() = x - radius
    val top: Float get() = y - radius
    val bottom: Float get() = y + radius
}

/** The path of the sun around the horizon, from two hours before to two hours after sunrise. */
data class SunCurve(val left: Float, val right: Float, val horizon: Float, val up: Float, val down: Float) {
    fun x(part: Float): Float = left + (right - left) * part

    fun y(part: Float): Float = SunPath.MORNING.height(part).let { horizon - it * if (it > 0) up else down }
}

/**
 * Where everything goes, for any size a launcher can give. Pure code in dp, so that every size can be unit tested.
 * Without [horizon] the widget is too low for the picture and shows only words on the sky.
 */
class WidgetLayout(
    val width: Float,
    val height: Float,
    val label: TextBlock?,
    val big: TextBlock,
    val sunrise: TextBlock?,
    val horizon: Float?,
    val curve: SunCurve?,
    val sun: Sun?,
) {
    /** Width of a text at a size, in dp. The flag says if it is the big bold text. */
    fun interface Measure {
        fun width(text: String, size: Float, big: Boolean): Float
    }

    companion object {
        private const val LOW = 100f
        private const val WIDE = 230f
        private const val SMALLEST = 9f

        /**
         * [fontScale] makes the small lines larger with the text size of the phone. The big text already fills its room.
         * [fromSunrise] is the number of minutes from sunrise to the ring.
         */
        fun of(width: Float, height: Float, fontScale: Float, words: WidgetWords, fromSunrise: Float, measure: Measure): WidgetLayout {
            // A launcher can report nonsense for a moment while the widget is being resized.
            val w = if (width.isFinite()) width.coerceIn(40f, 2_000f) else 320f
            val h = if (height.isFinite()) height.coerceIn(30f, 2_000f) else 150f
            val scale = if (fontScale.isFinite()) fontScale.coerceIn(0.8f, 2f) else 1f
            return if (h < LOW) low(w, h, scale, words, measure) else picture(w, h, scale, words, fromSunrise, measure)
        }

        private fun low(w: Float, h: Float, scale: Float, words: WidgetWords, measure: Measure): WidgetLayout {
            val margin = if (h < 60) 10f else 14f
            val room = h - 2 * margin
            val small = (12f * scale).coerceAtMost(room * 0.3f)
            val gap = room * 0.14f
            if (w >= WIDE) {
                // Two equal columns: alarm on the left, sunrise on the right.
                val column = (w - 2 * margin - 12) / 2
                val label = fit(words.label, margin, margin, column, small * 1.1f, small, false, 1, measure)
                val top = label?.let { it.bottom + gap } ?: margin
                val big = fitBig(words, margin, top, column, h - margin - top, measure)
                    .let { if (label == null) it.copy(top = (h - (it.bottom - it.top)) / 2) else it }
                val sunrise = fit(words.sunrise, margin + column + 12, top, column, h - margin - top, small * 1.15f, false, 2, measure)
                    // Both columns end on the same line.
                    ?.let { it.copy(top = maxOf(margin, big.bottom - TextBlock.height(it.size, it.lines.size))) }
                return WidgetLayout(w, h, label, big, sunrise, null, null, null)
            }
            val inner = w - 2 * margin
            val label = fit(words.label, margin, margin, inner, small * 1.1f, small, false, 1, measure)
            val top = label?.let { it.bottom + gap } ?: margin
            // The third line needs a little more height.
            val sunrise = if (h < 66) {
                null
            } else {
                fit(words.sunrise, margin, 0f, inner, small * 1.1f, small, false, 1, measure)?.let {
                    it.copy(top = h - margin - TextBlock.height(it.size, 1))
                }
            }
            val end = sunrise?.let { it.top - gap } ?: (h - margin)
            return WidgetLayout(w, h, label, fitBig(words, margin, top, inner, end - top, measure), sunrise, null, null, null)
        }

        private fun picture(
            w: Float, h: Float, scale: Float, words: WidgetWords, fromSunrise: Float, measure: Measure,
        ): WidgetLayout {
            val wide = w >= WIDE
            val margin = if (wide) 18f else 14f
            val small = ((if (wide) 14f else 12f) * scale).coerceAtMost(h * 0.12f)
            val lines = if (wide) 1 else 2
            val below = TextBlock.height(small, lines) + margin * 1.8f
            val horizon = h - below
            val radius = minOf(h * 0.17f, w * 0.12f, 48f)

            val up = minOf(horizon - margin - radius, h * 0.32f).coerceAtLeast(0f) * if (wide) 1f else 0.4f
            val down = minOf(below - radius * 0.7f, h * 0.24f).coerceAtLeast(0f)
            val right = w - margin - radius
            val curve = SunCurve(if (wide) maxOf(w * 0.64f, right - 220f) else right, right, horizon, up, down)
            val minutes = if (fromSunrise.isFinite()) fromSunrise else 0f
            val part = ((minutes + 120) / 240).coerceIn(0f, 1f)
            val sun = Sun(curve.x(part), curve.y(part), radius)

            /** Words end before the sun and its path. */
            fun room(top: Float, bottom: Float): Float {
                val end = listOfNotNull(
                    w - margin,
                    (curve.left - 8).takeIf { wide },
                    (sun.left - 6).takeIf { sun.top - 2 < bottom && sun.bottom + 2 > top },
                ).min()
                return end - margin
            }

            val label = fit(words.label, margin, margin, room(margin, margin + small), small * 1.1f, small, false, 1, measure)
            val top = (label?.bottom ?: margin) + maxOf(small * 0.7f, h * 0.05f)
            val bottom = horizon - margin * 0.7f
            // Either beside the sun, or across the whole width above it. Whichever gives the larger text.
            val above = if (wide) bottom else minOf(bottom, sun.top - 3)
            val big = listOf(bottom, above).map { fitBig(words, margin, top, room(top, it), it - top, measure) }.maxBy { it.size }
            val line = horizon + (below - TextBlock.height(small, lines)) / 2
            val sunrise = fit(
                words.sunrise, margin, line, room(line, line + TextBlock.height(small, lines)),
                TextBlock.height(small, lines) + 0.1f, small, false, 2, measure,
            )?.let { it.copy(top = horizon + (below - TextBlock.height(it.size, it.lines.size)) / 2) }
            return WidgetLayout(w, h, label, big, sunrise, horizon, curve, sun)
        }

        /** The main text is always there, however small it has to be. */
        private fun fitBig(words: WidgetWords, left: Float, top: Float, width: Float, height: Float, measure: Measure): TextBlock =
            fit(words.big, left, top, width, height, 88f, true, words.bigLines, measure) ?: run {
                val size = 100 * width / measure.width(words.big, 100f, true).coerceAtLeast(1f)
                TextBlock(listOf(words.big), size.coerceIn(1f, SMALLEST), left, top, width)
            }

        /** The largest size that fits, on one line or broken at a space. Null when even the smallest size does not fit. */
        private fun fit(
            text: String, left: Float, top: Float, width: Float, height: Float, largest: Float, big: Boolean, lines: Int, measure: Measure,
        ): TextBlock? {
            if (text.isBlank() || width <= 0 || height <= 0) return null
            val breaks = if (lines < 2) emptyList() else text.indices.filter { text[it] == ' ' }.map { listOf(text.take(it), text.drop(it + 1)) }
            return (listOf(listOf(text)) + breaks).map { parts ->
                val widest = parts.maxOf { measure.width(it, 100f, big) }.coerceAtLeast(1f)
                val size = minOf(largest, width / widest * 100f, height / TextBlock.height(1f, parts.size))
                TextBlock(parts, size, left, top, width) to widest
                // With the same size, the break that gives the most even lines.
            }.maxWith(compareBy({ it.first.size }, { -it.second })).first.takeIf { it.size >= SMALLEST }
        }

        /**
         * How much smaller the pictures must be made so that all of them stay well inside the limit of Android,
         * which is 6 bytes for each pixel of the screen. Android 17 refuses a widget above it.
         * [versions] is 2 when a light and a dark picture go along.
         */
        fun pictureScale(sizes: List<Pair<Float, Float>>, density: Float, screenPixels: Long, versions: Int = 1): Float {
            val bytes = versions * sizes.sumOf { (w, h) -> w.toDouble() * h * density * density * 4 }
            val allowed = screenPixels * 3.0
            return if (bytes <= allowed || bytes <= 0) 1f else sqrt(allowed / bytes).toFloat()
        }
    }
}
