package app.sunalarm.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.sunalarm.R

/** The two main screens. The alarm comes first and is where the app opens. */
enum class Tab(val label: Int) { ALARM(R.string.tab_alarm), CLOCK(R.string.clock) }

/** Two plain words at the left, the open one underlined, and Settings at the right. With large text Settings moves to a line of its own. */
@Composable
fun Tabs(selected: Tab, color: Color, onTab: (Tab) -> Unit, onSettings: () -> Unit) = FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup().padding(start = Look.Margin - GAP)) {
        Tab.entries.forEach { tab ->
            Box(
                Modifier.selectable(tab == selected, role = Role.Tab) { onTab(tab) }.heightIn(min = 48.dp).padding(horizontal = GAP)
                    .drawBehind {
                        val line = 2.dp.toPx()
                        if (tab == selected) drawRect(color, Offset(0f, size.height - 9.dp.toPx()), Size(size.width, line))
                    }.testTag("tab_${tab.name}"),
                contentAlignment = Alignment.CenterStart,
            ) { Text(stringResource(tab.label), color = color, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
        }
    }
    WordButton(stringResource(R.string.settings), onSettings, color)
}

private val GAP = 11.dp
