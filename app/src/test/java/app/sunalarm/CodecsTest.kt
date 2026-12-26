package app.sunalarm

import app.sunalarm.data.ActiveRing
import app.sunalarm.data.ActiveRingCodec
import app.sunalarm.data.AppSettings
import app.sunalarm.data.PlanCodec
import app.sunalarm.data.SettingsCodec
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.Place
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.Snooze
import app.sunalarm.domain.WakeCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class CodecsTest {
    private val settings = AppSettings(
        setupDone = true,
        place = Place.create(52.52, -13.41, "Berlin, Germany", Place.Source.CITY, Instant.ofEpochSecond(1_800_000_000), 3600),
        fallbackTime = LocalTime.of(6, 45),
        alarms = listOf(
            Alarm(1),
            Alarm(
                7, false, 120, setOf(DayOfWeek.SUNDAY), LocalTime.MIDNIGHT, LocalTime.of(23, 59),
                "content://media/internal/audio/media/12", false, 15, 0, LocalDate.parse("2026-12-27"), true,
            ),
        ),
        eveningCheck = false,
        loud = true,
    )

    private val plan = RingPlan(
        3, listOf(PlannedRing(LocalDate.parse("2026-03-10"), Instant.ofEpochMilli(1_773_100_000_000))),
        "content://media/internal/audio/media/12", false, 5, 90, LocalDate.parse("2026-03-09"),
        Snooze(Instant.ofEpochMilli(1_773_100_300_000), 123_456, 9), WakeCheck.ASKING, true, Instant.ofEpochMilli(1_773_010_000_000),
    )

    @Test
    fun valuesSurviveARoundTrip() {
        assertEquals(settings, SettingsCodec.decode(SettingsCodec.encode(settings)))
        assertEquals(listOf(plan), PlanCodec.decode(PlanCodec.encode(listOf(plan))))
        for (volume in listOf(null, 0, 3)) {
            val active = ActiveRing(listOf(1, 2), Instant.ofEpochMilli(5), 15, 30, volume)
            assertEquals(active, ActiveRingCodec.decode(ActiveRingCodec.encode(active)))
        }
    }

    /** Files exactly as the first version of the app wrote them. An update must not lose or change an alarm. */
    @Test
    fun filesOfTheFirstVersionStillWork() {
        val old = SettingsCodec.decode(
            """{"v":1,"setupDone":true,"fallback":405,"alarms":[{"id":2,"on":true,"offset":-45,"days":[1,2,3,4,5],""" +
                """"notBefore":360,"sound":"content://media/internal/audio/media/12","vibrate":false,"snooze":5,"fade":30}],""" +
                """"place":{"lat":50.45,"lon":30.52,"name":"Kyiv","source":"CITY","at":1800000000,"offset":7200}}""",
        )
        val alarm = Alarm(
            2, true, -45, DayOfWeek.entries.toSet() - DayOfWeek.SATURDAY - DayOfWeek.SUNDAY, LocalTime.of(6, 0), null,
            "content://media/internal/audio/media/12", false, 5, 30,
        )
        assertEquals(listOf(alarm), old.alarms)
        assertEquals("Kyiv", old.place?.name)
        assertEquals(LocalTime.of(6, 45), old.fallbackTime)
        // New features: the evening check starts switched on, everything that changes how it rings starts switched off.
        assertTrue(old.eveningCheck)
        assertFalse(old.loud || old.alarms.single().wakeCheck)

        val plan = PlanCodec.decode(
            """{"v":1,"plans":[{"id":2,"rings":[{"day":20522,"at":1773100000000}],"vibrate":false,"snooze":5,"fade":30,"handled":20521}]}""",
        ).single()
        assertEquals(1, plan.rings.size)
        assertEquals(WakeCheck.OFF, plan.check)
        assertFalse(plan.loud)
        assertEquals(LocalDate.ofEpochDay(20_521), plan.handledDate)
        assertEquals(null, plan.handledAt)
        assertEquals(null, ActiveRingCodec.decode("""{"ids":[2],"at":5,"snooze":5,"fade":30}""").volumeBefore)
    }

    @Test
    fun impossibleValuesAreDropped() {
        val bad = """{"setupDone":true,"fallback":99999,"place":{"lat":900,"lon":1},"alarms":[
            {"id":-1,"days":[1]},{"id":1,"days":[],"offset":0},{"id":2,"days":[1],"offset":999},
            {"id":3,"days":[1,55],"offset":-30,"on":true,"sound":"file:///etc/passwd"},"text",null]}"""
        val read = SettingsCodec.decode(bad)
        assertEquals(null, read.place)
        assertEquals(LocalTime.of(7, 0), read.fallbackTime)
        assertEquals(listOf(3), read.alarms.map { it.id })
        assertEquals(null, read.alarms.single().soundUri)
        assertEquals(setOf(DayOfWeek.MONDAY), read.alarms.single().days)
        assertEquals(emptyList<RingPlan>(), PlanCodec.decode("""{"plans":[{"id":0},{"id":99999999}]}"""))
    }

    @Test
    fun ringPlanHoldsNoLocation() {
        val json = PlanCodec.encode(listOf(plan)).lowercase()
        listOf("lat", "lon", "place", "sunrise", "offset", "berlin", "notbefore", "notafter").forEach {
            assertFalse("found $it", it in json)
        }
    }

    @Test
    fun onlyContentSoundsAreAllowed() {
        assertTrue(Alarm.isAllowedSound("content://media/external/audio/media/5"))
        assertTrue(Alarm.isAllowedSound(Alarm.CHIMES))
        listOf("file:///sdcard/a.mp3", "http://example.com/a.mp3", "content://", "", "content://" + "a".repeat(2_000))
            .forEach { assertFalse(it.take(40), Alarm.isAllowedSound(it)) }
    }

    @Test
    fun aNewAlarmRingsAtSunriseAndSavedAlarmsKeepTheirOffset() {
        assertEquals(0, Alarm(id = 1).offsetMinutes)
        val saved = AppSettings(setupDone = true, alarms = listOf(Alarm(id = 1, offsetMinutes = -30), Alarm(id = 2)))
        assertEquals(listOf(-30, 0), SettingsCodec.decode(SettingsCodec.encode(saved)).alarms.map { it.offsetMinutes })
    }
}
