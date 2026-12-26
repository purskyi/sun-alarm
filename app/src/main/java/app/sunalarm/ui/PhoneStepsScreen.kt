package app.sunalarm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.sunalarm.R
import app.sunalarm.health.PhoneMaker

/** The battery settings of one phone maker. Another maker can be picked, because the phone may report a wrong one. */
@Composable
fun PhoneStepsScreen(own: PhoneMaker, onMessage: (Int) -> Unit, onTest: () -> Unit, onBack: () -> Unit) {
    var maker by rememberSaveable { mutableStateOf(own) }
    // Another maker starts at the top again. Its button is at the bottom, so the new steps would be out of sight.
    key(maker) {
        Steps(maker, own, { maker = it }, onMessage, onTest, onBack)
    }
}

@Composable
private fun Steps(
    maker: PhoneMaker,
    own: PhoneMaker,
    onPick: (PhoneMaker) -> Unit,
    onMessage: (Int) -> Unit,
    onTest: () -> Unit,
    onBack: () -> Unit,
) {
    Sheet(stringResource(R.string.phone_steps), onBack) {
        Text(
            stringResource(R.string.phone_steps_intro), Modifier.padding(horizontal = Look.Margin).padding(bottom = 24.dp),
            Look.SoftInk, style = MaterialTheme.typography.bodyMedium,
        )
        Section(stringResource(maker.label)) { PhoneSteps(maker, own, onMessage) }
        Section(null) {
            Text(
                stringResource(R.string.phone_steps_last), Modifier.padding(vertical = 12.dp), Look.SoftInk,
                style = MaterialTheme.typography.bodyMedium,
            )
            MainButton(stringResource(R.string.test_alarm), onTest)
        }
        Section(stringResource(R.string.phone_other)) {
            Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PhoneMaker.entries.filter { it != maker }.forEach {
                    SideButton(stringResource(it.label), { onPick(it) }, Modifier.fillMaxWidth().testTag("maker_${it.name}"))
                }
            }
        }
    }
}

/** Numbered steps, then the settings screens that can be opened from here. */
@Composable
fun PhoneSteps(maker: PhoneMaker, own: PhoneMaker, onMessage: (Int) -> Unit) = Column {
    val context = LocalContext.current
    stringArrayResource(maker.steps).forEachIndexed { index, step ->
        val spoken = stringResource(R.string.step_spoken, index + 1, step)
        if (index > 0) Rule()
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).clearAndSetSemantics { contentDescription = spoken }) {
            Text("${index + 1}", Modifier.widthIn(min = 32.dp).padding(end = 8.dp), style = MaterialTheme.typography.titleMedium)
            Text(step, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        }
    }
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val appInfo = PhoneMaker.appInfo(context.packageName)
        // The screens of another maker cannot exist on this phone.
        val screens = if (maker == own) maker.screens(context.packageName) else emptyList()
        screens.forEach { screen ->
            SideButton(
                stringResource(screen.label),
                { if (!openSafely(context, screen.intent) && !openSafely(context, appInfo)) onMessage(R.string.no_screen) },
                Modifier.fillMaxWidth(),
            )
        }
        SideButton(
            stringResource(R.string.open_app_info), { if (!openSafely(context, appInfo)) onMessage(R.string.no_screen) },
            Modifier.fillMaxWidth(),
        )
    }
}
