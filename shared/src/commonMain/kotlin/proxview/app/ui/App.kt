package proxview.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import proxview.app.AppState
import proxview.app.Tab
import proxview.core.device.DeviceState
import proxview.core.trace.CardType

@Composable
fun App(state: AppState, dark: Boolean = isSystemInDarkTheme()) {
    ProxViewTheme(dark) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                CompositionLocalProvider(LocalLow provides (maxHeight < 480.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        if (state.client == null && state.title.isEmpty() && state.tab != Tab.FILES && state.tab != Tab.LOG) {
                            Tabs(state)
                            ConnectScreen(state)
                        } else {
                            StatusBar(state)
                            Tabs(state)
                            Box(Modifier.weight(1f)) {
                                when (state.tab) {
                                    Tab.FRAMES -> FramesScreen(state)
                                    Tab.CARDS -> CardsScreen(state)
                                    Tab.APDUS -> ApdusScreen(state)
                                    Tab.TIMELINE -> TimelineScreen(state)
                                    Tab.TESTS -> ConformanceScreen(state)
                                    Tab.FILES -> FilesScreen(state)
                                    Tab.LOG -> LogScreen(state)
                                }
                            }
                        }
                    }
                }
            }
        }
        state.error?.let { text ->
            AlertDialog(
                onDismissRequest = { state.error = null },
                confirmButton = { TextButton(onClick = { state.error = null }) { Text("OK") } },
                text = { Text(text) },
            )
        }
        state.openShare?.let { ShareCode(it, state::closeShare) }
    }
}

@Composable
private fun Tabs(state: AppState) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        for (t in Tab.entries) {
            val on = state.tab == t
            val place = remember { BringIntoViewRequester() }
            LaunchedEffect(on) { if (on) place.bringIntoView() }
            Column(
                Modifier.bringIntoViewRequester(place).semantics { selected = on }.clickable(role = Role.Tab) { state.tab = t }.padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    t.label,
                    Modifier.padding(vertical = if (LocalLow.current) 7.dp else 12.dp),
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                )
                Box(Modifier.height(2.dp).width(36.dp).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background))
            }
        }
    }
    HorizontalDivider()
}

@Composable
private fun TypeChoice(state: AppState) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (t in state.types) FilterChip(state.type == t, { state.chooseType(t) }, { Text(if (t == CardType.F) t.short else t.title) })
    }
}

@Composable
private fun MoreActions(state: AppState, between: @Composable () -> Unit = {}) {
    if (state.sniffing) return
    if (state.deviceState == DeviceState.READY) if (state.single) TypeChoice(state) else CheckRow("FeliCa as well", state.felica, state::chooseFelica)
    between()
    if (state.title.isNotEmpty()) {
        TextButton(onClick = { state.cutNow() }) { Text("Cut") }
        SaveSession(state)
    }
}

@Composable
private fun StatusBar(state: AppState) {
    val marks = LocalMarks.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val text = when (state.deviceState) {
                DeviceState.CONNECTING -> "Connecting to ${state.device?.name}"
                DeviceState.READY -> "${state.device?.name} is ready"
                DeviceState.SNIFFING -> if (state.single) "Capturing ${state.type.title}" else "Capturing"
                DeviceState.STOPPING -> "Getting the last frames"
                DeviceState.CLOSED -> if (state.title.isEmpty()) "Not connected" else state.title
            }
            Column(Modifier.weight(1f)) {
                Text(text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.battery?.let { b ->
                    val what = if (b.fault) ", charger fault" else if (b.full) ", full" else if (b.charging) ", charging" else ""
                    Text(
                        "Battery ${b.percent}%" + if (state.sniffing) " before the capture" else what,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (b.low || b.fault) marks.bad else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (b.low) FontWeight.SemiBold else null,
                    )
                }
                state.version      // the counts belong to it
                if (state.title.isNotEmpty()) {
                    val m = state.model
                    Text(
                        "${m.frames} frames, ${state.apdus.size} APDUs, ${m.crcErrors} CRC errors, ${m.limitsBroken} outside time limits" + if (state.transactions > 0) ", ${state.transactions} transactions" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when (state.deviceState) {
                DeviceState.READY -> {
                    Button(onClick = { state.start() }) { Text("Start") }
                    TextButton(onClick = { state.disconnect() }) { Text("Disconnect") }
                }
                DeviceState.SNIFFING -> Button(onClick = { state.stop() }) { Text("Stop") }
                DeviceState.CONNECTING -> OutlinedButton(onClick = { state.disconnect() }) { Text("Cancel") }
                DeviceState.STOPPING -> {}
                DeviceState.CLOSED -> if (state.title.isNotEmpty()) OutlinedButton(onClick = { state.closeCapture() }) { Text("Close") }
            }
            if (LocalLow.current) MoreActions(state)
        }
        if (!LocalLow.current && !state.sniffing && (state.deviceState == DeviceState.READY || state.title.isNotEmpty())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MoreActions(state) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (state.sessionNote.isNotEmpty()) Text(state.sessionNote, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
        if (state.single && state.deviceState != DeviceState.CLOSED) {
            Text("This Proxmark listens to one type at a time. The frames show up after Stop.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.sniffing) {
            val s = state.signal
            val warning = when {
                s.tooStrong -> "Signal too strong. Move the antenna away from the reader"
                s.weakA -> "Type A card too weak. Move the antenna closer to the card"
                s.weakB -> "Type B card too weak. Move the antenna closer to the card"
                else -> null
            }
            state.version
            state.model.field.lastOrNull()?.let {
                Text(if (it.on) "RF field on" else "No RF field", color = marks.field, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }
            if (warning != null) Text(warning, color = marks.warning, fontWeight = FontWeight.SemiBold)
        }
        if (state.lostFrames + state.lostPackets > 0) {
            Text("Lost: ${state.lostFrames} frames, ${state.lostPackets} packets", color = marks.bad)
        }
        Spacer(Modifier.height(2.dp))
    }
}
