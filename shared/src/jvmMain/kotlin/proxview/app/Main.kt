package proxview.app

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import proxview.app.ui.App

fun main() {
    val platform = DesktopPlatform()
    val state = AppState(platform, CoroutineScope(SupervisorJob() + Dispatchers.Main))
    application {
        Window(
            onCloseRequest = {
                state.closeShare()
                state.disconnect()
                exitApplication()
            },
            title = "ProxView",
            state = rememberWindowState(size = DpSize(1000.dp, 760.dp)),
        ) {
            DisposableEffect(Unit) {
                platform.window = window
                onDispose { platform.window = null }
            }
            App(state)
        }
    }
}
