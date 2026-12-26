package app.sunalarm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.sunalarm.R
import app.sunalarm.data.AppSettings
import app.sunalarm.data.LookChoice
import app.sunalarm.domain.Place
import java.time.LocalTime

@Composable
fun SettingsScreen(
    settings: AppSettings,
    locating: Boolean,
    onLocate: () -> Unit,
    onPlace: (Double, Double, String?, Place.Source) -> Boolean,
    onFallback: (LocalTime) -> Unit,
    onEvening: (Boolean) -> Unit,
    onLoud: (Boolean) -> Unit,
    onEarlyNotice: (Boolean) -> Unit,
    onHealth: () -> Unit,
    onPolicy: () -> Unit,
    onDeleteAll: () -> Unit,
    onBack: () -> Unit,
    /** Opens at the location, ready to change it. */
    openPlace: Boolean = false,
    look: LookChoice = LookChoice.SYSTEM,
    onLook: (LookChoice) -> Unit = { },
) {
    var askingTime by rememberSaveable { mutableStateOf(false) }
    var changingPlace by rememberSaveable { mutableStateOf(openPlace) }
    val placeInView = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) {
        if (openPlace) placeInView.bringIntoView()
    }
    var askingDelete by rememberSaveable { mutableStateOf(false) }

    Sheet(stringResource(R.string.settings), onBack) {
        Section(stringResource(R.string.health_check)) {
            Text(stringResource(R.string.health_why), color = Look.SoftInk)
            MainButton(stringResource(R.string.check), onHealth, Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        Section(stringResource(R.string.extra_safety)) {
            SwitchRow(
                stringResource(R.string.evening_check), stringResource(R.string.evening_check_why), settings.eveningCheck, onEvening,
            )
            SwitchRow(stringResource(R.string.loud), stringResource(R.string.loud_why), settings.loud, onLoud)
            SwitchRow(stringResource(R.string.early_notice), stringResource(R.string.early_notice_why), settings.earlyNotice, onEarlyNotice)
        }
        Section(stringResource(R.string.dark_mode)) {
            Text(stringResource(R.string.dark_mode_why), Modifier.padding(bottom = 12.dp), Look.SoftInk)
            LookPills(look, onLook)
        }
        Section(stringResource(R.string.location), Modifier.bringIntoViewRequester(placeInView)) {
            val place = settings.place
            if (place != null && !changingPlace) {
                Text(place.name ?: placeText(place), Modifier.testTag("place"))
                SideButton(stringResource(R.string.change), { changingPlace = true }, Modifier.fillMaxWidth().padding(top = 8.dp).testTag("change_place"))
                return@Section
            }
            Text(stringResource(R.string.location_why), Modifier.padding(bottom = 8.dp), Look.SoftInk, style = MaterialTheme.typography.bodyMedium)
            PlacePicker(place, locating, onLocate) { latitude, longitude, name, source ->
                onPlace(latitude, longitude, name, source).also { if (it) changingPlace = false }
            }
        }
        Section(stringResource(R.string.fallback_time)) {
            Text(stringResource(R.string.fallback_why), color = Look.SoftInk)
            SideButton(
                formatTime(LocalContext.current, settings.fallbackTime), { askingTime = true },
                Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
        Section(stringResource(R.string.privacy)) {
            Text(stringResource(R.string.privacy_text), color = Look.SoftInk)
            SideButton(stringResource(R.string.privacy_policy), onPolicy, Modifier.fillMaxWidth().padding(top = 8.dp))
            SideButton(stringResource(R.string.delete_data), { askingDelete = true }, Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        Section(stringResource(R.string.credits)) {
            Text(stringResource(R.string.music_credit), Modifier.testTag("music_credit"), Look.SoftInk)
            Text(stringResource(R.string.music_changes), Modifier.padding(top = 8.dp), Look.SoftInk)
        }
    }

    if (askingTime) {
        TimeDialog(settings.fallbackTime, { askingTime = false; onFallback(it) }, { askingTime = false })
    }
    if (askingDelete) {
        AlertDialog(
            onDismissRequest = { askingDelete = false },
            title = { Text(stringResource(R.string.delete_data)) },
            text = { Text(stringResource(R.string.delete_data_question)) },
            confirmButton = {
                TextButton({ askingDelete = false; onDeleteAll() }) { Text(stringResource(R.string.delete), color = Look.Bad) }
            },
            dismissButton = { TextButton({ askingDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun LookPills(look: LookChoice, onLook: (LookChoice) -> Unit) {
    val pill: @Composable (LookChoice, Modifier) -> Unit = { choice, modifier ->
        val name = when (choice) {
            LookChoice.SYSTEM -> R.string.look_system
            LookChoice.LIGHT -> R.string.look_light
            LookChoice.DARK -> R.string.look_dark
        }
        Pill(stringResource(name), choice == look, { onLook(choice) }, modifier.testTag("look_${choice.name}"))
    }
    // Large text gets the full width, one below the other.
    if (LocalDensity.current.fontScale > 1.3f) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { LookChoice.entries.forEach { pill(it, Modifier.fillMaxWidth()) } }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { LookChoice.entries.forEach { pill(it, Modifier.weight(1f)) } }
    }
}
