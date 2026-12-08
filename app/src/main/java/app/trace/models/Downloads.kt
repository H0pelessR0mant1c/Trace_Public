package app.trace.models

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

enum class DownloadState { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

data class DownloadProgress(
    val modelId: String,
    val bytes: Long,
    val total: Long,
    val state: DownloadState,
    val message: String = "",
)

/** Implemented by the "full" flavor (downloader) and the "offline" flavor (no network code at all). */
interface DownloadBackend {
    val available: Boolean
    val progress: StateFlow<Map<String, DownloadProgress>>
    fun start(c: Context, modelId: String)
    fun cancel(c: Context, modelId: String)
}

object Downloads {
    val backend: DownloadBackend by lazy { app.trace.models.download.FlavorDownloads.create() }
}
