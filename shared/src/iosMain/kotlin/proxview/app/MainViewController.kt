@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package proxview.app

import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.UIKit.UIViewController
import proxview.app.ui.App

private val state by lazy { AppState(IosPlatform(), CoroutineScope(SupervisorJob() + Dispatchers.Main)) }

@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController = ComposeUIViewController { App(state) }

/** A trace that was received over AirDrop or opened from Files. */
@Suppress("unused")
fun openFile(url: NSURL) {
    val access = url.startAccessingSecurityScopedResource()
    val data = NSData.dataWithContentsOfURL(url)?.toBytes()
    if (access) url.stopAccessingSecurityScopedResource()
    if (data != null) state.importFile(url.lastPathComponent ?: "received.trace", data)
}
