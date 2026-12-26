package app.sunalarm.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.sunalarm.R

/** The full privacy policy. Its text is part of the app, because the app has no internet access. */
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    val resources = LocalResources.current
    val policy = remember(resources) {
        PolicyText.parse(resources.openRawResource(R.raw.privacy_policy).bufferedReader().use { it.readText() })
    }
    Sheet(policy.title, onBack) {
        policy.lines.forEach { line ->
            if (line.heading) {
                Text(
                    line.text, Modifier.padding(horizontal = Look.Margin).padding(top = 16.dp, bottom = 6.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
            } else {
                Text(line.text, Modifier.padding(horizontal = Look.Margin).padding(bottom = 10.dp))
            }
        }
    }
}

/** The policy file is plain text: the title first, then short headings without a full stop of any language, and paragraphs. */
class PolicyText(val title: String, val lines: List<Line>) {
    data class Line(val text: String, val heading: Boolean)

    companion object {
        fun parse(text: String): PolicyText {
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            return PolicyText(lines.first(), lines.drop(1).map { Line(it, heading = it.none { c -> c in ".:。：।" }) })
        }
    }
}
