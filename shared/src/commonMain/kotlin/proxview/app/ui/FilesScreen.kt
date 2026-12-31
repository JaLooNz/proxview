package proxview.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import proxview.app.AppState
import proxview.core.log.ExportFormat
import proxview.core.log.Session

@Composable
fun FilesScreen(state: AppState) {
    var sharing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Every capture is saved while it runs.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            if (state.platform.canPick) OutlinedButton(onClick = { state.pickFile() }) { Text("Open a file") }
        }
        Text(
            "In the ${if (state.storage.onDevice) "device folder" else "app folder"}, Settings has the choice",
            Modifier.padding(start = 12.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()
        if (state.files.isEmpty()) Text("No captures in this folder", Modifier.padding(12.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(state.files, key = { it.name }) { f ->
                val running = state.sniffing && f.name == state.title
                Row(Modifier.fillMaxWidth().clickable(enabled = !running) { state.open(f.name) }.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(f.name, fontWeight = FontWeight.Medium)
                        val what = if (f.name.endsWith(Session.EXTENSION)) "Session" else "Capture"
                        Text(if (running) "running" else "$what, ${(f.size + 1023) / 1024} kB", style = MaterialTheme.typography.bodySmall)
                    }
                    if (!running) {
                        TextButton(onClick = { sharing = f.name }) { Text("Share") }
                        TextButton(onClick = { deleting = f.name }) { Text("Delete") }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }
    sharing?.let { name -> ShareDialog(state, name) { sharing = null } }
    deleting?.let { name ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete $name?") },
            text = { Text("It cannot be brought back.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    state.delete(name)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** Where captures go. In Settings */
@Composable
internal fun Folders(state: AppState) {
    val s = state.storage
    val free = !state.sniffing
    Folder("App folder", s.appFolder, !s.onDevice, free) { state.useDeviceFolder(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Folder("Device folder", s.deviceFolder ?: "Choose one, other apps can use it as well", s.onDevice, free, Modifier.weight(1f)) { state.useDeviceFolder(true) }
        if (s.deviceFolder != null) TextButton(onClick = { state.chooseFolder() }, enabled = free) { Text("Change") }
    }
}

@Composable
private fun Folder(label: String, detail: String, on: Boolean, enabled: Boolean, modifier: Modifier = Modifier, choose: () -> Unit) {
    Row(
        modifier.selectable(on, enabled = enabled, role = Role.RadioButton) { if (!on) choose() }.padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(on, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 10.dp)) {
            Text(label)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ShareDialog(state: AppState, name: String, close: () -> Unit) {
    var formats by remember { mutableStateOf(setOf(ExportFormat.CSV)) }
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton(onClick = close) { Text("Cancel") } },
        title = { Text("Share $name") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (f in ExportFormat.entries) {
                    CheckRow("${f.label} (.${f.extension})", f in formats) { on -> formats = if (on) formats + f else formats - f }
                }
                Text("The files have all bytes of the cards in them, card numbers as well.", Modifier.padding(vertical = 8.dp), color = LocalMarks.current.warning)
                for (s in state.platform.sharers) {
                    if (!s.available) continue
                    OutlinedButton(
                        onClick = {
                            close()
                            state.share(name, formats, s)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = formats.isNotEmpty(),
                    ) { Text(s.label) }
                    Text(s.hint, Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
    )
}
