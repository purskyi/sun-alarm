package app.sunalarm.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.sunalarm.R
import app.sunalarm.data.AppSettings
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
    onHealth: () -> Unit,
    onPolicy: () -> Unit,
    onDeleteAll: () -> Unit,
    onBack: () -> Unit,
) {
    var askingTime by rememberSaveable { mutableStateOf(false) }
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
        }
        Section(stringResource(R.string.location)) {
            Text(stringResource(R.string.location_why), Modifier.padding(bottom = 8.dp), Look.SoftInk, style = MaterialTheme.typography.bodyMedium)
            PlacePicker(settings.place, locating, onLocate, onPlace)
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
