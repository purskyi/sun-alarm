package app.sunalarm

import app.sunalarm.ui.SunColors
import app.sunalarm.widget.WidgetLayout
import app.sunalarm.widget.WidgetWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The widget must be readable in every size, text size and language, at every moment of the morning. */
class WidgetLayoutTest {
    /** A little wider than the real letters. */
    private val measure = WidgetLayout.Measure { text, size, _ -> text.length * size * 0.62f }

    private val phrases = listOf(
        WidgetWords("Alarm Sat, Dec 26", "07:46", "Sunrise Sat 08:16"),
        WidgetWords("Alarm Sat, Dec 26", "10:46 AM", "Sunrise Sat 10:16 AM"),
        WidgetWords("Alarm Donnerstag, 26. Dezember", "10:46 AM", "Sonnenaufgang Do. 10:16 AM"),
        WidgetWords("", "No alarm is on", "No location saved"),
        WidgetWords("Rings again", "07:56", "Sunrise Sat 08:16"),
        WidgetWords("", "Check your alarm", ""),
    )

    private fun everyLayout(check: (WidgetLayout, String) -> Unit) {
        for (width in listOf(57f, 110f, 146f, 203f, 229f, 230f, 276f, 320f, 403f, 660f, 1_200f)) {
            for (height in listOf(40f, 57f, 65f, 66f, 99f, 100f, 118f, 150f, 220f, 337f, 600f)) {
                for (font in listOf(0.85f, 1f, 1.3f, 2f)) {
                    for (minutes in listOf(-500f, -120f, -60f, -5f, 0f, 30f, 120f, 700f)) {
                        phrases.forEach { check(WidgetLayout.of(width, height, font, it, minutes, measure), "$width x $height, font $font, $minutes min, $it") }
                    }
                }
            }
        }
    }

    @Test
    fun nothingLeavesTheWidgetOrOverlaps() = everyLayout { layout, where ->
        val blocks = listOfNotNull(layout.label, layout.big, layout.sunrise)
        blocks.forEach { block ->
            assertTrue("Height, $where", block.top >= 0 && block.bottom + block.size * 0.05f <= layout.height)
            block.lines.forEach { line ->
                val end = block.left + measure.width(line, block.size, false)
                assertTrue("Width, $where", block.left >= 0 && end <= layout.width + 0.5f)
                layout.sun?.let { sun ->
                    assertTrue("Sun, $where", end <= sun.left || block.bottom <= sun.top || block.top >= sun.bottom)
                }
            }
        }
        blocks.zipWithNext { a, b ->
            assertTrue("Order, $where", a.bottom < b.top || a.left + a.width <= b.left)
        }
    }

    @Test
    fun theSunStaysInThePicture() = everyLayout { layout, where ->
        layout.sun?.let {
            assertTrue(where, it.left >= 0 && it.x + it.radius <= layout.width && it.top >= 0 && it.y <= layout.height)
        }
    }

    @Test
    fun usualSizesShowEverything() {
        listOf(146f to 118f, 146f to 150f, 203f to 180f, 276f to 118f, 320f to 150f, 403f to 220f, 320f to 66f, 146f to 70f).forEach { (width, height) ->
            phrases.take(2).forEach { words ->
                val layout = WidgetLayout.of(width, height, 1f, words, -30f, measure)
                assertNotNull("$width x $height", layout.label)
                assertNotNull("$width x $height", layout.sunrise)
                assertTrue("$width x $height: ${layout.big.size}", layout.big.size >= if (height < 100) 18f else 23f)
                assertEquals(words.big, layout.big.lines.joinToString(" "))
                assertEquals(words.sunrise, layout.sunrise!!.lines.joinToString(" "))
            }
        }
    }

    @Test
    fun aTimeIsNeverBrokenAndAMessageIsBrokenEvenly() {
        everyLayout { layout, where -> if (layout.big.lines.first().first().isDigit()) assertEquals(where, 1, layout.big.lines.size) }
        val message = WidgetLayout.of(403f, 200f, 1f, phrases[3], 0f, measure)
        assertEquals(listOf("No alarm", "is on"), message.big.lines)
    }

    @Test
    fun strangeSizesDoNotCrash() {
        listOf(0f, -5f, 1f, Float.NaN, Float.POSITIVE_INFINITY, 1e9f).forEach { value ->
            phrases.forEach {
                WidgetLayout.of(value, 150f, 1f, it, 0f, measure)
                WidgetLayout.of(320f, value, 1f, it, 0f, measure)
                WidgetLayout.of(320f, 150f, value, it, value, measure)
            }
        }
    }

    @Test
    fun emptyWordsTakeNoRoom() {
        val layout = WidgetLayout.of(320f, 150f, 1f, WidgetWords("", "No alarm is on", ""), 0f, measure)
        assertNull(layout.label)
        assertNull(layout.sunrise)
    }

    @Test
    fun theSunIsBelowTheHorizonBeforeSunriseAndAboveItAfterwards() {
        fun height(minutes: Float) = WidgetLayout.of(320f, 150f, 1f, phrases[0], minutes, measure).let { it.horizon!! - it.sun!!.y }
        assertTrue(height(-60f) < 0)
        assertEquals(0f, height(0f), 0.01f)
        assertTrue(height(60f) > 0)
    }

    /** The same colors as on the screens of the app. The lowest contrast is 4.44, 16 minutes before sunrise. */
    @Test
    fun wordsCanBeReadOnEverySky() {
        (-120..120).forEach { minutes ->
            listOf(false, true).map { SunColors.at(minutes.toFloat(), it) }.forEach { colors ->
                assertTrue("$minutes: ${SunColors.contrast(colors.ink, colors.sky)}", SunColors.contrast(colors.ink, colors.sky) >= 4.4f)
            }
        }
    }

    /** Android 17 refuses more than 6 bytes for each pixel of the screen. */
    @Test
    fun picturesStayWellBelowTheLimitOfAndroid() {
        val screen = 1_080L * 2_400
        fun bytes(sizes: List<Pair<Float, Float>>, versions: Int = 1): Double {
            val scale = 3f * WidgetLayout.pictureScale(sizes, 3f, screen, versions)
            return versions * sizes.sumOf { (w, h) -> w.toDouble() * h * scale * scale * 4 }
        }
        val usual = listOf(320f to 150f, 660f to 90f)
        assertEquals(1f, WidgetLayout.pictureScale(usual, 3f, screen), 0f)
        assertTrue(bytes(usual) < screen * 6)
        assertTrue(bytes(List(8) { 1_200f to 800f }) < screen * 3.01)
        assertEquals(1f, WidgetLayout.pictureScale(emptyList(), 3f, screen), 0f)
        // A light and a dark version together stay below it too, and a usual widget is still drawn in full size.
        assertEquals(1f, WidgetLayout.pictureScale(usual, 3f, screen, versions = 2), 0f)
        assertTrue(bytes(List(8) { 1_200f to 800f }, versions = 2) < screen * 3.01)
    }

    @Test
    fun theWidgetCannotReachTheAlarm() {
        val android = "http://schemas.android.com/apk/res/android"
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        fun parse(path: String) = factory.newDocumentBuilder().parse(File("src/main/$path")).documentElement
        val receivers = parse("AndroidManifest.xml").getElementsByTagName("receiver")
        val widget = (0 until receivers.length).map { receivers.item(it) as Element }.single { it.getAttributeNS(android, "name") == ".widget.SunWidget" }
        assertEquals("false", widget.getAttributeNS(android, "exported"))
        assertEquals(":widget", widget.getAttributeNS(android, "process"))

        val code = File("src/main/java/app/sunalarm/widget").listFiles().orEmpty().filter { it.extension == "kt" }
        assertEquals(4, code.size)
        code.forEach { file ->
            val text = file.readText()
            listOf("RingService", "RTC_WAKEUP", "setAlarmClock", "place.name", "startForeground").forEach {
                assertTrue("${file.name}: $it", it !in text)
            }
            // It asks the scheduler what comes next and loads the settings, and does nothing else with them.
            assertTrue(file.name, !Regex("""AlarmScheduler\(\w+\)(?!\.upcoming\(\))""").containsMatchIn(text))
            assertTrue(file.name, !Regex("""Store\(\w+\)\.(?!load\(\))""").containsMatchIn(text))
        }

        // Two files, one widget. Only the newer one can say that the lock screen is left out.
        fun info(folder: String) = parse("res/$folder/sun_widget.xml").attributes.let { all ->
            (0 until all.length).associate { all.item(it).localName to all.item(it).nodeValue }
        }
        assertEquals("home_screen", info("xml")["widgetCategory"])
        assertEquals("home_screen|not_keyguard", info("xml-v36")["widgetCategory"])
        assertEquals(info("xml") - "widgetCategory", info("xml-v36") - "widgetCategory")
        assertEquals("0", info("xml")["updatePeriodMillis"])
    }
}
