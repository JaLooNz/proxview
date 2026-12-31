package proxview.app.ui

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import proxview.app.AppState
import proxview.app.Tab
import proxview.core.device.DeviceState
import proxview.core.trace.CardType

@Composable
fun App(state: AppState, dark: Boolean = isSystemInDarkTheme()) {
    var saving by remember { mutableStateOf(false) }
    ProxViewTheme(dark) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                CompositionLocalProvider(LocalLow provides (maxHeight < 480.dp)) {
                    // nothing open and no device: the links and the last captures, whatever view was chosen
                    val home = state.client == null && state.title.isEmpty() && state.tab.view
                    val saveAs = { saving = true }
                    if (maxWidth >= MENU_BESIDE) {
                        Row(Modifier.fillMaxSize()) {
                            MenuContent(state, home, saveAs)
                            VerticalDivider()
                            Column(Modifier.weight(1f)) { Content(state, home) }
                        }
                    } else {
                        val drawer = rememberDrawerState(DrawerValue.Closed)
                        val scope = rememberCoroutineScope()
                        // Back closes an open menu, it does not leave the app
                        @OptIn(ExperimentalComposeUiApi::class)
                        BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
                        ModalNavigationDrawer(
                            drawerContent = { ModalDrawerSheet { MenuContent(state, home, saveAs) { scope.launch { drawer.close() } } } },
                            drawerState = drawer,
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                TopBar(if (home) "ProxView" else state.tab.label) { scope.launch { drawer.open() } }
                                Content(state, home)
                            }
                        }
                    }
                }
            }
        }
        if (saving) SaveSessionDialog(state) { saving = false }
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

/** The status and the part that was chosen in the menu, or the start screen while there is nothing to show */
@Composable
private fun ColumnScope.Content(state: AppState, home: Boolean) {
    if (home) {
        ConnectScreen(state, recent = true)
        return
    }
    if (state.client != null || state.title.isNotEmpty()) StatusBar(state)
    if (state.tab.view) ViewTabs(state)
    Box(Modifier.weight(1f)) {
        when (state.tab) {
            Tab.FRAMES -> FramesScreen(state)
            Tab.CARDS -> CardsScreen(state)
            Tab.APDUS -> ApdusScreen(state)
            Tab.TIMELINE -> TimelineScreen(state)
            Tab.FILES -> FilesScreen(state)
            Tab.LOG -> LogScreen(state)
            // connected: the status above has the device and Disconnect
            Tab.CONNECTION -> if (state.client == null) ConnectScreen(state) else Connected(state)
            Tab.SETTINGS -> SettingsScreen(state)
        }
    }
}

@Composable
private fun Connected(state: AppState) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text("Connected to ${state.device?.name} over ${state.device?.kind?.label}.")
        Text("Disconnect first to use another Proxmark or another link.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MoreActions(state: AppState, between: @Composable () -> Unit = {}) {
    if (state.sniffing) return
    // the card types are in Settings
    between()
    if (state.title.isNotEmpty()) TextButton(onClick = { state.cutNow() }) { Text("Cut") }
}

@Composable
private fun StatusBar(state: AppState) {
    val marks = LocalMarks.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val text = when (state.deviceState) {
                DeviceState.CONNECTING -> "Connecting to ${state.device?.name}"
                DeviceState.READY -> "${state.device?.name} is ready" + if (state.single) ", ${state.type.title}" else ""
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
