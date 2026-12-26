package app.sunalarm.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The frame of Home and Edit: a picture with the time on it, a white panel, and a button on the bottom edge.
 * One above the other on phones. Side by side on tablets, unfolded phones and phones held sideways.
 */
@Composable
fun TwoParts(
    scene: @Composable (Modifier) -> Unit,
    header: @Composable ColumnScope.(clockSize: TextUnit) -> Unit,
    button: @Composable () -> Unit,
    /** The room for the picture below the time. */
    space: Dp = 276.dp,
    panel: @Composable ColumnScope.() -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize().background(Look.Paper)) {
    val top = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
    if (maxWidth >= 600.dp) {
        val low = maxHeight < 480.dp
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                scene(Modifier.matchParentSize())
                Column(
                    Modifier.fillMaxWidth().windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start),
                    ),
                ) { header(if (low) 60.sp else 134.sp) }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState())
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)),
                ) { panel() }
                button()
            }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Box {
                    scene(Modifier.matchParentSize())
                    // The space below the text holds the sun at its highest point, the horizon and the ground.
                    Column(Modifier.fillMaxWidth().windowInsetsPadding(top).padding(bottom = space)) { header(134.sp) }
                }
                panel()
            }
            button()
        }
    }
}

/** The very large time. It gets smaller by itself when the line is too narrow, as with 12-hour time. */
@Composable
fun BigClock(time: String, color: Color, largest: TextUnit, modifier: Modifier = Modifier) = Text(
    time, modifier.fillMaxWidth().padding(start = 18.dp, end = Look.Margin), color = color, style = Look.Clock, maxLines = 1,
    autoSize = TextAutoSize.StepBased(32.sp, largest, 2.sp),
)
