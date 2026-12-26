package app.sunalarm.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.sunalarm.R
import java.time.Instant
import java.time.LocalTime
import kotlinx.coroutines.delay

/** The current time, checked twice a second and passed on once a minute while the screen is visible. */
@Composable
fun currentTime(): State<Instant> {
    val now = remember { mutableStateOf(Instant.now()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val fresh = Instant.now()
                if (fresh.epochSecond / 60 != now.value.epochSecond / 60) now.value = fresh
                delay(500)
            }
        }
    }
    return now
}

@Composable
fun Rule() = HorizontalDivider(color = Look.Ink, thickness = 1.dp)

/** A plain screen with a back button, a large title at the left and scrolling content. */
@Composable
fun Sheet(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    NavigationIcons(white = Look.dark)
    Box(Modifier.fillMaxSize().background(Look.Paper).windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())) {
            WordButton(stringResource(R.string.back), onBack, Look.Ink)
            Text(
                // The full width, because Arabic and Hindi need a little more than Android measures for these tight letters.
                title, Modifier.fillMaxWidth().padding(horizontal = Look.Margin).padding(top = 16.dp, bottom = 24.dp).semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
            )
            content()
        }
    }
}

/** A plain word that works as a button, in line with the left margin. */
@Composable
fun WordButton(text: String, onClick: () -> Unit, color: Color, modifier: Modifier = Modifier) = Box(
    modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = Look.Margin),
    contentAlignment = Alignment.CenterStart,
) { Text(text, color = color, style = MaterialTheme.typography.labelLarge) }

/** An underlined word at the right end of a line, inside the margins. */
@Composable
fun InlineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) = Box(
    modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(start = 12.dp),
    contentAlignment = Alignment.CenterEnd,
) { Text(text, style = MaterialTheme.typography.titleSmall, textDecoration = TextDecoration.Underline) }

/** A thin rule, a bold label and content below. */
@Composable
fun Section(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(horizontal = Look.Margin)) {
        Rule()
        if (title != null) {
            Text(
                title, Modifier.padding(top = 12.dp, bottom = 6.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
        }
        content()
        Spacer(Modifier.padding(bottom = 24.dp))
    }
}

/** The one strong action of a screen, in the color of the sun. */
@Composable
fun MainButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: SunColors = SunColors.at(0f, Look.dark),
) = Box(
    modifier.fillMaxWidth().background(if (enabled) colors.sun else Look.Quiet)
        .clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(horizontal = Look.Margin, vertical = 12.dp),
    contentAlignment = Alignment.CenterStart,
) { Text(text, color = if (enabled) colors.onSun else Look.SoftInk, style = MaterialTheme.typography.titleLarge) }

/** The strong action fixed to the bottom edge. Its color also fills the area of the navigation bar. */
@Composable
fun BottomButton(text: String, onClick: () -> Unit, colors: SunColors, enabled: Boolean = true) {
    NavigationIcons(white = if (enabled) colors.onSun == Look.White else Look.dark)
    Box(
        Modifier.fillMaxWidth().background(if (enabled) colors.sun else Look.Quiet)
            .clickable(enabled, role = Role.Button, onClick = onClick)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End))
            .heightIn(min = 72.dp).padding(horizontal = Look.Margin, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(text, color = if (enabled) colors.onSun else Look.SoftInk, style = MaterialTheme.typography.titleLarge) }
}

@Composable
fun SideButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) = Box(
    modifier.border(1.dp, Look.Ink).clickable(enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
    contentAlignment = Alignment.CenterStart,
) { Text(text, style = MaterialTheme.typography.titleSmall) }

/** A flat switch. The knob also moves, so its state never depends on color alone. */
@Composable
fun SunSwitch(on: Boolean, onChange: (Boolean) -> Unit, label: String, colors: SunColors = SunColors.at(0f, Look.dark)) = Box(
    Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange).semantics { contentDescription = label }
        .size(56.dp, 48.dp),
    contentAlignment = Alignment.CenterStart,
) {
    Box(
        Modifier.size(56.dp, 30.dp).background(if (on) colors.sun else Look.Paper, CircleShape).border(2.dp, Look.Ink, CircleShape),
        contentAlignment = Alignment.CenterStart,
    ) { Box(Modifier.offset(x = if (on) 28.dp else 2.dp).size(26.dp).background(if (on) colors.onSun else Look.Ink, CircleShape)) }
}

/** A round choice, such as one weekday. In the color of the text when chosen. */
@Composable
fun Pill(text: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, spoken: String = text) = Box(
    modifier.background(if (on) Look.Ink else Look.Quiet, RoundedCornerShape(24.dp))
        .toggleable(on, role = Role.Checkbox, onValueChange = { onClick() })
        .semantics { contentDescription = spoken }.heightIn(min = 48.dp),
    contentAlignment = Alignment.Center,
) {
    // Two lines only happen with large text.
    Text(text, color = if (on) Look.Paper else Look.Ink, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, maxLines = 2)
}

/** One line of a form: a label at the left and its value or control at the right. */
@Composable
fun FormRow(label: String, modifier: Modifier = Modifier, control: @Composable () -> Unit) = Column {
    Rule()
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleSmall)
        control()
    }
}

/** One line that shows what is chosen. A tap opens the controls below it, and another tap closes them. */
@Composable
fun FoldRow(label: String, value: String, open: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column {
    Rule()
    val change = stringResource(R.string.change_time, label)
    val row = modifier.fillMaxWidth().clickable(onClickLabel = change, role = Role.Button, onClick = onOpen).semantics {
        val toggle = { onOpen(); true }
        if (open) collapse(action = toggle) else expand(action = toggle)
    }.heightIn(min = 52.dp).padding(vertical = 8.dp)
    // Large text gets the full width, one part below the other.
    if (LocalDensity.current.fontScale > 1.3f) {
        Column(row) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(value, color = Look.SoftInk)
        }
    } else {
        Row(row, verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.padding(end = 12.dp), style = MaterialTheme.typography.titleSmall)
            Text(value, Modifier.weight(1f), textAlign = TextAlign.End)
        }
    }
    if (open) Column(Modifier.padding(bottom = 14.dp), content = content)
}

/** A switch with a line below it that says what it does. */
@Composable
fun SwitchRow(label: String, why: String, on: Boolean, onChange: (Boolean) -> Unit, colors: SunColors = SunColors.at(0f, Look.dark)) = Column {
    FormRow(label) { SunSwitch(on, onChange, label, colors) }
    Text(why, Modifier.padding(bottom = 14.dp), Look.SoftInk, style = MaterialTheme.typography.bodySmall)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(initial: LocalTime, onDone: (LocalTime) -> Unit, onCancel: () -> Unit) {
    val state = rememberTimePickerState(initial.hour, initial.minute, DateFormat.is24HourFormat(LocalContext.current))
    AlertDialog(
        onDismissRequest = onCancel,
        confirmButton = {
            TextButton({ onDone(LocalTime.of(state.hour, state.minute)) }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onCancel) { Text(stringResource(R.string.cancel)) } },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { TimeInput(state) } },
    )
}

/** Opens a system settings screen. Returns false when this phone does not have it. */
fun openSafely(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

/** Keeps the status bar icons readable on the current sky. They are set again when [screen] changes.
 * [navigationToo] is for screens where the sky reaches the bottom. */
@Composable
fun StatusIcons(white: Boolean, screen: Any = Unit, navigationToo: Boolean = false) {
    val view = LocalView.current
    val window = LocalActivity.current?.window ?: return
    LaunchedEffect(white, screen) {
        val bars = WindowCompat.getInsetsController(window, view)
        bars.isAppearanceLightStatusBars = !white
    }
    if (navigationToo) NavigationIcons(white)
}

/** The same for the navigation bar. [BottomButton] and [Sheet] do this themselves. */
@Composable
fun NavigationIcons(white: Boolean) {
    val view = LocalView.current
    val window = LocalActivity.current?.window ?: return
    LaunchedEffect(white) { WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !white }
}
