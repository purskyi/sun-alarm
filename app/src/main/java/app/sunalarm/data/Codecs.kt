package app.sunalarm.data

import app.sunalarm.domain.Alarm
import app.sunalarm.domain.Pause
import app.sunalarm.domain.Place
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.Snooze
import app.sunalarm.domain.WakeCheck
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Everything the user has set up. Stored only in credential-protected storage. */
data class AppSettings(
    val setupDone: Boolean = false,
    val place: Place? = null,
    val fallbackTime: LocalTime = LocalTime.of(7, 0),
    val alarms: List<Alarm> = emptyList(),
    /** Looks for problems in the evening and tells the person while there is time to fix them. */
    val eveningCheck: Boolean = true,
    /** Raises a low alarm volume while an alarm rings, and puts it back afterwards. */
    val loud: Boolean = false,
    /** No alarm rings on these days. A pause that is over has no effect. */
    val pause: Pause? = null,
    /** A silent notice one hour before each alarm, with a button that turns off only that ring. */
    val earlyNotice: Boolean = false,
)

/** Alarms that are ringing now. Lets a ring continue after the process or the phone restarts. */
data class ActiveRing(
    val alarmIds: List<Int>,
    val startedAt: Instant,
    val snoozeMinutes: Int,
    val fadeSeconds: Int,
    /** The alarm volume to put back, if it was raised for this ring. */
    val volumeBefore: Int? = null,
)

/** Every value is checked while reading, so a damaged file can never create an impossible alarm. */
object SettingsCodec {
    fun encode(settings: AppSettings): String = JSONObject()
        .put("v", 1)
        .put("setupDone", settings.setupDone)
        .put("fallback", settings.fallbackTime.toSecondOfDay() / 60)
        .put("evening", settings.eveningCheck).put("loud", settings.loud)
        .put("early", settings.earlyNotice).putPause(settings.pause)
        .put("alarms", JSONArray(settings.alarms.map(::alarm)))
        .apply {
            settings.place?.let {
                put(
                    "place",
                    JSONObject().put("lat", it.latitude).put("lon", it.longitude).putOpt("name", it.name)
                        .put("source", it.source.name).put("at", it.savedAt.epochSecond)
                        .put("offset", it.standardOffsetSeconds),
                )
            }
        }.toString()

    fun decode(text: String): AppSettings {
        val json = JSONObject(text)
        return AppSettings(
            setupDone = json.optBoolean("setupDone"),
            place = json.optJSONObject("place")?.let(::place),
            fallbackTime = json.minuteOfDay("fallback") ?: LocalTime.of(7, 0),
            alarms = json.optJSONArray("alarms").objects().mapNotNull(::alarm)
                .distinctBy { it.id }.take(Alarm.MAX_ALARMS),
            eveningCheck = json.optBoolean("evening", true),
            loud = json.optBoolean("loud"),
            pause = json.pause(),
            earlyNotice = json.optBoolean("early"),
        )
    }

    private fun place(json: JSONObject): Place? = Place.create(
        json.optDouble("lat"), json.optDouble("lon"), json.string("name"),
        Place.Source.entries.firstOrNull { it.name == json.optString("source") } ?: Place.Source.MANUAL,
        Instant.ofEpochSecond(json.optLong("at").coerceIn(0, MAX_EPOCH_SECOND)),
        json.optInt("offset"),
    )

    private fun alarm(alarm: Alarm): JSONObject = JSONObject()
        .put("id", alarm.id).put("on", alarm.enabled).put("offset", alarm.offsetMinutes)
        .put("days", JSONArray(alarm.days.map { it.value }.sorted()))
        .putOpt("notBefore", alarm.notBefore?.let { it.toSecondOfDay() / 60 })
        .putOpt("notAfter", alarm.notAfter?.let { it.toSecondOfDay() / 60 })
        .putOpt("sound", alarm.soundUri).put("vibrate", alarm.vibrate)
        .put("snooze", alarm.snoozeMinutes).put("fade", alarm.fadeSeconds)
        .putOpt("skip", alarm.skipDate?.toEpochDay()).put("wakeCheck", alarm.wakeCheck)
        .putOpt("time", alarm.fixedTime?.let { it.toSecondOfDay() / 60 })
        .putOpt("once", alarm.onceDate?.toEpochDay()).putOpt("label", alarm.label)

    private fun alarm(json: JSONObject): Alarm? {
        val days = json.optJSONArray("days") ?: return null
        return Alarm(
            id = json.optInt("id"),
            enabled = json.optBoolean("on"),
            offsetMinutes = json.optInt("offset"),
            days = (0 until days.length()).map { days.optInt(it) }.filter { it in 1..7 }.map(DayOfWeek::of).toSet(),
            notBefore = json.minuteOfDay("notBefore"),
            notAfter = json.minuteOfDay("notAfter"),
            soundUri = json.string("sound")?.takeIf(Alarm::isAllowedSound),
            vibrate = json.optBoolean("vibrate", true),
            snoozeMinutes = json.optInt("snooze", 10),
            fadeSeconds = json.optInt("fade", 60),
            skipDate = json.day("skip"),
            wakeCheck = json.optBoolean("wakeCheck"),
            fixedTime = json.minuteOfDay("time"),
            onceDate = json.day("once"),
            label = json.string("label")?.let(Alarm::cleanLabel),
        ).takeIf { it.isValid }
    }
}

object PlanCodec {
    fun encode(plans: List<RingPlan>): String = JSONObject().put("v", 1).put(
        "plans",
        JSONArray(
            plans.map { plan ->
                JSONObject().put("id", plan.alarmId)
                    .put(
                        "rings",
                        JSONArray(
                            plan.rings.map {
                                JSONObject().put("day", it.date.toEpochDay()).put("at", it.trigger.toEpochMilli())
                            },
                        ),
                    )
                    .putOpt("sound", plan.soundUri).put("vibrate", plan.vibrate)
                    .put("snooze", plan.snoozeMinutes).put("fade", plan.fadeSeconds)
                    .putOpt("handled", plan.handledDate?.toEpochDay()).putOpt("handledAt", plan.handledAt?.toEpochMilli())
                    .put("check", plan.check.name).put("loud", plan.loud).put("once", plan.once).putPause(plan.pause)
                    .putOpt("silencedDay", plan.silenced?.date?.toEpochDay()).putOpt("silencedAt", plan.silenced?.trigger?.toEpochMilli())
                    .apply {
                        plan.snooze?.let {
                            put("snoozeAt", it.until.toEpochMilli())
                            put("snoozeElapsed", it.untilElapsedMs)
                            put("snoozeBoot", it.bootCount)
                        }
                    }
            },
        ),
    ).toString()

    fun decode(text: String): List<RingPlan> =
        JSONObject(text).getJSONArray("plans").objects().mapNotNull(::plan).distinctBy { it.alarmId }

    private fun ring(json: JSONObject, dayKey: String, atKey: String): PlannedRing? {
        val day = json.optLong(dayKey, Long.MIN_VALUE)
        val at = json.optLong(atKey, Long.MIN_VALUE)
        if (day !in 0..MAX_EPOCH_DAY || at !in 0..MAX_EPOCH_SECOND * 1000) return null
        return PlannedRing(LocalDate.ofEpochDay(day), Instant.ofEpochMilli(at))
    }

    private fun plan(json: JSONObject): RingPlan? {
        val id = json.optInt("id")
        if (id !in 1..Alarm.MAX_ID && id != RingPlan.TEST_ID) return null
        return RingPlan(
            alarmId = id,
            rings = json.optJSONArray("rings").objects().mapNotNull { ring(it, "day", "at") }.sortedBy { it.trigger },
            soundUri = json.string("sound")?.takeIf(Alarm::isAllowedSound),
            vibrate = json.optBoolean("vibrate", true),
            snoozeMinutes = json.optInt("snooze").takeIf { it in Alarm.SNOOZE_CHOICES } ?: 10,
            fadeSeconds = json.optInt("fade", 60).coerceIn(0, Alarm.MAX_FADE),
            handledDate = json.day("handled"),
            snooze = json.optLong("snoozeAt", -1).takeIf { it in 0..MAX_EPOCH_SECOND * 1000 }?.let {
                Snooze(Instant.ofEpochMilli(it), json.optLong("snoozeElapsed"), json.optInt("snoozeBoot", -1))
            },
            check = WakeCheck.entries.firstOrNull { it.name == json.optString("check") } ?: WakeCheck.OFF,
            loud = json.optBoolean("loud"),
            handledAt = json.optLong("handledAt", -1).takeIf { it in 0..MAX_EPOCH_SECOND * 1000 }?.let(Instant::ofEpochMilli),
            once = json.optBoolean("once"),
            pause = json.pause(),
            silenced = ring(json, "silencedDay", "silencedAt"),
        )
    }
}

object ActiveRingCodec {
    fun encode(ring: ActiveRing): String = JSONObject().put("ids", JSONArray(ring.alarmIds))
        .put("at", ring.startedAt.toEpochMilli()).put("snooze", ring.snoozeMinutes)
        .put("fade", ring.fadeSeconds).putOpt("volume", ring.volumeBefore).toString()

    fun decode(text: String): ActiveRing {
        val json = JSONObject(text)
        val ids = json.getJSONArray("ids")
        return ActiveRing(
            (0 until ids.length()).map { ids.optInt(it) }.filter { it in 1..RingPlan.TEST_ID },
            Instant.ofEpochMilli(json.getLong("at").coerceIn(0, MAX_EPOCH_SECOND * 1000)),
            json.optInt("snooze").takeIf { it in Alarm.SNOOZE_CHOICES } ?: 10,
            json.optInt("fade").coerceIn(0, Alarm.MAX_FADE),
            json.optInt("volume", -1).takeIf { it in 0..100 },
        )
    }
}

private const val MAX_EPOCH_SECOND = 253_402_300_799L
private const val MAX_EPOCH_DAY = 2_932_896L

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONObject.string(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }

private fun JSONObject.day(key: String): LocalDate? =
    optLong(key, -1).takeIf { it in 0..MAX_EPOCH_DAY }?.let(LocalDate::ofEpochDay)

/** Without a last day, or with impossible days, there is no pause and the alarms ring. */
private fun JSONObject.pause(): Pause? {
    return Pause.create(day("pauseFrom") ?: return null, day("pauseUntil") ?: return null)
}

private fun JSONObject.putPause(pause: Pause?): JSONObject =
    putOpt("pauseFrom", pause?.from?.toEpochDay()).putOpt("pauseUntil", pause?.until?.toEpochDay())

private fun JSONObject.minuteOfDay(key: String): LocalTime? =
    if (has(key)) optInt(key, -1).takeIf { it in 0..1439 }?.let { LocalTime.of(it / 60, it % 60) } else null
