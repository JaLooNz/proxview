package proxview.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import proxview.app.AppState
import proxview.app.links.WifiProvider
import proxview.core.transport.DeviceRef
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider

@Composable
fun ConnectScreen(state: AppState) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Connect to a Proxmark 5", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth())
        if (state.reconnecting) {
            Card(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("The link broke. Connecting again until it is back.", Modifier.weight(1f))
                    OutlinedButton(onClick = { state.disconnect() }) { Text("Stop") }
                }
            }
        }
        for (p in state.platform.links) {
            Card(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(p.kind.label, fontWeight = FontWeight.SemiBold)
                    val problem = p.unavailable
                    when {
                        problem != null -> Text(problem)
                        p.kind == LinkKind.WIFI -> WifiPart(state, p)
                        else -> SearchPart(state, p, automatic = p.kind == LinkKind.USB)
                    }
                }
            }
        }
        Card(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Recording", fontWeight = FontWeight.SemiBold)
                RecordingOptions(state)
            }
        }
        Text(
            "Close the Proxmark client first, only one program can be connected.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
        )
    }
}

@Composable
private fun WifiPart(state: AppState, provider: LinkProvider) {
    var text by remember { mutableStateOf(state.platform.setting("wifi") ?: "") }
    val device = WifiProvider.device(text)
    Text("Switch it on over USB or Bluetooth with the client: pm5 bwm wifi on --ssid <name> --pwd <password>", style = MaterialTheme.typography.bodySmall)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { text = it }, Modifier.weight(1f), label = { Text("Address, 192.168.1.77:18888") }, singleLine = true)
        Button(onClick = { device?.let { state.connect(provider, it) } }, enabled = device != null) { Text("Connect") }
    }
}

@Composable
private fun SearchPart(state: AppState, provider: LinkProvider, automatic: Boolean) {
    var searching by remember { mutableStateOf(automatic) }
    var devices by remember { mutableStateOf(emptyList<DeviceRef>()) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(searching) {
        if (!searching) return@LaunchedEffect
        problem = null
        try {
            if (!automatic && !state.platform.permit(provider.kind)) {
                problem = "${provider.kind.label} needs your permission"
            } else {
                provider.devices().collect { devices = it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = e.message ?: e.toString()
        }
        searching = false
    }
    if (!automatic) {
        Text("Do not add it in the Bluetooth settings of the system: it takes no pairing unless you switched that on, and only one connection.", style = MaterialTheme.typography.bodySmall)
        if (searching) {
            Text("Searching. The module sleeps after a while, a press of the button of the PM5 wakes it.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { searching = false }) { Text("Stop searching") }
        } else {
            Button(onClick = { searching = true }) { Text("Search") }
        }
    } else if (devices.isEmpty()) {
        Text("Plug it in with a USB data cable.", style = MaterialTheme.typography.bodySmall)
    }
    problem?.let { Text(it, color = LocalMarks.current.bad) }
    for (d in devices) {
        Row(
            Modifier.fillMaxWidth().clickable {
                searching = false
                state.connect(provider, d)
            }.padding(vertical = 12.dp),
        ) {
            Text(d.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Text(d.detail, color = MaterialTheme.colorScheme.primary)
        }
    }
}
