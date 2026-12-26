package app.sunalarm.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.sunalarm.R
import app.sunalarm.domain.Place
import app.sunalarm.location.Cities
import app.sunalarm.location.City
import java.util.Locale

private enum class Way { NONE, CITY, COORDINATES }

/** The three ways to set a place. [onPlace] returns false when the coordinates are not valid. */
@Composable
fun PlacePicker(
    place: Place?,
    locating: Boolean,
    onLocate: () -> Unit,
    onPlace: (Double, Double, String?, Place.Source) -> Boolean,
) {
    var way by rememberSaveable { mutableStateOf(Way.NONE) }
    // Whatever the answer is, onLocate handles it and explains what to do next.
    val ask = rememberLauncherForActivityResult(RequestPermission()) { onLocate() }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (place != null) Text(placeText(place), Modifier.testTag("place"))
        MainButton(
            stringResource(
                when {
                    locating -> R.string.locating
                    place == null -> R.string.use_location
                    else -> R.string.update_location
                },
            ),
            { ask.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }, Modifier.fillMaxWidth(), enabled = !locating,
        )
        SideButton(stringResource(R.string.choose_city), { way = Way.CITY }, Modifier.fillMaxWidth())
        if (way == Way.CITY) {
            CitySearch({ way = Way.NONE }) {
                onPlace(it.latitude, it.longitude, it.label, Place.Source.CITY)
                way = Way.NONE
            }
        }
        SideButton(
            stringResource(R.string.enter_coordinates),
            { way = if (way == Way.COORDINATES) Way.NONE else Way.COORDINATES }, Modifier.fillMaxWidth(),
        )
        if (way == Way.COORDINATES) {
            Coordinates { latitude, longitude ->
                onPlace(latitude, longitude, null, Place.Source.MANUAL).also { if (it) way = Way.NONE }
            }
        }
    }
}

/** Has the whole screen, so that the results stay visible above the keyboard. */
@Composable
fun CitySearch(onClose: () -> Unit, onCity: (City) -> Unit) = Dialog(
    onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
) {
    var query by rememberSaveable { mutableStateOf("") }
    val cities = remember(query) { Cities.search(query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    DialogStatusIcons(white = Look.dark)
    Box(Modifier.fillMaxSize().background(Look.Paper).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            WordButton(stringResource(R.string.back), onClose, Look.Ink)
            Column(Modifier.padding(horizontal = Look.Margin)) {
                OutlinedTextField(
                    query, { query = it.take(60) }, Modifier.fillMaxWidth().focusRequester(focus).testTag("city_search"),
                    label = { Text(stringResource(R.string.search_city)) }, singleLine = true,
                )
                if (cities.isEmpty()) Text(stringResource(R.string.no_city_found), Modifier.padding(top = 16.dp))
                LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    items(cities, key = { it.label }) { city ->
                        Text(
                            city.label,
                            Modifier.fillMaxWidth().clickable { onCity(city) }.heightIn(min = 52.dp).wrapContentHeight(Alignment.CenterVertically),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Rule()
                    }
                }
            }
        }
    }
}

/** A dialog has its own window, which would otherwise show white icons on white. */
@Composable
private fun DialogStatusIcons(white: Boolean) {
    val view = LocalView.current
    LaunchedEffect(view, white) {
        (view.parent as? DialogWindowProvider)?.window?.let {
            WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = !white
        }
    }
}

@Composable
private fun Coordinates(onSave: (Double, Double) -> Boolean) {
    var latitude by rememberSaveable { mutableStateOf("") }
    var longitude by rememberSaveable { mutableStateOf("") }
    var wrong by rememberSaveable { mutableStateOf(false) }
    val keyboard = KeyboardOptions(keyboardType = KeyboardType.Text)
    OutlinedTextField(
        latitude, { latitude = it.take(12); wrong = false }, Modifier.fillMaxWidth().testTag("latitude"),
        label = { Text(stringResource(R.string.latitude)) }, singleLine = true, isError = wrong, keyboardOptions = keyboard,
    )
    OutlinedTextField(
        longitude, { longitude = it.take(12); wrong = false }, Modifier.fillMaxWidth().testTag("longitude"),
        label = { Text(stringResource(R.string.longitude)) }, singleLine = true, isError = wrong, keyboardOptions = keyboard,
    )
    if (wrong) Text(stringResource(R.string.coordinates_invalid), color = Look.Bad)
    MainButton(
        stringResource(R.string.save),
        {
            val lat = parseCoordinate(latitude)
            val lon = parseCoordinate(longitude)
            wrong = lat == null || lon == null || !onSave(lat, lon)
        },
        Modifier.fillMaxWidth(),
    )
}

/** Accepts a decimal comma and a typographic minus sign. */
fun parseCoordinate(text: String): Double? =
    text.trim().replace(',', '.').replace('−', '-').takeIf { Regex("-?\\d{1,3}(\\.\\d{1,9})?").matches(it) }?.toDoubleOrNull()

@Composable
fun placeText(place: Place): String {
    val latitude = String.format(Locale.ROOT, "%.2f", place.latitude)
    val longitude = String.format(Locale.ROOT, "%.2f", place.longitude)
    return when {
        place.name != null -> stringResource(R.string.place_named, place.name, latitude, longitude)
        place.source == Place.Source.DEVICE -> stringResource(R.string.place_approximate, latitude, longitude)
        else -> stringResource(R.string.place_manual, latitude, longitude)
    }
}
