package app.sunalarm

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import app.sunalarm.data.LookChoice
import app.sunalarm.ui.Look
import app.sunalarm.ui.Panel
import app.sunalarm.ui.SunColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Light and dark mode: the choice, and that everything can be read in both. */
class LookTest {
    private val minutes = (-150..150).map { it.toFloat() }

    private fun readable(what: String, text: Color, below: Color, least: Float = 4.5f) {
        val contrast = SunColors.contrast(text, below)
        assertTrue("$what: $contrast", contrast >= least)
    }

    @Test
    fun theChoiceWinsOverThePhone() {
        assertTrue(LookChoice.DARK.isDark(phoneIsDark = false))
        assertFalse(LookChoice.LIGHT.isDark(phoneIsDark = true))
        listOf(true, false).forEach { assertEquals(it, LookChoice.SYSTEM.isDark(phoneIsDark = it)) }
    }

    @Test
    fun aMissingOrDamagedFileFollowsThePhone() {
        listOf(null, "", "dark", "\u0000\u0000", "PURPLE").forEach { assertEquals(LookChoice.SYSTEM, LookChoice.of(it)) }
        LookChoice.entries.forEach { assertEquals(it, LookChoice.of(it.name)) }
        assertEquals(LookChoice.DARK, LookChoice.of("DARK\n"))
    }

    @Test
    fun textOnThePanelCanBeReadInBoth() = listOf(Panel.LIGHT, Panel.DARK).forEach { panel ->
        val name = if (panel.dark) "dark" else "light"
        for (paper in listOf(panel.paper, panel.raised)) {
            readable("$name text", panel.ink, paper, 7f)
            readable("$name soft text", panel.softInk, paper)
            readable("$name good", panel.good, paper)
            readable("$name bad", panel.bad, paper)
        }
        readable("$name choice", panel.ink, panel.quiet, 7f)
        readable("$name disabled button", panel.softInk, panel.quiet)
        readable("$name chosen", panel.paper, panel.ink, 7f)
        readable("$name message", Look.White, panel.notice, 7f)
        readable("$name warning", Look.White, panel.warning)
    }

    @Test
    fun theDarkSkyIsNeverBrightAndItsTextIsAlwaysWhite() = minutes.forEach {
        val dark = SunColors.at(it, dark = true)
        assertTrue("$it: ${dark.sky.luminance()}", dark.sky.luminance() < 0.1f)
        assertTrue("$it", dark.sky.luminance() <= SunColors.at(it, dark = false).sky.luminance())
        assertTrue("$it", dark.whiteInk)
        readable("$it", dark.ink, dark.sky, 7f)
    }

    @Test
    fun theSunHasTheSameColorInBothAndStandsOutFromTheDarkSky() = minutes.forEach {
        val dark = SunColors.at(it, dark = true)
        assertEquals(SunColors.at(it, dark = false).sun, dark.sun)
        readable("sun at $it", dark.sun, dark.sky, 2f)
    }

    /** Snooze is white and the slider has a white edge. Both lie on the ground, or on a phone held sideways on the sky. */
    @Test
    fun theButtonsOfTheRingingScreenStandOutInTheDark() = minutes.forEach {
        val dark = SunColors.at(it, dark = true)
        val ground = dark.ground.copy(alpha = 0.5f).compositeOver(dark.sky)
        listOf(dark.sky, ground, dark.ground).forEach { below -> readable("button at $it", Look.White, below, 7f) }
        readable("words on the slider", Look.White, Look.Black, 7f)
    }

    /** The approved design. Dark mode must not change it. */
    @Test
    fun lightModeKeepsTheApprovedColors() {
        val sky = mapOf(-120f to 0xFF17163A, -60f to 0xFF3A2968, -30f to 0xFF8A3B78, 0f to 0xFFF47C48, 60f to 0xFF8FCDF0, 120f to 0xFFCFE8F7)
        sky.forEach { (minute, color) -> assertEquals(Color(color), SunColors.at(minute, dark = false).sky) }
        assertEquals(Color(0xFFFFFFFF), Panel.LIGHT.paper)
        assertEquals(Color(0xFF0B0A14), Panel.LIGHT.ink)
    }

    /** A color outside Look.kt would stay the same in the dark. */
    @Test
    fun noScreenHasAColorOfItsOwn() {
        val screens = File("src/main/java").walk().filter { it.extension == "kt" && it.name != "Look.kt" }.toList()
        assertTrue(screens.size > 50)
        screens.forEach { assertFalse(it.name, Regex("""\bColor\((0x|red)|\bColor\.(White|Black|Gray|LightGray|DarkGray)\b""").containsMatchIn(it.readText())) }
    }
}
