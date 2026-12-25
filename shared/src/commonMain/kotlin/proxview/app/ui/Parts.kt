package proxview.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import proxview.app.AppState
import proxview.core.share.OpenShare
import proxview.core.share.QrCode

@Composable
fun CheckRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.clickable(role = Role.Checkbox) { onChange(!on) }.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, onCheckedChange = onChange)
        Text(label)
    }
}

/** Every recording has its start time in its name, automatic or not. */
@Composable
fun RecordingOptions(state: AppState) {
    Column {
        CheckRow("Start by itself when connected", state.automatic, state::chooseAutomatic)
        if (state.automatic) Text("It also connects again when the link breaks.", Modifier.padding(start = 48.dp), style = MaterialTheme.typography.bodySmall)
        CheckRow("Cut into transactions", state.cut) { state.chooseCut(it) }
        if (state.cut) {
            Text("A file for each card, besides the whole recording. A transaction ends when the card is gone or after a pause of", Modifier.padding(start = 48.dp), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.padding(start = 40.dp)) {
                for (ms in listOf(300, 1000, 3000, 10000)) {
                    FilterChip(state.cutPause == ms, onClick = { state.chooseCut(true, ms) }, label = { Text("${ms / 1000.0} s".replace(".0 ", " ")) }, modifier = Modifier.padding(horizontal = 4.dp))
                }
            }
        }
    }
}

@Composable
fun SaveSession(state: AppState) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Save session") }
    if (!open) return
    var name by remember { mutableStateOf(state.title.substringBeforeLast('.')) }
    var note by remember { mutableStateOf(state.sessionNote) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Save session") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(note, { note = it }, Modifier.padding(top = 8.dp), label = { Text("Note: reader, card, what you tried") }, minLines = 3)
                Text("Keeps the capture, the note, the log and the place where you are.", Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                open = false
                state.saveSession(name, note)
            }, enabled = name.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
    )
}

/** The address of the page in the local network. It is there until this is closed. */
@Composable
fun ShareCode(share: OpenShare, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton(onClick = close) { Text("Done") } },
        title = { Text("Scan with the other phone") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val code = remember(share.address) { QrCode.of(share.address) }
                if (code != null) {
                    Canvas(Modifier.size(240.dp)) {
                        drawRect(Color.White)
                        val module = size.minDimension / (code.size + 8)
                        for (y in 0 until code.size) for (x in 0 until code.size) {
                            if (code[x, y]) drawRect(Color.Black, Offset((x + 4) * module, (y + 4) * module), Size(module + 0.5f, module + 0.5f))
                        }
                    }
                }
                SelectionContainer { Text(share.address, Modifier.padding(top = 12.dp)) }
                Text("Both devices have to be in the same network. Closing this ends the share.", Modifier.padding(top = 12.dp))
            }
        },
    )
}
