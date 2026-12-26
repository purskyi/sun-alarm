package app.sunalarm.data

import app.sunalarm.domain.Alarm
import java.time.LocalDate

/** Leaves out one ring of one alarm, or brings it back with null. Nothing else changes, and the alarm stays on. */
fun AppSettings.withSkip(id: Int, date: LocalDate?): AppSettings =
    copy(alarms = alarms.map { if (it.id == id) it.copy(skipDate = date) else it })

/**
 * [alarm] as it should be saved from the Edit screen or the switch on Home. The skipped day is taken from the saved
 * settings, because the notice may have changed it while that screen was open.
 */
fun AppSettings.keepingSkip(alarm: Alarm): Alarm = alarm.copy(skipDate = alarms.firstOrNull { it.id == alarm.id }?.skipDate)
