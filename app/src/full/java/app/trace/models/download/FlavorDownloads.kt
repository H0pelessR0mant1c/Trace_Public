package app.trace.models.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.trace.R
import app.trace.Settings
import app.trace.models.DownloadBackend
import app.trace.models.DownloadProgress
import app.trace.models.DownloadState
import app.trace.models.ModelCatalog
import app.trace.models.ModelStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Full build: vetted model downloads, run in a short-lived foreground service. */
object FlavorDownloads {
    internal val progressFlow = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    internal val queue = ConcurrentHashMap.newKeySet<String>()
    internal val cancelled = ConcurrentHashMap.newKeySet<String>()

    fun create(): DownloadBackend = object : DownloadBackend {
        override val available = true
        override val progress: StateFlow<Map<String, DownloadProgress>> = progressFlow
        override fun start(c: Context, modelId: String) {
            cancelled -= modelId
            if (!queue.add(modelId)) return
            update(modelId, 0, ModelCatalog.byId(modelId)?.downloadBytes ?: 0, DownloadState.QUEUED)
            c.startForegroundService(Intent(c, DownloadService::class.java))
        }
        override fun cancel(c: Context, modelId: String) {
            cancelled += modelId
            queue -= modelId
            update(modelId, 0, 0, DownloadState.CANCELLED, "Cancelled")
        }
    }

    internal fun update(id: String, bytes: Long, total: Long, state: DownloadState, msg: String = "") {
        progressFlow.value = progressFlow.value + (id to DownloadProgress(id, bytes, total, state, msg))
    }
}

class DownloadService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val transport = HttpsTransport()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(this, NOTIF_ID, notification("Downloading vetted models…", 0, 0),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        worker.execute { drain() }
        return START_NOT_STICKY
    }

    private fun onWifi(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun drain() {
        var anyDone = false
        while (true) {
            val id = FlavorDownloads.queue.firstOrNull() ?: break
            val m = ModelCatalog.byId(id)
            if (m == null) { FlavorDownloads.queue -= id; continue }
            val allowed = { Settings.downloadsAllowed(this) && id !in FlavorDownloads.cancelled }
            try {
                if (Settings.wifiOnly(this) && !onWifi()) throw DownloadBlocked("Not on Wi-Fi (Wi-Fi only is on)")
                val dir = ModelStore.dir(this, m).apply { mkdirs() }
                val total = m.downloadBytes
                var before = 0L
                for (f in m.files) {
                    Downloader.download(f, File(dir, f.name), transport, allowed) { b, _ ->
                        FlavorDownloads.update(id, before + b, total, DownloadState.RUNNING)
                        notify("${m.name}", before + b, total)
                    }
                    before += f.size
                }
                ModelStore.verify(this, m)  // writes the verified marker
                FlavorDownloads.update(id, total, total, DownloadState.DONE, "Verified (SHA-256 + SHA-512)")
                anyDone = true
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                Log.w(TAG, "download failed: ${e.javaClass.simpleName}")
                FlavorDownloads.update(id, 0, m.downloadBytes,
                    if (id in FlavorDownloads.cancelled) DownloadState.CANCELLED else DownloadState.FAILED, msg)
            } finally {
                FlavorDownloads.queue -= id
            }
        }
        // Auto-off: the switch goes back off as soon as nothing is downloading.
        Settings.setDownloadsAllowed(this, false)
        if (anyDone) finishedNotice()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun channel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Model downloads", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notification(title: String, bytes: Long, total: Long): Notification {
        channel()
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_trace).setContentTitle(title).setSilent(true).setOngoing(true)
            .apply { if (total > 0) setProgress(1000, (bytes * 1000 / total).toInt(), false).setContentText("${bytes shr 20} / ${total shr 20} MB") }
            .build()
    }

    private var lastNotify = 0L
    private fun notify(title: String, bytes: Long, total: Long) {
        val now = System.currentTimeMillis()
        if (now - lastNotify < 500) return
        lastNotify = now
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(title, bytes, total)) }
    }

    private fun finishedNotice() {
        channel()
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_trace)
            .setContentTitle("Models downloaded and verified")
            .setContentText("Trace's internet access is off again. For a hard cut, block Trace's network in Settings.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "Trace's internet access is off again. For a hard cut, turn off Wi-Fi and mobile data for Trace in " +
                    "Settings → Mobile network → Data usage → Networking apps, or install the offline build over this one."))
            .setAutoCancel(true).build()
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID + 1, n) }
    }

    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }

    companion object {
        private const val TAG = "DownloadService"
        private const val CHANNEL = "downloads"
        private const val NOTIF_ID = 40
    }
}
