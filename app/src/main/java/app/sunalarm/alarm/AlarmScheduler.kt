package app.sunalarm.alarm

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import app.sunalarm.MainActivity
import app.sunalarm.R
import app.sunalarm.alarm.AlarmReceiver.Companion.carry
import app.sunalarm.data.AppSettings
import app.sunalarm.data.Loaded
import app.sunalarm.data.LookStore
import app.sunalarm.data.PhoneLogStore
import app.sunalarm.data.PlanStore
import app.sunalarm.data.SettingsStore
import app.sunalarm.data.valueOrNull
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmEdits
import app.sunalarm.domain.EarlyNotice
import app.sunalarm.domain.PlanRules
import app.sunalarm.domain.PlannedRing
import app.sunalarm.domain.Promise
import app.sunalarm.domain.RingPlan
import app.sunalarm.domain.Snooze
import app.sunalarm.domain.WakeCheck
import app.sunalarm.widget.SunWidget
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What comes next, as it is really planned. */
data class Upcoming(
    /** The next ordinary ring of each alarm that is on. */
    val rings: Map<Int, PlannedRing> = emptyMap(),
    /** When a snoozed alarm, or one that waits for an answer, rings again. */
    val again: Instant? = null,
    /** The alarm that rings again unless the person says that they are awake. */
    val waitingForAnswer: Int? = null,
    /** Alarms that ring again after Snooze, or without an answer. */
    val snoozed: Set<Int> = emptySet(),
    /** Rings that were planned and then skipped or paused, as long as they could still be brought back. */
    val silenced: Map<Int, PlannedRing> = emptyMap(),
) {
    /** The switch on Home. A one-time alarm stays on until its snooze is over, or until a ring that a new time zone delayed. */
    fun showsOn(alarm: Alarm, now: Instant, zone: ZoneId): Boolean =
        AlarmEdits.isOn(alarm, now, zone) || alarm.enabled && (alarm.id in rings || alarm.id in snoozed)
}

/**
 * Keeps AlarmManager in step with the saved alarms. Each alarm has its own system alarm.
 * Every method can be called again at any time without creating a second ring.
 */
class AlarmScheduler(context: Context) {
    private val context = context.applicationContext
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val settingsStore = SettingsStore(this.context)
    private val planStore = PlanStore(this.context)

    /** Recalculates all ring times. Before the first unlock it reuses the stored plan. */
    fun rescheduleAll() = reschedule(changed = null)

    /** The new plan replaces the old one in one step, so an alarm is never missing if the phone kills the app right now. */
    private fun reschedule(changed: Int?, ringing: Int? = null) = synchronized(LOCK) {
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val stored = planStore.load().valueOrNull().orEmpty()
        val old = stored.map { settleMissed(it, now, zone) }
        val activeIds = planStore.loadActive()?.alarmIds.orEmpty()

        val plans = when (val settings = settingsStore.load()) {
            is Loaded.Value -> plansFrom(settings.value, stored, old, changed, now, zone) + old.filter {
                it.alarmId == RingPlan.TEST_ID &&
                    (it.rings.isNotEmpty() || it.snooze != null || it.alarmId in activeIds || it.alarmId == ringing)
            }
            // Locked, or the settings file is damaged: keep ringing from the plan that already exists.
            Loaded.Unavailable -> old
            Loaded.Missing -> old.filter { it.alarmId == RingPlan.TEST_ID }
        }

        savePlans(plans)
        (stored.map { it.alarmId } + listOfNotNull(changed) - plans.map { it.alarmId }.toSet()).forEach(::cancel)
        plans.forEach { arm(it, now) }
        armEveningCheck(plans, now)
        armEarlyNotices(plans, now)
        planStore.keepReserve()
        SunWidget.refresh(context)
    }

    /** Calculates the days of an alarm the user has just changed anew. A snooze that is waiting stays. */
    fun onAlarmChanged(id: Int) = synchronized(LOCK) {
        reschedule(changed = id)
        if (waitingForAnswer() != id) Notifications.cancelQuestion(context, id)
    }

    fun cancelEverything() = synchronized(LOCK) {
        planStore.load().valueOrNull().orEmpty().forEach { cancel(it.alarmId) }
        settingsStore.load().valueOrNull()?.alarms.orEmpty().forEach { cancel(it.id) }
        cancel(RingPlan.TEST_ID)
        setHelper(AlarmReceiver.ACTION_EVENING, 0, null)
        planStore.delete()
        settingsStore.delete()
        PhoneLogStore(context).delete()
        LookStore(context).delete()
        SunWidget.refresh(context)
    }

    fun scheduleTest(delayMs: Long, base: Alarm) = synchronized(LOCK) {
        val trigger = Instant.now().plusMillis(delayMs)
        val plan = RingPlan(
            RingPlan.TEST_ID, listOf(PlannedRing(trigger.atZone(ZoneId.systemDefault()).toLocalDate(), trigger)),
            base.soundUri, base.vibrate, base.snoozeMinutes, base.fadeSeconds,
            loud = settingsStore.load().valueOrNull()?.loud == true,
        )
        savePlans(planStore.load().valueOrNull().orEmpty().filter { it.alarmId != RingPlan.TEST_ID } + plan)
        arm(plan, Instant.now())
    }

    /**
     * Called when the system alarm fires. [startRinging] runs before anything is written,
     * so a storage problem can never prevent the sound.
     */
    fun onFired(id: Int, planned: PlannedRing?, promise: Promise? = null, startRinging: (Int) -> Unit) {
        // Measured first, because waiting for the lock is not the fault of the phone.
        val delay = promise?.delay(Instant.now(), SystemClock.elapsedRealtime(), bootCount())
        val limit = PlanRules.lateLimit(delay)
        synchronized(LOCK) {
            val stored = planStore.load()
            val plan = stored.valueOrNull()?.firstOrNull { it.alarmId == id }
            val rang = when {
                stored !is Loaded.Value -> {
                    // The plan is damaged or gone, yet the system says an alarm is due. Ring with safe defaults.
                    startRinging(id)
                    keepRingingDaily(id)
                    true
                }
                plan != null && planned != null && isLost(plan, planned, limit) ->
                    fire(plan.copy(rings = listOf(planned) + plan.rings.filter { it.date != planned.date }), stored.value, limit, startRinging)
                plan != null -> fire(plan, stored.value, limit, startRinging)
                planned != null && isWanted(id, planned.date) -> {
                    val lost = defaultPlan(id).copy(rings = listOf(planned))
                    fire(lost, stored.value + lost, limit, startRinging)
                }
                else -> false
            }
            reschedule(changed = null, ringing = id)
            if (promise != null && delay != null) {
                val first = planned != null && PlanRules.isFirstDelivery(plan, planned, rang) && isWanted(id, planned.date)
                if (first) runCatching { PhoneLogStore(context).addDelay(delay) }
                if (rang && delay >= Promise.WORTH_TELLING) Notifications.showLate(context, id, promise.at, delay)
                if (first && !rang) Notifications.showMissed(context, id, promise.at, R.string.missed_too_late)
            }
        }
    }

    /**
     * An old plan can stay behind when the storage was full. The system alarm carries its own time,
     * so a ring that is missing from the plan still rings.
     */
    private fun isLost(plan: RingPlan, planned: PlannedRing, limit: Duration): Boolean = plan.alarmId != RingPlan.TEST_ID &&
        plan.pause?.contains(planned.date) != true && isWanted(plan.alarmId, planned.date) &&
        PlanRules.isLost(plan, planned, Instant.now().plusSeconds(1), limit)

    /** False only when the settings can be read and say that this alarm is off or gone, or that this day is skipped or paused. */
    private fun isWanted(id: Int, date: LocalDate): Boolean {
        val settings = settingsStore.load().valueOrNull() ?: return true
        // A one-time alarm rings during a pause too.
        return settings.alarms.any { it.id == id && it.enabled && it.skipDate != date && settings.pause?.silences(it, date) != true }
    }

    /** Returns false when nothing is due. */
    private fun fire(plan: RingPlan, all: List<RingPlan>, limit: Duration, startRinging: (Int) -> Unit): Boolean {
        // System alarms can arrive a moment before the wall clock shows the exact time.
        val now = Instant.now().plusSeconds(1)
        val ring = plan.rings.firstOrNull {
            it.date != plan.handledDate && PlanRules.due(it.trigger, now, limit) == PlanRules.Due.RING
        }
        val snoozeDue = plan.snooze?.let { PlanRules.snoozeDue(plan.check, wallTime(it, now), now, limit) == PlanRules.Due.RING } == true
        if (ring == null && !snoozeDue) return false

        startRinging(plan.alarmId)
        Notifications.cancelQuestion(context, plan.alarmId)
        var next = plan.copy(check = PlanRules.checkAfterFiring(plan.check, ordinary = ring != null))
        if (snoozeDue) next = next.copy(snooze = null)
        if (ring != null) {
            next = PlanRules.afterRing(next, ring.date, ZoneId.systemDefault())
            if (plan.alarmId == RingPlan.TEST_ID) next = next.copy(rings = emptyList())
        }
        savePlans(all.map { if (it.alarmId == plan.alarmId) next else it })
        return true
    }

    /** With a damaged plan and locked settings, the same time every day is better than no alarm at all. */
    private fun keepRingingDaily(id: Int) {
        if (settingsStore.load() is Loaded.Value) return
        val now = Instant.now().atZone(ZoneId.systemDefault())
        val rings = (1L..RingPlan.RINGS_KEPT).map { now.plusDays(it) }.map { PlannedRing(it.toLocalDate(), it.toInstant()) }
        savePlans(listOf(defaultPlan(id).copy(rings = rings, handledDate = now.toLocalDate(), handledAt = now.toInstant())))
    }

    fun snooze(id: Int, minutes: Int) = snoozeFor(id, minutes * 60_000L)

    /** Rings again at once. Used when a restart of the phone or app interrupted a ring. */
    fun resume(id: Int) = snoozeFor(id, 0)

    /** After Dismiss: plans the question and the ring that follows without an answer. */
    fun startWakeCheck(ids: List<Int>) = synchronized(LOCK) {
        val plan = planStore.load().valueOrNull().orEmpty().firstOrNull { it.alarmId in ids && it.check == WakeCheck.READY }
        if (plan != null) snoozeFor(plan.alarmId, (RingPlan.ASK_AFTER + RingPlan.ASK_WAIT).toMillis(), WakeCheck.ASKING)
    }

    /** The alarm that waits for the answer to "Are you awake?", if there is one. */
    fun waitingForAnswer(): Int? = planStore.load().valueOrNull().orEmpty().firstOrNull { it.check == WakeCheck.ASKING }?.alarmId

    /** Read by the screens, so that they show what is planned and not what a new calculation would give. */
    fun upcoming(): Upcoming {
        val now = Instant.now()
        val plans = planStore.load().valueOrNull().orEmpty()
        val rings = plans.filter { it.alarmId != RingPlan.TEST_ID }.mapNotNull { plan ->
            plan.next?.let { plan.alarmId to it }
        }
        val snoozed = plans.filter { it.snooze != null }
        return Upcoming(
            rings.toMap(), snoozed.mapNotNull { it.snooze }.minOfOrNull { wallTime(it, now) }, waitingForAnswer(),
            snoozed.map { it.alarmId }.toSet(), plans.mapNotNull { plan -> plan.silenced?.let { plan.alarmId to it } }.toMap(),
        )
    }

    /** The next ordinary ring of all alarms. */
    fun nextRing(): Instant? = nextRing(planStore.load().valueOrNull().orEmpty())

    private fun nextRing(plans: List<RingPlan>): Instant? = ordinaryRings(plans).minOrNull()

    private fun ordinaryRings(plans: List<RingPlan>): List<Instant> = plans.filter { it.alarmId != RingPlan.TEST_ID }
        .flatMap { plan -> plan.rings.filter { it.date != plan.handledDate } }.map { it.trigger }

    /**
     * True when Android no longer holds the next system alarm of the stored plan, for example because a battery manager
     * stopped the app. Only useful before [rescheduleAll], which sets it again.
     */
    fun systemAlarmIsLost(): Boolean = synchronized(LOCK) {
        val now = Instant.now()
        val armed = planStore.load().valueOrNull().orEmpty().flatMap { plan ->
            listOfNotNull(plan.next?.trigger, plan.snooze?.let { wallTime(it, now) })
        }
        PlanRules.systemAlarmIsLost(armed, alarmManager.nextAlarmClock?.let { Instant.ofEpochMilli(it.triggerTime) }, now)
    }

    fun askIfAwake(id: Int) = synchronized(LOCK) {
        val plan = planStore.load().valueOrNull()?.firstOrNull { it.alarmId == id && it.check == WakeCheck.ASKING }
        plan?.snooze?.let { Notifications.showQuestion(context, id, wallTime(it, Instant.now())) }
    }

    /** The person answered. Only the ring that belongs to the question is cancelled. */
    fun confirmAwake(id: Int) = synchronized(LOCK) {
        Notifications.cancelQuestion(context, id)
        val all = planStore.load().valueOrNull().orEmpty()
        val plan = all.firstOrNull { it.alarmId == id && it.check == WakeCheck.ASKING }?.copy(snooze = null, check = WakeCheck.DONE)
        if (plan != null) {
            savePlans(all.map { if (it.alarmId == id) plan else it })
            arm(plan, Instant.now())
            SunWidget.refresh(context)
        }
    }

    private fun snoozeFor(id: Int, delayMs: Long, check: WakeCheck? = null) = synchronized(LOCK) {
        val all = planStore.load().valueOrNull().orEmpty()
        val snooze = Snooze(Instant.now().plusMillis(delayMs), SystemClock.elapsedRealtime() + delayMs, bootCount())
        val old = all.firstOrNull { it.alarmId == id } ?: defaultPlan(id)
        val plan = old.copy(snooze = snooze, check = check ?: old.check)
        savePlans(all.filter { it.alarmId != id } + plan)
        arm(plan, Instant.now())
        SunWidget.refresh(context)
    }

    /** The plan used for sound and vibration. Falls back to safe defaults when nothing is stored. */
    fun planFor(id: Int): RingPlan =
        planStore.load().valueOrNull()?.firstOrNull { it.alarmId == id } ?: defaultPlan(id)

    /** True when Android still holds a pending system alarm for this id. */
    fun isArmed(id: Int): Boolean = firePendingIntent(id, snooze = false, PendingIntent.FLAG_NO_CREATE) != null

    private fun plansFrom(
        settings: AppSettings,
        stored: List<RingPlan>,
        old: List<RingPlan>,
        changed: Int?,
        now: Instant,
        zone: ZoneId,
    ): List<RingPlan> =
        settings.alarms.filter { it.enabled }.mapNotNull { alarm ->
            val before = old.firstOrNull { it.alarmId == alarm.id }
            // The days of a changed alarm start afresh, so a later time today still rings.
            val start = if (alarm.id == changed) before?.copy(rings = emptyList(), handledDate = null, handledAt = null, silenced = null) else before
            val planned = if (alarm.id == changed) emptyList() else stored.firstOrNull { it.alarmId == alarm.id }?.rings.orEmpty()
            // A mistake in one alarm must not take the others with it.
            runCatching {
                PlanRules.refresh(start, alarm, settings.place, zone, settings.fallbackTime, settings.loud, now, planned, settings.pause)
                    .also { plan ->
                        PlanRules.overtaken(planned, alarm, plan, zone, now)
                            ?.let { Notifications.showMissed(context, alarm.id, it, R.string.missed_overtaken) }
                    }
            }.getOrDefault(before)
        }

    /** Reports rings that passed long ago, for example while the phone was switched off. */
    private fun settleMissed(plan: RingPlan, now: Instant, zone: ZoneId): RingPlan {
        val missed = PlanRules.missed(plan, now)
        var result = PlanRules.withoutMissed(plan, now, zone)
        val snooze = plan.snooze?.takeIf { PlanRules.due(wallTime(it, now), now) == PlanRules.Due.MISSED }
        val question = snooze != null && plan.check == WakeCheck.ASKING
        if (snooze != null) result = result.copy(snooze = null, check = if (question) WakeCheck.DONE else plan.check)
        // The person had already dismissed the alarm when the question was asked, so nothing was missed.
        val latest = (missed.map { it.trigger } + listOfNotNull(snooze?.until.takeIf { !question })).maxOrNull()
        if (latest != null) {
            Notifications.showMissed(context, plan.alarmId, latest, R.string.missed_silent)
            if (plan.alarmId == RingPlan.TEST_ID) result = result.copy(rings = emptyList())
        }
        return result
    }

    private fun arm(plan: RingPlan, now: Instant) {
        val next = plan.next
        val ring = next?.trigger
        val snooze = plan.snooze?.let { wallTime(it, now) }
        // A time that has already passed says nothing about how late the phone delivers.
        val promise = { at: Instant? -> at?.takeIf { it > now }?.let(::promiseFor) }
        set(plan.alarmId, snooze = false, ring, now, next, promise(ring))
        set(plan.alarmId, snooze = true, snooze, now, promise = promise(snooze))
        // A second system alarm one minute later. It moves on when the first one worked, and rings when that one got lost.
        val first = listOfNotNull(ring, snooze).minOrNull()
        setHelper(
            AlarmReceiver.ACTION_FIRE_AGAIN, plan.alarmId, first?.let { maxOf(it, now) }?.plusSeconds(60),
            next?.takeIf { it.trigger == first }, promise(first),
        )
        val question = snooze?.takeIf { plan.check == WakeCheck.ASKING }?.minus(RingPlan.ASK_WAIT)?.takeIf { it > now }
        setHelper(AlarmReceiver.ACTION_ASK, plan.alarmId, question)
    }

    private fun armEveningCheck(plans: List<RingPlan>, now: Instant) {
        // Before the first unlock the choice of the person is not readable, so nothing changes.
        val wanted = settingsStore.load().valueOrNull()?.eveningCheck ?: return
        setHelper(AlarmReceiver.ACTION_EVENING, 0, if (wanted) PlanRules.nextEveningCheck(ordinaryRings(plans), now) else null)
    }

    private fun armEarlyNotices(plans: List<RingPlan>, now: Instant) {
        // Before the first unlock no notice comes. The alarm just rings.
        val settings = settingsStore.load().valueOrNull() ?: return
        plans.filter { it.alarmId != RingPlan.TEST_ID }.forEach { plan ->
            val at = if (settings.earlyNotice) plan.next?.let { EarlyNotice.dueAt(it.trigger, now) } else null
            setHelper(AlarmReceiver.ACTION_EARLY, plan.alarmId, at)
            EarlyNotices(context).refresh(plan, settings)
        }
    }

    fun showEarlyNotice(id: Int) = synchronized(LOCK) {
        if (settingsStore.load().valueOrNull()?.earlyNotice == true) EarlyNotices(context).show(planFor(id))
    }

    /**
     * While an alarm rings, this system alarm is always about a minute ahead. If the phone kills the app and does not
     * start it again, the ring continues from here.
     */
    fun keepGuard(on: Boolean) =
        setHelper(AlarmReceiver.ACTION_GUARD, 0, if (on) Instant.now().plusSeconds(60) else null)

    /** Called by the guard. Continues a ring that nobody stopped. */
    fun continueInterrupted(startRinging: (Int) -> Unit) = synchronized(LOCK) {
        val active = planStore.loadActive()
        val id = active?.alarmIds?.firstOrNull()
        if (active != null && id != null) {
            val age = Duration.between(active.startedAt, Instant.now()).toMillis()
            if (age < RingService.RING_LIMIT_MS) {
                active.alarmIds.forEach(startRinging)
            } else {
                Notifications.showMissed(context, id, active.startedAt, R.string.missed_cut_off)
                AlarmVolume.restore(context, active.volumeBefore)
                planStore.saveActive(null)
            }
        }
        rescheduleAll()
    }

    /** System alarms beside the ring itself. They are not shown as the next alarm of the phone. */
    @SuppressLint("MissingPermission") // USE_EXACT_ALARM is granted at install and cannot be switched off.
    private fun setHelper(action: String, id: Int, at: Instant?, planned: PlannedRing? = null, promise: Promise? = null) {
        val flag = if (at == null) PendingIntent.FLAG_NO_CREATE else PendingIntent.FLAG_UPDATE_CURRENT
        val intent = Intent(context, AlarmReceiver::class.java).setAction(action).putExtra(AlarmReceiver.EXTRA_ID, id)
            .carry(planned, promise)
        val pending = PendingIntent.getBroadcast(context, id, intent, flag or PendingIntent.FLAG_IMMUTABLE) ?: return
        if (at == null) {
            alarmManager.cancel(pending)
            pending.cancel()
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
        }
    }

    @SuppressLint("MissingPermission") // USE_EXACT_ALARM is granted at install and cannot be switched off.
    private fun set(id: Int, snooze: Boolean, at: Instant?, now: Instant, planned: PlannedRing? = null, promise: Promise? = null) {
        if (at == null) {
            cancel(id, snooze)
            return
        }
        val trigger = maxOf(at, now.plusMillis(200)).toEpochMilli()
        val show = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val fire = checkNotNull(firePendingIntent(id, snooze, PendingIntent.FLAG_UPDATE_CURRENT, planned, promise))
        alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(trigger, show), fire)
    }

    private fun cancel(id: Int) {
        cancel(id, snooze = false)
        cancel(id, snooze = true)
        setHelper(AlarmReceiver.ACTION_FIRE_AGAIN, id, null)
        setHelper(AlarmReceiver.ACTION_ASK, id, null)
        setHelper(AlarmReceiver.ACTION_EARLY, id, null)
        Notifications.cancelQuestion(context, id)
        EarlyNotices(context).cancel(id)
    }

    private fun cancel(id: Int, snooze: Boolean) {
        firePendingIntent(id, snooze, PendingIntent.FLAG_NO_CREATE)?.let {
            alarmManager.cancel(it)
            it.cancel()
        }
    }

    private fun firePendingIntent(
        id: Int,
        snooze: Boolean,
        flag: Int,
        planned: PlannedRing? = null,
        promise: Promise? = null,
    ) = PendingIntent.getBroadcast(
        context,
        id * 2 + if (snooze) 1 else 0,
        AlarmReceiver.fireIntent(context, id, planned, promise),
        flag or PendingIntent.FLAG_IMMUTABLE,
    )

    /** The same moment on both clocks of the phone. */
    private fun promiseFor(at: Instant) =
        Promise(at, SystemClock.elapsedRealtime() + Duration.between(Instant.now(), at).toMillis(), bootCount())

    private fun savePlans(plans: List<RingPlan>) {
        // A full disk must not stop the system alarms from being set.
        runCatching { planStore.save(plans) }
    }

    private fun wallTime(snooze: Snooze, now: Instant): Instant =
        snooze.effectiveUntil(now, SystemClock.elapsedRealtime(), bootCount())

    private fun bootCount(): Int = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    private fun defaultPlan(id: Int) =
        RingPlan(id, emptyList(), soundUri = null, vibrate = true, snoozeMinutes = 10, fadeSeconds = 60)

    private companion object {
        val LOCK = Any()
    }
}
