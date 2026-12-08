package app.trace.models.download

import android.content.Context
import app.trace.models.DownloadBackend
import app.trace.models.DownloadProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Offline build: there is no downloader. Models come bundled or via "Import model files…". */
object FlavorDownloads {
    fun create(): DownloadBackend = object : DownloadBackend {
        override val available = false
        override val progress: StateFlow<Map<String, DownloadProgress>> = MutableStateFlow(emptyMap())
        override fun start(c: Context, modelId: String) {}
        override fun cancel(c: Context, modelId: String) {}
    }
}
