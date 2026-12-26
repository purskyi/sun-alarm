package app.sunalarm.ui

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.sunalarm.R
import app.sunalarm.domain.Place
import app.sunalarm.domain.Solstice
import app.sunalarm.domain.SolsticeCalculator
import app.sunalarm.domain.SolsticeDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/**
 * Remembers on which day the animation has played by itself, so that it does so once. Each process has its own [name].
 * In device-protected storage, because an alarm can ring before the first unlock. A failure here never stops a screen.
 */
class SpecialDayStore(context: Context, name: String) {
    private val file by lazy { context.createDeviceProtectedStorageContext().getSharedPreferences(name, Context.MODE_PRIVATE) }

    /** True once for every day. */
    fun firstTime(day: LocalDate): Boolean = runCatching {
        if (file.getLong("day", Long.MIN_VALUE) == day.toEpochDay()) return false
        file.edit().putLong("day", day.toEpochDay()).apply()
        true
    }.getOrDefault(false)

    fun delete() {
        runCatching { file.edit().clear().apply() }
    }

    companion object {
        const val APP = "special_day"
        const val RINGING = "special_day_ringing"
    }
}

/** The special day that should play now by itself, or null. A screen reader is not interrupted by it. */
suspend fun specialDayToPlay(context: Context, place: Place): SolsticeDay? = withContext(Dispatchers.IO) {
    runCatching {
        val today = LocalDate.now()
        val day = SolsticeCalculator.next(today, place, ZoneId.systemDefault())?.takeIf { it.date == today }
        val reader = context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
        day?.takeIf { !reader && SpecialDayStore(context, SpecialDayStore.APP).firstTime(today) }
    }.getOrNull()
}

/** Plays over the whole app on the first opening of a special day. It closes by itself, and at once with a tap or Back. */
@Composable
fun SpecialDayOverlay(day: SolsticeDay, place: Place, onEnd: () -> Unit) {
    val still = reducedMotion()
    val moment by dayMoment(day, still, onEnd)
    if (still) {
        LaunchedEffect(day) {
            delay(DayMotion.LENGTH_MS.toLong())
            onEnd()
        }
    }
    BackHandler(onBack = onEnd)
    val dark = Look.dark
    val colors by remember(day, dark) { derivedStateOf { DayMotion.at(day.kind, moment, dark).colors } }
    val ink = colors.ink
    // The screen below gets its own status bar icons back.
    val view = LocalView.current
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val before = bars?.isAppearanceLightStatusBars
        val navigation = bars?.isAppearanceLightNavigationBars
        // This picture can be dark to its lower edge. The button below it is not.
        if (dark || day.kind != Solstice.LONGEST) bars?.isAppearanceLightNavigationBars = false
        onDispose {
            if (before != null) bars.isAppearanceLightStatusBars = before
            if (navigation != null) bars.isAppearanceLightNavigationBars = navigation
        }
    }
    StatusIcons(white = colors.whiteInk)
    // The sun passes behind the words, and white cannot be read on it. On a dark sky this shadow cannot be seen.
    val shadow = if (colors.whiteInk) Shadow(Look.Black, blurRadius = 12f) else null
    BoxWithConstraints(
        Modifier.fillMaxSize().clickable(onClickLabel = stringResource(R.string.back), onClick = onEnd).testTag("special_day"),
    ) {
        val sideways = maxHeight < 480.dp && maxWidth > maxHeight
        DayScene(day.kind, { moment }, Modifier.fillMaxSize(), raised = true, beside = sideways)
        // On equal days the text stays inside the light half.
        Column(
            Modifier.fillMaxHeight(if (sideways) 1f else 0.48f).fillMaxWidth(if (sideways) 0.5f else 1f).safeDrawingPadding()
                .padding(horizontal = Look.Margin, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(solsticeName(day.kind)), Modifier.weight(3f, fill = false).fillMaxWidth(), ink,
                autoSize = TextAutoSize.StepBased(16.sp, 40.sp, 1.sp), style = MaterialTheme.typography.headlineMedium.copy(lineHeight = 1.05.em, shadow = shadow),
            )
            Text(
                solsticeDetails(LocalContext.current, day, place, today = true).joinToString(" "), Modifier.weight(2f, fill = false).fillMaxWidth(), ink,
                autoSize = TextAutoSize.StepBased(12.sp, 18.sp, 1.sp), style = MaterialTheme.typography.titleMedium.copy(lineHeight = 1.25.em, shadow = shadow),
            )
        }
    }
}

/** The next four special days. Each one can be watched at any time. */
@Composable
fun SpecialDaysScreen(place: Place, onBack: () -> Unit) {
    val context = LocalContext.current
    val now by currentTime()
    val zone = ZoneId.systemDefault()
    val today = now.atZone(zone).toLocalDate()
    val days = remember(place, zone, today) { SolsticeCalculator.following(today, place, zone) }
    var chosen by rememberSaveable { mutableStateOf(days.firstOrNull()?.kind) }
    var plays by rememberSaveable { mutableIntStateOf(0) }
    val day = days.firstOrNull { it.kind == chosen } ?: return
    val still = reducedMotion()
    val moment by dayMoment(plays, still)
    val dark = Look.dark
    val colors by remember(day, dark) { derivedStateOf { DayMotion.at(day.kind, moment, dark).colors } }
    StatusIcons(white = colors.whiteInk)
    TwoParts(
        scene = { DayScene(day.kind, { moment }, it) },
        header = {
            WordButton(stringResource(R.string.back), onBack, colors.ink)
            Text(
                shortDate(context, day.date), Modifier.padding(horizontal = Look.Margin).testTag("special_day_date"), colors.ink,
                style = MaterialTheme.typography.labelLarge,
            )
        },
        button = {
            if (still) Spacer(Modifier.navigationBarsPadding()) else BottomButton(stringResource(R.string.watch_again), { plays++ }, colors)
        },
    ) {
        Column(Modifier.padding(horizontal = Look.Margin)) {
            days.forEachIndexed { index, one ->
                if (index > 0) Rule()
                SolsticeRow(one, today, place) {
                    chosen = one.kind
                    plays++
                }
            }
        }
    }
}
