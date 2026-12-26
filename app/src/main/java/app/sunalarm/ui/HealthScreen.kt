package app.sunalarm.ui

import android.Manifest
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.sunalarm.R
import app.sunalarm.alarm.AlarmVolume
import app.sunalarm.health.Fix
import app.sunalarm.health.HealthItem

@Composable
fun HealthScreen(
    items: List<HealthItem>,
    onRefresh: () -> Unit,
    onReschedule: () -> Unit,
    onChoosePlace: () -> Unit,
    onMessage: (Int) -> Unit,
    onPhoneSteps: () -> Unit,
    onTest: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val askNotifications = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        // After two refusals Android stops asking, so the settings screen is the only way left.
        if (!granted) {
            openSafely(
                context,
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        }
        onRefresh()
    }
    val fix = { item: HealthItem ->
        when (val action = item.fix) {
            is Fix.Open -> if (!openSafely(context, action.intent)) onMessage(R.string.no_screen)
            Fix.AskNotifications -> askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            Fix.RaiseVolume -> {
                val audio = context.getSystemService(AudioManager::class.java)
                runCatching {
                    audio.setStreamVolume(AudioManager.STREAM_ALARM, AlarmVolume.goodLevel(audio), AudioManager.FLAG_SHOW_UI)
                }
            }
            Fix.ChoosePlace -> onChoosePlace()
            Fix.Reschedule -> onReschedule()
            Fix.PhoneSteps -> onPhoneSteps()
            null -> Unit
        }
        onRefresh()
    }

    Sheet(stringResource(R.string.health_check), onBack) {
        val problems = items.count { !it.ok }
        Text(
            if (problems == 0) stringResource(R.string.health_all_fine) else pluralStringResource(R.plurals.health_to_fix, problems, problems),
            Modifier.padding(horizontal = Look.Margin).testTag("health_summary"), if (problems == 0) Look.Good else Look.Bad,
            style = MaterialTheme.typography.titleLarge,
        )
        MainButton(stringResource(R.string.test_alarm), onTest, Modifier.padding(horizontal = Look.Margin, vertical = 16.dp))
        // What needs attention comes first.
        items.sortedBy { it.ok }.forEach { item -> HealthRow(item) { fix(item) } }
        Section(null, Modifier.padding(top = 4.dp)) {
            Text(stringResource(R.string.phone_steps_why), Modifier.padding(vertical = 12.dp), Look.SoftInk, style = MaterialTheme.typography.bodyMedium)
            SideButton(stringResource(R.string.phone_steps_open), onPhoneSteps, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun HealthRow(item: HealthItem, onFix: () -> Unit) {
    val title = stringResource(item.title)
    Column(Modifier.padding(horizontal = Look.Margin)) { Rule() }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Look.Margin, vertical = 12.dp).testTag("health_${item.title}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp).semantics(mergeDescendants = true) { }) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            // The word is always shown, so the status never depends on color alone.
            Text(
                stringResource(if (item.ok) R.string.status_ok else R.string.status_problem),
                color = if (item.ok) Look.Good else Look.Bad, style = MaterialTheme.typography.labelMedium,
            )
            Text(item.detail, color = Look.SoftInk, style = MaterialTheme.typography.bodyMedium)
        }
        if (!item.ok && item.fix != null) {
            val label = stringResource(R.string.fix) + " " + title
            SideButton(stringResource(R.string.fix), onFix, Modifier.semantics { contentDescription = label })
        }
    }
}
