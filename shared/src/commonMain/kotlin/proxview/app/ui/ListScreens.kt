package proxview.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import proxview.app.AppState
import proxview.core.live.ApduRow
import proxview.core.live.ApduTree
import proxview.core.live.Row as LiveRow
import proxview.core.live.Sieve
import proxview.core.live.Timeline
import proxview.core.trace.CardType
import proxview.core.timing.Standard
import proxview.core.trace.CrcState
import proxview.core.trace.Phase
import proxview.core.trace.Frame
import proxview.core.trace.hex

private val mono = FontFamily.Monospace

/** Filters to tap. The words can be typed as well */
private enum class Chip(val label: String, val word: String, val group: Int, val phase: Phase? = null) {
    ACTIVATION("Activation", "ACTIVATION", 0, Phase.ACTIVATION),
    PROTOCOL("Part 4", "PART4", 0, Phase.PROTOCOL),
    READER("Reader", "READER", 1),
    CARD("Card", "CARD", 1),
    A("A", "TYPE:A", 2),
    B("B", "TYPE:B", 2),
    F("FeliCa", "TYPE:F", 2),
    LATE("Outside limits", "LATE", 3),
    CRC("CRC errors", "CRC", 3),
    RATE("Bit rate changes", "RATE", 3),
    FIELD("RF field", "FIELD", 3),
}

internal fun ms(us: Double): String {
    val t = (us + 0.5).toLong()
    return "${t / 1000}.${(t % 1000).toString().padStart(3, '0')}"
}

/** Waits until the list was drawn with `n` rows, a few pictures at most: a capture can drop old rows meanwhile. */
internal suspend fun LazyListState.awaitItems(n: Int) {
    repeat(10) { if (layoutInfo.totalItemsCount < n) withFrameNanos {} }
}

/** Follows the end while a capture runs, and goes to a row when somebody asks for it. `index`: in all rows, `all`: how many these are */
@Composable
private fun Scrolling(state: AppState, list: LazyListState, size: Int, all: () -> Int, index: () -> Int) {
    LaunchedEffect(size, state.follow) {
        if (state.follow && state.sniffing && size > 0) list.scrollToItem(size - 1)
    }
    LaunchedEffect(state.jump) {
        if (state.jump > 0) {
            // a filter goes with the jump, and until the list has all rows again the index is that of another one
            list.awaitItems(all())
            val i = index()
            if (i >= 0) list.scrollToItem(maxOf(0, i - 2))
        }
    }
}

@Composable
fun FramesScreen(state: AppState) {
    var filter by remember { mutableStateOf("") }
    var chips by remember { mutableStateOf(emptySet<Chip>()) }
    LaunchedEffect(state.jump) {
        if (state.jump > 0) {
            filter = ""
            chips = emptySet()
        }
    }
    val words = filter.trim().uppercase().split(' ').filter { it.isNotEmpty() } + chips.map { it.word }
    val sieve = remember(words) { Sieve<LiveRow>({ it.key }) { r -> r is LiveRow.FrameRow && words.all { matches(r, it) } || r is LiveRow.FieldRow && "FIELD" in words } }
    val shown = if (words.isEmpty()) state.rows else sieve.of(state.rows)
    val list = rememberLazyListState()
    Scrolling(state, list, shown.size, { state.rows.size }) { state.rows.indexOfFirst { it.key == state.selectedFrame } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(filter, { filter = it }, Modifier.weight(1f), placeholder = { Text("Filter: bytes or a name") }, singleLine = true)
            if (state.sniffing) CheckRow("Follow", state.follow) { state.follow = it }
        }
        if (shown.isEmpty()) {
            Text(if (state.sniffing && state.single) "The frames come after Stop." else if (state.sniffing) "Nothing yet. Frames show up after the reader's first polling command." else "No frames", Modifier.padding(16.dp))
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in Chip.entries) {
                // one of a group, two of them would leave nothing
                val on = c in chips
                val ground = c.phase?.let(LocalMarks.current.phases::getValue)
                FilterChip(
                    on,
                    { chips = chips.filter { it.group != c.group }.toSet() + if (on) emptySet() else setOf(c) },
                    { Text(c.label, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else null) },
                    // these two are the legend of the list as well
                    colors = if (ground == null) FilterChipDefaults.filterChipColors() else FilterChipDefaults.filterChipColors(containerColor = ground, selectedContainerColor = ground),
                )
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state = list) {
            items(shown, key = { it.key }) { row ->
                when (row) {
                    is LiveRow.FrameRow -> FrameItem(state, row)
                    is LiveRow.PollRow -> Text(
                        "${row.count} polling commands without an answer, ${row.types.sorted().joinToString(", ") { it.short }}" + if (row.fieldOffs > 0) ", RF field off ${row.fieldOffs} times" + (if (row.fieldBad > 0) ", ${row.fieldBad} of them outside the limits" else "") else "",
                        Modifier.fillMaxWidth().background(if (state.selectedFrame == row.key) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.background).padding(horizontal = 12.dp, vertical = 6.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    is LiveRow.FieldRow -> Column(
                        Modifier.fillMaxWidth().background(LocalMarks.current.field.copy(alpha = 0.12f)).clickable { state.showInTimeline(row.change.at - 135_600, row.change.at + 135_600) }.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (row.change.on) "\u25B2 RF field on" else "\u25BC RF field off",
                                Modifier.weight(1f), color = LocalMarks.current.field, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            )
                            Text("${ms(Frame.tenths(row.change.at) / 10.0)} ms", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                        FieldTimes(row)
                    }
                    is LiveRow.NoteRow -> Text(
                        row.text,
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        color = if (row.warning) LocalMarks.current.warning else MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/** How long the field was the other way before, and what the standards say to that. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FieldTimes(row: LiveRow.FieldRow) {
    val marks = LocalMarks.current
    val after = row.after ?: return
    FlowRow(Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Mark("was ${if (row.change.on) "off" else "on"} ${Timeline.length(after.toDouble())}", marks.field, strong = true)
        for (w in row.limits) {
            val standard = if (w.standard == Standard.ISO) "ISO" else "EMV"
            val to = w.to
            val range = Timeline.length((w.from - w.after).toDouble()) + if (to == null) " or more" else " to " + Timeline.length((to - w.after).toDouble())
            Mark("$standard ${w.rule.substringAfter(", ", "off")}: $range${if (w.met) " \u2713" else " \u2717"}", if (!w.met) marks.bad else if (w.standard == Standard.ISO) marks.iso else marks.emv)
        }
    }
}

private fun matches(r: LiveRow.FrameRow, word: String): Boolean {
    val f = r.frame
    return when {
        word.startsWith("TYPE:") -> word.drop(5).let { it == f.type.letter.toString() || it == "C" && f.type == CardType.F }
        word == "READER" -> !f.response
        word == "CARD" -> f.response
        word == "ACTIVATION" -> r.phase == Phase.ACTIVATION
        word == "PART4" -> r.phase == Phase.PROTOCOL
        word == "LATE" -> r.late
        word == "RATE" -> r.modulation.change != null
        word == "CRC" -> f.crc == CrcState.BAD
        else -> word in r.text.title.uppercase() || word in f.name.uppercase() || word in f.data.hex("")
    }
}

@Composable
private fun FrameItem(state: AppState, row: LiveRow.FrameRow) {
    val f: Frame = row.frame
    val marks = LocalMarks.current
    val open = state.selectedFrame == row.key
    val ground = row.phase?.let(marks.phases::getValue) ?: MaterialTheme.colorScheme.background
    Column(
        Modifier.fillMaxWidth().background(if (open) MaterialTheme.colorScheme.surfaceVariant else ground)
            .clickable { state.toggleFrame(row.key) }.padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (f.response) "\u2190 Card" else "\u2192 Reader", color = if (f.response) marks.card else marks.reader, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            TypeMark(f.type)
            Text(row.text.title, Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (f.crc == CrcState.BAD) Text("CRC", color = marks.bad, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (row.late) Text("Time", color = marks.bad, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("${ms(f.startUs)} ms", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
        Times(f.end - f.start, row.gap, f.response, row.modulation)
        if (open) {
            SelectionContainer { BytesText(f.data, row.segments) }
            BytesLegend(f.data, row.segments)
            Text(row.modulation.long, fontSize = 13.sp)
            row.modulation.longChange?.let { Text(it, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            for (l in row.text.details) Text(l, fontSize = 13.sp)
            row.phase?.let { Text(it.title, fontSize = 13.sp) }
        } else {
            BytesText(f.data, row.segments, maxLines = 2)
        }
        if (open) {
            Text("${f.data.size} bytes, ${ms(f.endUs - f.startUs)} ms, CRC ${f.crc.name.lowercase()}", fontSize = 12.sp)
            if (f.parityErrors.isNotEmpty()) Text("Wrong parity: byte ${f.parityErrors.joinToString { (it + 1).toString() }}", color = marks.bad, fontSize = 12.sp)
            for (l in row.limits) Text(l.text(), color = if (l.met) MaterialTheme.colorScheme.onSurface else marks.bad, fontSize = 12.sp)
            TextButton(onClick = { state.showInTimeline(f.start, f.end) }) { Text("Show in timeline") }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
}

/** From here on the tree stands next to the list, below it takes the place of the list */
private val WIDE = 720.dp

@Composable
fun ApdusScreen(state: AppState) {
    val list = rememberLazyListState()
    var filter by remember { mutableStateOf("") }
    // on a narrow screen the tree is open until something is chosen in it
    var over by remember { mutableStateOf(false) }
    LaunchedEffect(state.jump) {
        if (state.jump > 0) {
            filter = ""
            over = false
        }
    }
    val words = filter.trim().uppercase().split(' ').filter { it.isNotEmpty() }
    val sieve = remember(words) { Sieve<ApduRow>({ it.key }) { r -> words.all { matches(r, it) } } }
    val shown = if (words.isEmpty()) state.apdus else sieve.of(state.apdus)
    val tree by remember(state) { derivedStateOf { ApduTree.of(state.apdus, state.visits) } }
    val folds = remember(state.title) { TreeFolds() }
    Scrolling(state, list, shown.size, { state.apdus.size }) { state.apdus.indexOfFirst { it.key == state.selectedApdu } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= WIDE
        Column(Modifier.fillMaxSize()) {
            var timeline by remember { mutableStateOf(state.platform.setting("apduTimeline") != "false") }
            var beside by remember { mutableStateOf(state.platform.setting("apduTree") != "false") }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                CheckRow("Tree", if (wide) beside else over) {
                    if (wide) {
                        beside = it
                        state.platform.putSetting("apduTree", it.toString())
                    } else {
                        over = it
                    }
                }
                CheckRow("Timeline", timeline) {
                    timeline = it
                    state.platform.putSetting("apduTimeline", it.toString())
                }
                CheckRow("Card numbers, PINs", state.showCardNumbers, state::chooseCardNumbers)
            }
            if (state.apdus.isEmpty()) Text("No APDUs. They come with ISO/IEC 14443-4 cards, after RATS or ATTRIB.", Modifier.padding(16.dp))
            Row(Modifier.weight(1f)) {
                if (wide && beside && state.apdus.isNotEmpty()) {
                    ApduTreePane(state, tree, folds, Modifier.width(300.dp))
                    VerticalDivider()
                }
                Column(Modifier.weight(1f)) {
                    val instead = !wide && over && state.apdus.isNotEmpty()
                    // a few need no search
                    if (state.apdus.size > 10 && !instead) OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), placeholder = { Text("Find: a command, a tag, bytes, a value") }, singleLine = true)
                    if (timeline && state.apdus.isNotEmpty()) ApduTimeline(state)
                    if (instead) {
                        ApduTreePane(state, tree, folds, Modifier.fillMaxSize())
                    } else {
                        LazyColumn(Modifier.fillMaxSize().testTag("apdu-list"), state = list) {
                            items(shown, key = { it.key }) { ApduItem(state, it, tree) }
                        }
                    }
                }
            }
        }
    }
}

/** What is hidden is not found either. */
private fun matches(r: ApduRow, word: String) =
    word in r.text.title.uppercase() || r.text.details.any { word in it.uppercase() } || r.text.hidden.isEmpty() && word in r.apdu.data.hex("")

@Composable
private fun ApduItem(state: AppState, row: ApduRow, tree: ApduTree) {
    val marks = LocalMarks.current
    val a = row.apdu
    val open = state.selectedApdu == row.key
    Column(
        Modifier.fillMaxWidth().background(if (open) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.background)
            .clickable { state.toggleApdu(row.key) }.padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (a.response) "\u2190" else "\u2192", color = if (a.response) marks.card else marks.reader, fontWeight = FontWeight.Bold)
            TypeMark(a.type)
            Text(row.text.title, Modifier.weight(1f), color = if (row.text.error) marks.bad else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
            Text("${ms(Frame.tenths(a.start) / 10.0)} ms", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
        Times(a.end - a.start, row.gap, a.response)
        if (open) {
            // above the details, so that it stays in sight to go there and back
            tree.partner(row.key)?.let { other ->
                TextButton(onClick = { state.showApdu(other.key) }, contentPadding = PaddingValues(0.dp)) { Text(if (a.response) "Go to command" else "Go to response") }
            }
            SelectionContainer { BytesText(a.data, row.segments, row.text.hidden) }
            BytesLegend(a.data, row.segments, row.text.hidden)
            SelectionContainer {
                Column {
                    // the bytes stand above already
                    for (d in row.text.details) if (!d.startsWith("CLA ") && !d.startsWith("Data, ")) Text(d, fontFamily = mono, fontSize = 12.sp)
                }
            }
            Row {
                TextButton(onClick = { state.showInTimeline(a.start, a.end) }) { Text("Show in timeline") }
                TextButton(onClick = { state.goToFramesOf(row) }) { Text("Show frames") }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
}

@Composable
fun LogScreen(state: AppState) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        items(state.log) { l ->
            Text("${l.stamp}  ${l.text}", Modifier.padding(vertical = 3.dp), color = if (l.warning) LocalMarks.current.warning else MaterialTheme.colorScheme.onSurface, fontFamily = mono, fontSize = 12.sp)
        }
    }
}
