package app.sunalarm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.alarm.Notifications
import app.sunalarm.alarm.RingService
import app.sunalarm.data.AppSettings
import app.sunalarm.data.SettingsStore
import app.sunalarm.data.valueOrNull
import app.sunalarm.domain.Alarm
import app.sunalarm.domain.Place
import app.sunalarm.location.LocationFinder
import app.sunalarm.location.LocationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

data class UiState(
    val loaded: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val locating: Boolean = false,
    /** A string resource shown once to the user. */
    val message: Int? = null,
    /** Goes up whenever system alarms were set again. */
    val scheduleVersion: Int = 0,
    /** The alarm that rings again unless the person says that they are awake. */
    val waitingForAnswer: Int? = null,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SettingsStore(application)
    private val scheduler = AlarmScheduler(application)
    private val finder = LocationFinder(application)
    private val writes = Mutex()
    private var search: Job? = null
    private val mutableState = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = mutableState.asStateFlow()

    /** The alarm on the edit screen. Kept here so that it survives rotation. */
    private val mutableDraft = MutableStateFlow<Alarm?>(null)
    val draft: StateFlow<Alarm?> = mutableDraft.asStateFlow()

    fun setDraft(alarm: Alarm) {
        mutableDraft.value = alarm
    }

    /** Called whenever the app comes to the front. Also repairs the schedule if anything was lost. */
    fun onOpen() = viewModelScope.launch {
        val settings = writes.withLock {
            withContext(Dispatchers.IO) {
                val value = store.load().valueOrNull() ?: AppSettings()
                scheduler.rescheduleAll()
                val waiting = scheduler.waitingForAnswer()
                mutableState.update {
                    it.copy(loaded = true, settings = value, scheduleVersion = it.scheduleVersion + 1, waitingForAnswer = waiting)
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
        change(afterSave = { settings ->
            val id = if (alarm.id == 0) settings.alarms.maxOf { it.id } else alarm.id
            scheduler.onAlarmChanged(id)
            if (!alarm.enabled) RingService.remove(getApplication(), id)
        }) { settings ->
            val saved = if (alarm.id == 0) alarm.copy(id = freeId(settings)) else alarm
            require(saved.isValid)
            settings.copy(alarms = (settings.alarms.filter { it.id != saved.id } + saved).sortedBy { it.id })
        }
    }

    /** Always above every id in use, so the newest alarm has the highest id. */
    private fun freeId(settings: AppSettings): Int = (settings.alarms.maxOfOrNull { it.id } ?: 0) + 1

    fun deleteAlarm(id: Int) = change(afterSave = {
        scheduler.onAlarmChanged(id)
        RingService.remove(getApplication(), id)
    }) { settings -> settings.copy(alarms = settings.alarms.filter { it.id != id }) }

    fun setFallbackTime(time: LocalTime) = change { it.copy(fallbackTime = time) }

    fun setEveningCheck(on: Boolean) = change { it.copy(eveningCheck = on) }

    fun setLoud(on: Boolean) = change { it.copy(loud = on) }

    fun confirmAwake() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { scheduler.waitingForAnswer()?.let(scheduler::confirmAwake) }
            mutableState.update { it.copy(waitingForAnswer = null) }
        }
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

    fun show(message: Int): Unit = mutableState.update { it.copy(message = message) }

    fun messageShown() = mutableState.update { it.copy(message = null) }

    private fun change(
        afterSave: (AppSettings) -> Unit = { scheduler.rescheduleAll() },
        edit: (AppSettings) -> AppSettings,
    ) {
        viewModelScope.launch {
            writes.withLock {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        edit(state.value.settings).also {
                            store.save(it)
                            afterSave(it)
                        }
                    }.getOrNull()
                }
                if (saved != null) mutableState.update { it.copy(settings = saved) } else show(R.string.save_failed)
            }
        }
    }
}
