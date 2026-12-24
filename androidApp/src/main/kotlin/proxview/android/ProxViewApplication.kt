package proxview.android

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import proxview.app.AndroidPlatform
import proxview.app.AppState
import proxview.app.ui.App

/** Holds the state, so that a capture goes on when the activity is gone. */
class ProxViewApplication : Application() {
    val platform by lazy { AndroidPlatform(this, ::service) }
    val state by lazy { AppState(platform, CoroutineScope(SupervisorJob() + Dispatchers.Main)) }

    private var serviceRuns = false

    // Android starts none while the app is in the background, so it keeps the one that runs
    private fun service(running: Boolean) {
        if (running == serviceRuns) return
        serviceRuns = running
        val intent = Intent(this, CaptureService::class.java)
        if (running) {
            runCatching { startForegroundService(intent) }.onFailure { serviceRuns = false }
        } else {
            stopService(intent)
        }
    }
}

class MainActivity : ComponentActivity() {
    private val app get() = application as ProxViewApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app.platform.attach(this)
        setContent { App(app.state) }
        if (savedInstanceState == null) receive(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onDestroy() {
        app.platform.detach(this)
        super.onDestroy()
    }

    private fun receive(intent: Intent) {
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        } ?: return
        app.state.launch { app.platform.read(uri)?.let { app.state.importFile(it.name, it.data) } }
    }
}

/** Tells the system that a device is in use. Without it a capture ends soon after the screen goes off. */
class CaptureService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Capture", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.icon_foreground)
            .setContentTitle("Capturing")
            .setContentText("Tap to open ProxView")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(1, note)
        }
        if (lock == null) {
            lock = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "proxview:capture").apply { acquire(12 * 3600 * 1000L) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        lock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "capture"
    }
}
