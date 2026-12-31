package proxview.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import proxview.app.AppState

/** What stays from one capture to the next: how one is recorded, where it goes, what is shown */
@Composable
fun SettingsScreen(state: AppState) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Part("Card types") {
            when {
                state.sniffing -> Text("Not while a capture runs.", style = MaterialTheme.typography.bodySmall)
                // a Proxmark 3, a generic firmware or one without the combined sniffer: one sniffer at a time
                state.single -> {
                    Text("This Proxmark listens to one type at a time. The frames show up after Stop.", style = MaterialTheme.typography.bodySmall)
                    for (t in state.types) RadioRow(t.title, state.type == t) { state.chooseType(t) }
                }
                else -> {
                    // always both, the firmware has no switch for them
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(true, onCheckedChange = {}, enabled = false)
                        Text("Type A and type B")
                    }
                    Text("A Proxmark 5 listens to both at once.", Modifier.padding(start = 48.dp), style = MaterialTheme.typography.bodySmall)
                    CheckRow("FeliCa", state.felica, state::chooseFelica)
                    if (state.client == null) Text("A Proxmark 3 listens to one of them at a time, chosen here once it is connected.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Part("Recording") {
            if (state.sniffing) Text("Not while a capture runs.", style = MaterialTheme.typography.bodySmall) else RecordingOptions(state)
        }
        Part("Where captures are saved") { Folders(state) }
        Part("Shown") { CheckRow("Card numbers, not masked", state.showCardNumbers, state::chooseCardNumbers) }
    }
}

@Composable
private fun Part(title: String, content: @Composable () -> Unit) {
    Card(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun RadioRow(label: String, on: Boolean, choose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = choose).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(on, onClick = null)
        Text(label, Modifier.padding(start = 12.dp))
    }
}
