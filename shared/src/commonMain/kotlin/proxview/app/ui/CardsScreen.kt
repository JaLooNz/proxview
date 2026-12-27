package proxview.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import proxview.app.AppState
import proxview.core.live.Timeline
import proxview.core.live.Visit
import proxview.core.trace.CardType
import proxview.core.trace.Frame

/** Its number, by the name that its type has for it. */
internal val Visit.title: String
    get() {
        val label = when (type) {
            CardType.A -> "UID"
            CardType.B -> "PUPI"
            CardType.F -> "IDm"
        }
        return if (id.isEmpty()) "$label not captured" else "$label $id"
    }

/** A line for each card that was at the reader. */
@Composable
fun CardsScreen(state: AppState) {
    Column(Modifier.fillMaxSize()) {
        if (state.visits.isEmpty()) Text("No card answered yet", Modifier.padding(16.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(state.visits, key = { it.key }) { VisitItem(state, it) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VisitItem(state: AppState, v: Visit) {
    val marks = LocalMarks.current
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().clickable { state.showInTimeline(v.start, v.end) }.padding(horizontal = 12.dp, vertical = 7.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TypeMark(v.type)
            Text(
                v.title,
                Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text("${ms(Frame.tenths(v.start) / 10.0)} ms", color = grey, fontSize = 12.sp)
        }
        for (a in v.applications) Text(if (a.label.isEmpty()) a.aid else "${a.label}, ${a.aid}", fontSize = 13.sp, fontFamily = if (a.label.isEmpty()) FontFamily.Monospace else null)
        FlowRow(Modifier.padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Mark("took ${Timeline.length((v.end - v.start).toDouble())}", marks.card, strong = true)
            if (v.random) Mark("random number", grey)
            if (v.decision.isNotEmpty()) Mark(v.decision, marks.reader)
            Mark(count(v.frames, "frame"), grey)
            if (v.apdus > 0) Mark(count(v.apdus, "command"), grey)
            if (v.activations > 1) Mark("activated ${v.activations} times", grey)
            if (v.refused > 0) Mark("${v.refused} refused", marks.warning)
            if (v.crcErrors > 0) Mark(count(v.crcErrors, "CRC error"), marks.bad)
            if (v.outsideLimits > 0) Mark("${v.outsideLimits} outside limits", marks.bad)
        }
        Row {
            TextButton(onClick = { state.goToFramesOf(v) }) { Text("Frames") }
            if (v.apdus > 0) TextButton(onClick = { state.goToApdusOf(v) }) { Text("APDUs") }
            TextButton(onClick = { state.showInTimeline(v.start, v.end) }) { Text("Timeline") }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
}

private fun count(n: Int, what: String) = "$n $what" + if (n == 1) "" else "s"
