package app.sunalarm

import app.sunalarm.alarm.AlarmPlayer
import app.sunalarm.location.Cities
import app.sunalarm.ui.PolicyText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Security rules that can be read straight from the source, plus small helpers. */
class ProjectRulesTest {
    private val main = File("src/main")
    private val kotlin = main.walk().filter { it.extension == "kt" }.toList()

    @Test
    fun nothingIsLogged() {
        assertTrue(kotlin.isNotEmpty())
        val calls = Regex("""\b(Log\.[a-z]+|println|printStackTrace|System\.(out|err))\b""")
        kotlin.forEach { assertTrue(it.name, calls.find(it.readText()) == null) }
    }

    @Test
    fun everyPendingIntentIsImmutable() {
        val text = kotlin.joinToString("\n") { it.readText() }
        assertTrue("FLAG_MUTABLE" !in text)
        val calls = Regex("""PendingIntent\.get(Activity|Broadcast|Service)\(""").findAll(text).toList()
        assertTrue(calls.isNotEmpty())
        calls.forEach { assertTrue("FLAG_IMMUTABLE" in text.substring(it.range.first, it.range.first + 420)) }
    }

    @Test
    fun noNetworkCodeAndNoImages() {
        val text = kotlin.joinToString("\n") { it.readText() }
        listOf("java.net.URL", "HttpURLConnection", "WebView", "Socket(").forEach { assertTrue(it, it !in text) }
        val images = main.walk().filter { it.extension in setOf("png", "jpg", "jpeg", "webp", "gif") }.toList()
        assertEquals(emptyList<File>(), images)
    }

    @Test
    fun backupAndTransferRulesLeaveEverythingOut() {
        val domains = listOf("root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref")
        val old = File(main, "res/xml/backup_rules.xml").readText()
        val new = File(main, "res/xml/data_extraction_rules.xml").readText()
        val parts = listOf(old, new.substringAfter("<cloud-backup").substringBefore("</cloud-backup>"), new.substringAfter("<device-transfer").substringBefore("</device-transfer>"))
        parts.forEach { part ->
            assertTrue("<include" !in part)
            domains.forEach { assertTrue(it, Regex("""<exclude\s+domain="$it"\s+path="\."""").containsMatchIn(part)) }
        }
        assertTrue("android:allowBackup=\"false\"" in File(main, "AndroidManifest.xml").readText())
    }

    @Test
    fun noKeysOrPasswordsInTheProject() {
        val skipped = setOf("build", ".gradle", ".kotlin", ".git", ".idea")
        val files = File("..").canonicalFile.walk().onEnter { it.name !in skipped }.filter { it.isFile }.toList()
        assertEquals(emptyList<File>(), files.filter { it.extension in setOf("jks", "keystore", "p12", "pfx", "pem", "key") })
        val scripts = files.filter { it.name.endsWith(".kts") || it.extension == "properties" }
        assertTrue(scripts.isNotEmpty())
        scripts.forEach { assertTrue(it.name, !Regex("(?i)(storePassword|keyPassword|api_?key|secret)\\s*[=(]").containsMatchIn(it.readText())) }
    }

    @Test
    fun citiesAreValidAndSearchable() {
        assertTrue(Cities.all.size > 180)
        Cities.all.forEach { assertTrue(it.name, it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0) }
        assertEquals("São Paulo", Cities.search("sao paulo").first().name)
        assertEquals("Tromsø", Cities.search("tromso").first().name)
        assertEquals("Kyiv", Cities.search(" KYIV ").first().name)
        assertTrue(Cities.search("xyzzy").isEmpty())
    }

    @Test
    fun thePrivacyPolicyHasATitleHeadingsAndText() {
        val policy = PolicyText.parse(File(main, "res/raw/privacy_policy.txt").readText())
        assertEquals("Sun Alarm privacy policy", policy.title)
        val headings = policy.lines.filter { it.heading }.map { it.text }
        assertTrue(headings.toString(), headings.containsAll(listOf("In short", "Sharing", "Security", "Permissions", "Children", "Contact")))
        assertTrue(headings.toString(), headings.all { it.length < 70 })
        assertTrue(policy.lines.count { !it.heading } > headings.size)
    }

    @Test
    fun soundFadesInAndNeverGoesDown() {
        val levels = (0..60_000L step 500).map { AlarmPlayer.fadeLevel(it, 60_000) }
        assertTrue(levels.first() in 0.01f..0.1f)
        assertEquals(1f, levels.last(), 0f)
        assertEquals(levels.sorted(), levels)
        assertEquals(1f, AlarmPlayer.fadeLevel(0, 0), 0f)
        assertTrue(AlarmPlayer.fadeLevel(-50, 60_000) > 0f)
    }
}
