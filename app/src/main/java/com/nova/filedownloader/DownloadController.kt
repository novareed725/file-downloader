package com.nova.filedownloader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns every download so it keeps running when the user switches tabs, with a
 * real concurrency limit from settings.
 */
object DownloadController {

    data class State(
        val running: Int = 0,
        val queued: Int = 0,
        val label: String = "",
        val percent: Int = -1,
        val statusText: String = "",
        val isError: Boolean = false,
        val htmlPageUrl: String? = null
    )

    interface Listener {
        fun onState(state: State)
        fun onLibraryChanged()

        /** A page link came back as HTML: the UI should extract media from it. */
        fun onAutoExtract(pageUrl: String) {}
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val lock = Object()
    private val cancellers = CopyOnWriteArrayList<AtomicBoolean>()

    private var runningCount = 0
    private var queuedCount = 0

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var state = State()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun addListener(listener: Listener) {
        if (!listeners.contains(listener)) listeners.add(listener)
        val snapshot = state
        main.post { listener.onState(snapshot) }
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun currentState(): State = state

    /** Lets the UI show an extraction failure on the download card. */
    fun reportMessage(text: String, isError: Boolean) {
        publish(state.label, -1, text, isError)
    }

    fun cancelAll() {
        for (flag in cancellers) flag.set(true)
        StreamExtractor.cancelCurrent()
    }

    fun startDirect(context: Context, url: String, preferredName: String?) {
        init(context)
        val app = context.applicationContext
        enqueue(app, preferredName ?: url) { flag, onProgress ->
            val limit = SettingsStore(app).speedLimitKbps * 1024
            FileDownloader.download(app, url, flag, preferredName, emptyMap(), limit, onProgress)
        }
    }

    fun startMerged(context: Context, result: ExtractResult, option: MediaOption) {
        init(context)
        val app = context.applicationContext
        val name = mediaFileName(result.title, option)
        enqueue(app, name) { flag, onProgress ->
            val produced = StreamExtractor.downloadMerged(
                app,
                result.pageUrl,
                option.formatId,
                flag
            ) { percent, eta -> publishMergeProgress(percent, eta) }
            try {
                FileDownloader.importFile(app, produced, name, "video/mp4", flag, onProgress)
            } finally {
                val parent = produced.parentFile
                produced.delete()
                if (parent != null && parent.name.startsWith("tmp_")) parent.deleteRecursively()
            }
        }
    }

    private fun enqueue(
        app: Context,
        label: String,
        work: (AtomicBoolean, (Long, Long) -> Unit) -> DownloadResult
    ) {
        if (!SettingsStore(app).allowMobileData && isCellular(app)) {
            publishError(app.getString(R.string.err_mobile_data_off))
            return
        }
        val flag = AtomicBoolean(false)
        cancellers.add(flag)
        synchronized(lock) { queuedCount++ }
        publish(label, -1, app.getString(R.string.status_queued), false)

        scope.launch {
            var slotHeld = false
            try {
                acquireSlot()
                slotHeld = true
                synchronized(lock) { queuedCount = (queuedCount - 1).coerceAtLeast(0) }
                publish(label, -1, app.getString(R.string.status_starting), false)

                val result = work(flag) { done, total ->
                    reportProgress(app, label, done, total)
                }
                HistoryStore(app).add(
                    HistoryItem(
                        result.name,
                        result.uriString,
                        result.displayPath,
                        result.size,
                        System.currentTimeMillis()
                    )
                )
                publish(label, 100, app.getString(R.string.status_done, result.name), false)
                notifyDone(app, result.name)
                notifyLibraryChanged()
            } catch (e: HtmlPageException) {
                // Never ask: a page link goes straight to media extraction.
                publish(label, -1, app.getString(R.string.status_extracting), false)
                main.post {
                    for (listener in listeners) listener.onAutoExtract(e.pageUrl)
                }
            } catch (e: Exception) {
                publish(label, -1, e.message ?: app.getString(R.string.err_generic), true)
            } finally {
                if (slotHeld) releaseSlot()
                cancellers.remove(flag)
                if (state.running == 0 && state.queued == 0) {
                    publish("", -1, state.statusText, state.isError, state.htmlPageUrl)
                }
            }
        }
    }

    private fun acquireSlot() {
        val limit = appContext?.let { SettingsStore(it).maxConcurrent } ?: 1
        synchronized(lock) {
            while (runningCount >= limit) {
                lock.wait(500)
            }
            runningCount++
        }
    }

    private fun releaseSlot() {
        synchronized(lock) {
            runningCount = (runningCount - 1).coerceAtLeast(0)
            lock.notifyAll()
        }
    }

    private fun reportProgress(app: Context, label: String, done: Long, total: Long) {
        val text = if (total > 0L) {
            val percent = ((done * 100L) / total).toInt().coerceIn(0, 100)
            publish(label, percent, app.getString(R.string.status_progress, percent, size(done), size(total)), false)
        } else {
            publish(label, -1, app.getString(R.string.status_progress_unknown, size(done)), false)
        }
    }

    private fun publishMergeProgress(percent: Float, etaSeconds: Long) {
        val app = appContext ?: return
        val value = percent.toInt().coerceIn(0, 100)
        val etaText = if (etaSeconds > 0) app.getString(R.string.eta_suffix, etaSeconds) else ""
        publish(
            state.label,
            if (value > 0) value else -1,
            app.getString(R.string.status_merging_progress, value, etaText),
            false
        )
    }

    private fun publishError(message: String, htmlPageUrl: String? = null) {
        publish("", -1, message, true, htmlPageUrl)
    }

    private fun publish(
        label: String,
        percent: Int,
        statusText: String,
        isError: Boolean,
        htmlPageUrl: String? = null
    ) {
        val running: Int
        val queued: Int
        synchronized(lock) {
            running = runningCount
            queued = queuedCount
        }
        val next = State(running, queued, label, percent, statusText, isError, htmlPageUrl)
        state = next
        main.post {
            for (listener in listeners) listener.onState(next)
        }
    }

    private fun notifyLibraryChanged() {
        main.post {
            for (listener in listeners) listener.onLibraryChanged()
        }
    }

    private fun notifyDone(app: Context, name: String) {
        if (!SettingsStore(app).notifyOnComplete) return
        try {
            val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    app.getString(R.string.notif_channel),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
                manager.createNotificationChannel(channel)
            }
            val notification = NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(app.getString(R.string.notif_done))
                .setContentText(name)
                .setAutoCancel(true)
                .build()
            manager.notify((System.currentTimeMillis() % 100000).toInt(), notification)
        } catch (e: Exception) {
            // notifications are best effort
        }
    }

    private fun isCellular(context: Context): Boolean {
        return try {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = manager.activeNetwork ?: return false
            val capabilities = manager.getNetworkCapabilities(network) ?: return false
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        } catch (e: Exception) {
            false
        }
    }

    private fun size(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / kb)
            bytes < 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (kb * kb))
            else -> String.format(java.util.Locale.US, "%.2f GB", bytes / (kb * kb * kb))
        }
    }

    private const val CHANNEL_ID = "downloads"
}
