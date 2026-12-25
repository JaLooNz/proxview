package proxview.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import proxview.app.AppState
import proxview.core.conformance.Conformance
import proxview.core.conformance.Suite
import proxview.core.conformance.TestResult
import proxview.core.conformance.Verdict

/**
 * The digital conformance tests of ISO/IEC 10373-6 and the EMVCo Contactless Level 1 test plan, run over the open
 * capture. A sniffer can only judge what the capture shows, so some tests read "needs an active test".
 */
@Composable
fun ConformanceScreen(state: AppState) {
    val results = remember(state.version) { Conformance.evaluate(state.model) }
    if (results.isEmpty() || state.rows.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Text("Open or record a capture to run the digital conformance tests.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val marks = LocalMarks.current
    val outline = MaterialTheme.colorScheme.outline
    fun color(v: Verdict) = when (v) {
        Verdict.PASS -> marks.card
        Verdict.FAIL -> marks.bad
        Verdict.NOT_OBSERVED -> outline
        Verdict.ACTIVE_ONLY -> marks.warning
    }
    fun word(v: Verdict) = when (v) {
        Verdict.PASS -> "Pass"; Verdict.FAIL -> "Fail"; Verdict.NOT_OBSERVED -> "Not seen"; Verdict.ACTIVE_ONLY -> "Active test"
    }

    val low = LocalLow.current
    LazyColumn(Modifier.fillMaxSize(), state = rememberLazyListState(), contentPadding = androidx.compose.foundation.layout.PaddingValues(if (low) 6.dp else 12.dp)) {
        for (suite in Suite.entries) {
            val ofSuite = results.filter { it.suite == suite }
            if (ofSuite.isEmpty()) continue
            val counts = Conformance.summary(ofSuite)
            item(key = "head-${suite.name}") {
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(suite.label, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "Pass ${counts[Verdict.PASS]}  ·  Fail ${counts[Verdict.FAIL]}  ·  Not seen ${counts[Verdict.NOT_OBSERVED]}  ·  Active test ${counts[Verdict.ACTIVE_ONLY]}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            for (group in ofSuite.map { it.group }.distinct()) {
                item(key = "g-${suite.name}-$group") {
                    Text(group, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                }
                for (r in ofSuite.filter { it.group == group }) {
                    item(key = r.id) { TestRow(r, color(r.verdict), word(r.verdict), marks) }
                }
            }
            item(key = "div-${suite.name}") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        }
    }
}

@Composable
private fun TestRow(r: TestResult, dot: Color, word: String, marks: Marks) {
    val actorColor = when (r.actor) {
        proxview.core.conformance.Actor.PICC -> marks.types[proxview.core.trace.CardType.A] ?: dot
        proxview.core.conformance.Actor.PCD -> marks.reader
        proxview.core.conformance.Actor.BOTH -> MaterialTheme.colorScheme.outline
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.size(10.dp).padding(top = 5.dp)) {
            androidx.compose.foundation.layout.Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
        }
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(when (r.actor) { proxview.core.conformance.Actor.PICC -> "PICC"; proxview.core.conformance.Actor.PCD -> "PCD"; proxview.core.conformance.Actor.BOTH -> "A+B" },
                    style = MaterialTheme.typography.labelSmall, color = actorColor)
                Text("  ${r.title}", color = MaterialTheme.colorScheme.onSurface)
            }
            SelectionContainer { Text(r.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (r.reference.isNotEmpty()) Text(r.reference, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
        Text(word, style = MaterialTheme.typography.labelMedium, color = dot, modifier = Modifier.padding(start = 8.dp))
    }
}
