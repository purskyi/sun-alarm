package app.sunalarm.clock

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.sunalarm.domain.Countdown
import app.sunalarm.domain.Stopwatch
import app.sunalarm.location.City
import app.sunalarm.ui.SpecialDayStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** World clocks, timer and stopwatch. Separate from the model of the alarms, so neither can hold up the other. */
class ClockModel(application: Application) : AndroidViewModel(application) {
    private val timer = TimerControl(application)
    private val store = ClockStore(application)

    /** One at a time, so that quick taps keep their order. */
    private val background = Dispatchers.IO.limitedParallelism(1)

    val countdown: StateFlow<Countdown?> = TimerControl.state
    val lastTyped: Long get() = timer.lastTyped

    private val mutableStopwatch = MutableStateFlow(store.loadStopwatch())
    val stopwatch: StateFlow<Stopwatch> = mutableStopwatch.asStateFlow()

    private val mutableCities = MutableStateFlow(store.loadCities())
    val cities: StateFlow<List<City>> = mutableCities.asStateFlow()

    fun onOpen() = onTimer { refresh() }

    fun startTimer(ms: Long) = onTimer { start(ms) }

    fun pauseTimer() = onTimer { pause() }

    fun resumeTimer() = onTimer { resume() }

    fun addMinute() = onTimer { plusMinute() }

    fun stopTimer() = onTimer { stop() }

    private fun onTimer(action: TimerControl.() -> Unit) {
        viewModelScope.launch(background) { runCatching { timer.action() } }
    }

    fun toggleStopwatch() = changeStopwatch { momentNow(getApplication()).let { now -> if (it.isRunning) it.stop(now) else it.start(now) } }

    fun lap() = changeStopwatch { it.lap(momentNow(getApplication())) }

    fun resetStopwatch() = changeStopwatch { Stopwatch() }

    private fun changeStopwatch(change: (Stopwatch) -> Stopwatch) {
        mutableStopwatch.value = change(mutableStopwatch.value)
        store.saveStopwatch(mutableStopwatch.value)
    }

    /** False when the list is full. */
    fun addCity(city: City): Boolean {
        if (city in cities.value) return true
        if (cities.value.size >= ClockStore.MAX_CITIES) return false
        setCities(cities.value + city)
        return true
    }

    fun removeCity(city: City) = setCities(cities.value - city)

    private fun setCities(cities: List<City>) {
        mutableCities.value = cities
        store.saveCities(cities)
    }

    /** Part of "Delete all my data". */
    fun deleteEverything() {
        mutableStopwatch.value = Stopwatch()
        mutableCities.value = emptyList()
        onTimer { deleteEverything() }
        viewModelScope.launch(background) {
            store.delete()
            listOf(SpecialDayStore.APP, SpecialDayStore.RINGING).forEach { SpecialDayStore(getApplication(), it).delete() }
        }
    }
}
