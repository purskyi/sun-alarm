package app.sunalarm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.EarlyNotices
import app.sunalarm.alarm.Notifications
import app.sunalarm.alarm.RingService
import app.sunalarm.alarm.Upcoming
import app.sunalarm.data.AppSettings
import app.sunalarm.data.LookChoice
import app.sunalarm.data.LookStore
import app.sunalarm.data.SettingsStore
import app.sunalarm.data.keepingSkip
import app.sunalarm.data.valueOrNull
import app.sunalarm.data.withSkip
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.AlarmEdits
import app.sunalarm.domain.Pause
import app.sunalarm.domain.Place
import app.sunalarm.health.PhoneNotice
import app.sunalarm.health.PhoneWatch
import app.sunalarm.location.LocationFinder
import app.sunalarm.location.LocationResult
import app.sunalarm.widget.SunWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** [ringsAt] is shown instead of [text]. [deleted] offers Undo. */
data class Message(val text: Int, val ringsAt: Instant? = null, val deleted: Alarm? = null)

data class UiState(
    val loaded: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val look: LookChoice = LookChoice.SYSTEM,
    val locating: Boolean = false,
    /** Shown once to the user. */
    val message: Message? = null,
    /** Goes up whenever system alarms were set again. */
    val scheduleVersion: Int = 0,
    /** What is really planned, read from the scheduler. */
    val upcoming: Upcoming = Upcoming(),
    /** What the phone did while the app was closed. Each stays until the person has seen it. */
    val phoneNotices: Set<PhoneNotice> = emptySet(),
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SettingsStore(application)
    private val scheduler = AlarmScheduler(application)
    private val finder = LocationFinder(application)
    private val phone = PhoneWatch(application)
    private val looks = LookStore(application)
    private val writes = Mutex()
    private var search: Job? = null
    private val mutableState = MutableStateFlow(UiState(look = looks.load()))
    val state: StateFlow<UiState> = mutableState.asStateFlow()

    /** The alarm on the edit screen. Kept here so that it survives rotation. */
    private val mutableDraft = MutableStateFlow<Alarm?>(null)
    val draft: StateFlow<Alarm?> = mutableDraft.asStateFlow()

    init {
        // A skip or its Undo came from the notification while the app is open. Home must show it at once.
        viewModelScope.launch {
            EarlyNotices.answers.drop(1).collect {
                writes.withLock {
                    val fresh = withContext(Dispatchers.IO) { store.load().valueOrNull() }
                    val upcoming = withContext(Dispatchers.IO) { scheduler.upcoming() }
                    if (fresh != null) mutableState.update { it.copy(settings = fresh, scheduleVersion = it.scheduleVersion + 1, upcoming = upcoming) }
                }
            }
        }
    }

    /** The same alarm before anything was changed. */
    private var original: Alarm? = null
    val draftChanged: Boolean get() = mutableDraft.value != original

    /** Opens an alarm on the edit screen. */
    fun edit(alarm: Alarm) {
        original = alarm
        mutableDraft.value = alarm
    }

    fun setDraft(alarm: Alarm) {
        mutableDraft.value = alarm
    }

    /** Called whenever the app comes to the front. Also repairs the schedule if anything was lost. */
    fun onOpen() = viewModelScope.launch {
        val settings = writes.withLock {
            withContext(Dispatchers.IO) {
                val value = store.load().valueOrNull() ?: AppSettings()
                // Before the alarms are set again, because that hides what was lost.
                val notices = runCatching { phone.look(scheduler, value.setupDone) }.getOrDefault(emptySet())
                scheduler.rescheduleAll()
                val upcoming = scheduler.upcoming()
                mutableState.update {
                    it.copy(
                        loaded = true, settings = value, scheduleVersion = it.scheduleVersion + 1, upcoming = upcoming,
                        phoneNotices = it.phoneNotices + notices,
                    )
                }
                value
            }
        }
        val place = settings.place
        val old = place != null && place.source == Place.Source.DEVICE && place.isOlderThanAWeek(Instant.now())
        if (settings.setupDone && old && finder.hasPermission) locate(quiet = true)
    }

    fun saveAlarm(alarm: Alarm) {
        if (alarm.id == 0 && state.value.settings.alarms.size >= Alarm.MAX_ALARMS) {
            show(R.string.too_many_alarms)
            return
        }
        store(alarm, tell = true) { new -> AlarmEdits.prepared(new, Instant.now(), ZoneId.systemDefault()) }
    }

    /** Turns the switch of an alarm on Home to the other side. */
    fun switchAlarm(alarm: Alarm) {
        val zone = ZoneId.systemDefault()
        val on = state.value.upcoming.showsOn(alarm, Instant.now(), zone)
        store(alarm) { new -> AlarmEdits.switched(new, !on, Instant.now(), zone) }
    }

    /** [tell] says when the alarm rings next. */
    private fun store(alarm: Alarm, tell: Boolean = false, prepare: (Alarm) -> Alarm) {
        val idIn = { settings: AppSettings -> if (alarm.id == 0) settings.alarms.maxOf { it.id } else alarm.id }
        change(onSaved = { settings, upcoming ->
            val ring = upcoming.rings[idIn(settings)]
            if (tell && ring != null) show(Message(R.string.rings_tomorrow, ringsAt = ring.trigger))
        }, afterSave = { settings ->
            val id = idIn(settings)
            scheduler.onAlarmChanged(id)
            if (settings.alarms.none { it.id == id && it.enabled }) RingService.remove(getApplication(), id)
        }) { settings ->
            val current = if (alarm.id == 0) alarm.copy(id = freeId(settings)) else settings.keepingSkip(alarm)
            val saved = prepare(current)
            require(saved.isValid)
            settings.copy(alarms = (settings.alarms.filter { it.id != saved.id } + saved).sortedBy { it.id })
        }
    }

    /** Always above every id in use, so the newest alarm has the highest id. */
    private fun freeId(settings: AppSettings): Int = (settings.alarms.maxOfOrNull { it.id } ?: 0) + 1

    fun deleteAlarm(id: Int) {
        var deleted: Alarm? = null
        change(onSaved = { _, _ -> show(Message(R.string.alarm_deleted, deleted = deleted)) }, afterSave = {
            scheduler.onAlarmChanged(id)
            RingService.remove(getApplication(), id)
        }) { settings ->
            deleted = settings.alarms.firstOrNull { it.id == id }
            settings.copy(alarms = settings.alarms.filter { it.id != id })
        }
    }

    /** Undo after Delete. */
    fun restore(alarm: Alarm) {
        if (state.value.settings.alarms.size >= Alarm.MAX_ALARMS) {
            show(R.string.too_many_alarms)
            return
        }
        var id = alarm.id
        change(afterSave = { scheduler.onAlarmChanged(id) }) { settings ->
            // A new alarm can have taken its number in the meantime.
            if (settings.alarms.any { it.id == id }) id = freeId(settings)
            settings.copy(alarms = (settings.alarms + alarm.copy(id = id)).sortedBy { it.id })
        }
    }

    fun setFallbackTime(time: LocalTime) = change { it.copy(fallbackTime = time) }

    fun setEveningCheck(on: Boolean) = change { it.copy(eveningCheck = on) }

    fun setLoud(on: Boolean) = change { it.copy(loud = on) }

    fun setEarlyNotice(on: Boolean) = change { it.copy(earlyNotice = on) }

    fun setLook(choice: LookChoice) {
        viewModelScope.launch {
            writes.withLock {
                val saved = withContext(Dispatchers.IO) { runCatching { looks.save(choice) }.isSuccess }
                if (saved) mutableState.update { it.copy(look = choice) } else show(R.string.save_failed)
            }
            withContext(Dispatchers.IO) { SunWidget.refresh(getApplication()) }
        }
    }

    /** Null ends the pause at once. */
    fun setPause(pause: Pause?) = change { it.copy(pause = pause) }

    /** Leaves out one ring, or brings it back with null. */
    fun setSkip(id: Int, date: LocalDate?) = change { it.withSkip(id, date) }

    fun confirmAwake() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { scheduler.waitingForAnswer()?.let(scheduler::confirmAwake) }
            readUpcoming()
        }
    }

    fun noticeSeen(notice: PhoneNotice) {
        mutableState.update { it.copy(phoneNotices = it.phoneNotices - notice) }
        viewModelScope.launch(Dispatchers.IO) { phone.seen(notice) }
    }

    /** A ring, a snooze or a new time zone can change the plan while the app is open. */
    fun onPlanMayHaveChanged() = viewModelScope.launch { readUpcoming() }

    private suspend fun readUpcoming() = writes.withLock {
        val upcoming = withContext(Dispatchers.IO) { scheduler.upcoming() }
        mutableState.update { it.copy(upcoming = upcoming) }
    }

    fun finishSetup() = change(afterSave = { scheduler.onAlarmChanged(1) }) { settings ->
        settings.copy(setupDone = true, alarms = settings.alarms.ifEmpty { listOf(Alarm(id = 1)) })
    }

    /** Returns false when the coordinates are not valid. */
    fun setPlace(latitude: Double, longitude: Double, name: String?, source: Place.Source): Boolean {
        val now = Instant.now()
        val offset = ZoneId.systemDefault().rules.getStandardOffset(now).totalSeconds
        val place = Place.create(latitude, longitude, name, source, now, offset) ?: return false
        change { it.copy(place = place) }
        return true
    }

    fun locate() = locate(quiet = false)

    private fun locate(quiet: Boolean) {
        if (mutableState.value.locating) return
        mutableState.update { it.copy(locating = true) }
        search = viewModelScope.launch {
            val result = runCatching { finder.find() }.getOrDefault(LocationResult.TimedOut)
            // Cancelled by "Delete all my data": a position that arrives now must not be saved.
            ensureActive()
            mutableState.update { it.copy(locating = false) }
            if (quiet && !state.value.settings.setupDone) return@launch
            val hasPlace = state.value.settings.place != null
            val message = when (result) {
                is LocationResult.Found -> {
                    setPlace(result.latitude, result.longitude, null, Place.Source.DEVICE)
                    R.string.location_updated
                }
                LocationResult.NoPermission -> if (hasPlace) R.string.location_denied_kept else R.string.location_denied
                LocationResult.TurnedOff -> if (hasPlace) R.string.location_off_kept else R.string.location_off
                LocationResult.TimedOut -> if (hasPlace) R.string.location_timeout_kept else R.string.location_timeout
            }
            if (!quiet) show(message)
        }
    }

    fun testAlarm() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                scheduler.scheduleTest(10_000, state.value.settings.alarms.firstOrNull() ?: Alarm(id = 1))
            }
            show(R.string.test_scheduled)
        }
    }

    fun reschedule() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { scheduler.rescheduleAll() }
            readUpcoming()
            mutableState.update { it.copy(scheduleVersion = it.scheduleVersion + 1) }
        }
    }

    fun deleteAllData() {
        viewModelScope.launch { deleteAll() }
    }

    private suspend fun deleteAll() {
        search?.cancel()
        mutableDraft.value = null
        writes.withLock {
            RingService.dismiss(getApplication())
            withContext(Dispatchers.IO) {
                scheduler.cancelEverything()
                Notifications.cancelAll(getApplication())
            }
            mutableState.value = UiState(loaded = true)
        }
    }

    fun show(message: Int): Unit = show(Message(message))

    private fun show(message: Message): Unit = mutableState.update { it.copy(message = message) }

    fun messageShown() = mutableState.update { it.copy(message = null) }

    private fun change(
        afterSave: (AppSettings) -> Unit = { scheduler.rescheduleAll() },
        onSaved: (AppSettings, Upcoming) -> Unit = { _, _ -> },
        edit: (AppSettings) -> AppSettings,
    ) {
        viewModelScope.launch {
            writes.withLock {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        // From the file, because a button on a notification may have changed it.
                        store.edit(ifMissing = state.value.settings, change = edit)?.let {
                            afterSave(it)
                            it to scheduler.upcoming()
                        }
                    }.getOrNull()
                }
                if (saved != null) {
                    mutableState.update { it.copy(settings = saved.first, upcoming = saved.second) }
                    onSaved(saved.first, saved.second)
                } else {
                    show(R.string.save_failed)
                }
            }
        }
    }
}
