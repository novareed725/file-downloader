package com.nova.filedownloader

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var etUrl: EditText
    private lateinit var btnDownload: MaterialButton
    private lateinit var btnCancel: MaterialButton
    private lateinit var btnPaste: MaterialButton
    private lateinit var btnExtract: MaterialButton
    private lateinit var progress: ProgressBar
    private lateinit var tvStatus: TextView
    private lateinit var tvEmpty: TextView
    private lateinit var adapter: HistoryAdapter
    private lateinit var store: HistoryStore

    private var job: Job? = null
    private var extractJob: Job? = null
    private var mergeJob: Job? = null
    private var cancelled = AtomicBoolean(false)
    private var pendingAction: (() -> Unit)? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingAction
            pendingAction = null
            if (!granted) {
                setStatus(getString(R.string.err_permission), true)
                return@registerForActivityResult
            }
            action?.invoke()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etUrl = findViewById(R.id.etUrl)
        btnDownload = findViewById(R.id.btnDownload)
        btnCancel = findViewById(R.id.btnCancel)
        btnPaste = findViewById(R.id.btnPaste)
        btnExtract = findViewById(R.id.btnExtract)
        progress = findViewById(R.id.progress)
        tvStatus = findViewById(R.id.tvStatus)
        tvEmpty = findViewById(R.id.tvEmpty)
        val rvHistory: RecyclerView = findViewById(R.id.rvHistory)

        store = HistoryStore(this)
        adapter = HistoryAdapter(
            mutableListOf<HistoryItem>(),
            { item -> openItem(item) },
            { item -> copyPath(item) }
        )
        rvHistory.layoutManager = LinearLayoutManager(this)
        rvHistory.adapter = adapter

        btnDownload.setOnClickListener { onDownloadClicked() }
        btnExtract.setOnClickListener { onExtractClicked() }
        btnCancel.setOnClickListener { cancelCurrentWork() }
        btnPaste.setOnClickListener { pasteFromClipboard() }

        refreshHistory()
    }

    override fun onDestroy() {
        cancelled.set(true)
        super.onDestroy()
    }

    // ---------- direct download ----------

    private fun onDownloadClicked() {
        val raw = etUrl.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) {
            setStatus(getString(R.string.err_empty), true)
            return
        }
        val url = FileDownloader.normalizeUrl(raw)
        if (url == null) {
            setStatus(getString(R.string.err_bad_url), true)
            return
        }
        startFlow(url, null)
    }

    private fun startFlow(url: String, preferredName: String?) {
        if (isBusy()) {
            setStatus(getString(R.string.err_busy), true)
            return
        }
        runWithStorage { beginDownload(url, preferredName) }
    }

    private fun beginDownload(url: String, preferredName: String?) {
        cancelled = AtomicBoolean(false)
        setBusy(true)
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = true
        setStatus(getString(R.string.status_starting), false)

        job = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    FileDownloader.download(
                        this@MainActivity,
                        url,
                        cancelled,
                        preferredName
                    ) { done, total ->
                        runOnUiThread { showProgress(done, total) }
                    }
                }
                progress.visibility = View.GONE
                setBusy(false)
                setStatus(getString(R.string.status_done, result.name), false)
                saveHistory(result)
            } catch (e: HtmlPageException) {
                progress.visibility = View.GONE
                setBusy(false)
                setStatus(getString(R.string.status_html_page), true)
                offerExtraction(e.pageUrl)
            } catch (e: Exception) {
                progress.visibility = View.GONE
                setBusy(false)
                setStatus(getString(R.string.status_error, e.message ?: getString(R.string.err_generic)), true)
            }
        }
    }

    // ---------- media extraction ----------

    private fun onExtractClicked() {
        val raw = etUrl.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) {
            setStatus(getString(R.string.err_empty), true)
            return
        }
        val url = FileDownloader.normalizeUrl(raw)
        if (url == null) {
            setStatus(getString(R.string.err_bad_url), true)
            return
        }
        startExtraction(url)
    }

    private fun offerExtraction(pageUrl: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.html_dialog_title)
            .setMessage(R.string.html_dialog_message)
            .setPositiveButton(R.string.btn_extract) { _, _ -> startExtraction(pageUrl) }
            .setNegativeButton(R.string.btn_ok, null)
            .show()
    }

    private fun startExtraction(pageUrl: String) {
        if (extractJob?.isActive == true) {
            setStatus(getString(R.string.err_extracting_busy), true)
            return
        }
        setBusy(true)
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = true
        setStatus(getString(R.string.status_extracting), false)

        extractJob = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    StreamExtractor.listOptions(this@MainActivity, pageUrl)
                }
                progress.visibility = View.GONE
                setBusy(false)
                if (result.options.isEmpty()) {
                    setStatus(getString(R.string.err_no_streams), true)
                } else {
                    setStatus(getString(R.string.status_pick_quality), false)
                    showOptionsDialog(result)
                }
            } catch (e: Exception) {
                progress.visibility = View.GONE
                setBusy(false)
                setStatus(getString(R.string.status_error, e.message ?: getString(R.string.err_extract_failed)), true)
            }
        }
    }

    private fun showOptionsDialog(result: ExtractResult) {
        val labels = result.options.map { it.label }.toTypedArray()
        val title = result.title.ifBlank { getString(R.string.app_name) }
        var choice = result.defaultIndex.coerceIn(0, result.options.size - 1)

        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels, choice) { _, which -> choice = which }
            .setPositiveButton(R.string.btn_download) { _, _ ->
                val option = result.options[choice.coerceIn(0, result.options.size - 1)]
                startMediaDownload(result, option)
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun startMediaDownload(result: ExtractResult, option: MediaOption) {
        if (isBusy()) {
            setStatus(getString(R.string.err_busy), true)
            return
        }
        if (option.needsMerge) {
            runWithStorage { beginMergeDownload(result, option) }
        } else if (option.url.isBlank()) {
            setStatus(getString(R.string.err_no_streams), true)
        } else {
            runWithStorage { beginDownload(option.url, buildMediaName(result.title, option)) }
        }
    }

    private fun beginMergeDownload(result: ExtractResult, option: MediaOption) {
        cancelled = AtomicBoolean(false)
        setBusy(true)
        progress.visibility = View.VISIBLE
        progress.progress = 0
        progress.isIndeterminate = true
        setStatus(getString(R.string.status_merging), false)

        mergeJob = lifecycleScope.launch {
            var produced: File? = null
            try {
                val file = withContext(Dispatchers.IO) {
                    StreamExtractor.downloadMerged(
                        this@MainActivity,
                        result.pageUrl,
                        option.formatId,
                        cancelled
                    ) { percent, eta ->
                        runOnUiThread { showMergeProgress(percent, eta) }
                    }
                }
                produced = file
                val name = buildMediaName(result.title, option)
                val imported = withContext(Dispatchers.IO) {
                    FileDownloader.importFile(
                        this@MainActivity,
                        file,
                        name,
                        "video/mp4",
                        cancelled
                    ) { done, total ->
                        runOnUiThread { showProgress(done, total) }
                    }
                }
                progress.visibility = View.GONE
                setBusy(false)
                setStatus(getString(R.string.status_done, imported.name), false)
                saveHistory(imported)
            } catch (e: Exception) {
                progress.visibility = View.GONE
                setBusy(false)
                setStatus(getString(R.string.status_error, e.message ?: getString(R.string.err_generic)), true)
            } finally {
                val temp = produced
                if (temp != null) {
                    withContext(Dispatchers.IO) {
                        val parent = temp.parentFile
                        temp.delete()
                        if (parent != null && parent.name.startsWith("tmp_")) parent.deleteRecursively()
                    }
                }
            }
        }
    }

    private fun buildMediaName(title: String, option: MediaOption): String {
        val base = title.ifBlank { "media" }.trim()
        val quality = when {
            option.kind == MediaKind.AUDIO_ONLY -> " [صوت]"
            option.height > 0 -> " [" + option.height + "p]"
            else -> ""
        }
        val extension = when {
            option.needsMerge -> "mp4"
            option.ext.isNotBlank() -> option.ext
            option.kind == MediaKind.AUDIO_ONLY -> "m4a"
            else -> "mp4"
        }
        return base + quality + "." + extension
    }

    // ---------- work state ----------

    private fun isBusy(): Boolean =
        job?.isActive == true || extractJob?.isActive == true || mergeJob?.isActive == true

    private fun cancelCurrentWork() {
        cancelled.set(true)
        StreamExtractor.cancelCurrent()
        setStatus(getString(R.string.status_cancelling), false)
    }

    private fun runWithStorage(action: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingAction = action
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        action()
    }

    private fun saveHistory(result: DownloadResult) {
        store.add(
            HistoryItem(
                result.name,
                result.uriString,
                result.displayPath,
                result.size,
                System.currentTimeMillis()
            )
        )
        refreshHistory()
    }

    // ---------- status / progress ----------

    private fun showProgress(done: Long, total: Long) {
        if (total > 0L) {
            progress.isIndeterminate = false
            val percent = ((done * 100L) / total).toInt().coerceIn(0, 100)
            progress.progress = percent
            tvStatus.text = getString(
                R.string.status_progress,
                percent,
                formatSize(done),
                formatSize(total)
            )
            tvStatus.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        } else {
            progress.isIndeterminate = true
            tvStatus.text = getString(R.string.status_progress_unknown, formatSize(done))
            tvStatus.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        }
    }

    private fun showMergeProgress(percent: Float, etaSeconds: Long) {
        val value = percent.toInt().coerceIn(0, 100)
        progress.isIndeterminate = value <= 0
        if (value > 0) progress.progress = value
        val etaText = if (etaSeconds > 0) getString(R.string.eta_suffix, etaSeconds) else ""
        tvStatus.text = getString(R.string.status_merging_progress, value, etaText)
        tvStatus.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
    }

    private fun setStatus(text: String, isError: Boolean) {
        tvStatus.text = text
        tvStatus.setTextColor(
            ContextCompat.getColor(this, if (isError) R.color.error else R.color.text_primary)
        )
    }

    private fun setBusy(busy: Boolean) {
        btnDownload.isEnabled = !busy
        btnPaste.isEnabled = !busy
        btnExtract.isEnabled = !busy
        btnCancel.visibility = if (busy) View.VISIBLE else View.GONE
    }

    private fun pasteFromClipboard() {
        val manager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = manager?.primaryClip
        if (clip == null || clip.itemCount == 0) {
            setStatus(getString(R.string.err_clipboard), true)
            return
        }
        val text = clip.getItemAt(0).coerceToText(this)?.toString().orEmpty().trim()
        if (text.isEmpty()) {
            setStatus(getString(R.string.err_clipboard), true)
            return
        }
        etUrl.setText(text)
        etUrl.setSelection(etUrl.text?.length ?: 0)
    }

    // ---------- history ----------

    private fun refreshHistory() {
        val items = store.load()
        adapter.submit(items)
        tvEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openItem(item: HistoryItem) {
        val uri = contentUri(item)
        if (uri == null) {
            Toast.makeText(this, getString(R.string.err_missing), Toast.LENGTH_SHORT).show()
            return
        }
        var mime = contentResolver.getType(uri)
        if (mime == null || mime == "application/octet-stream") {
            val extension = item.name.substringAfterLast('.', "").lowercase(Locale.US)
            mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        }
        val intent = Intent(Intent.ACTION_VIEW)
        intent.setDataAndType(uri, mime ?: "*/*")
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.err_no_app), Toast.LENGTH_LONG).show()
        }
    }

    private fun contentUri(item: HistoryItem): Uri? {
        val parsed = Uri.parse(item.uri)
        if (parsed.scheme == "file") {
            val path = parsed.path ?: return null
            val file = File(path)
            if (!file.exists()) return null
            return try {
                FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            } catch (e: Exception) {
                null
            }
        }
        return parsed
    }

    private fun copyPath(item: HistoryItem) {
        val manager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        manager.setPrimaryClip(ClipData.newPlainText("path", item.path))
        Toast.makeText(this, getString(R.string.copied_path), Toast.LENGTH_SHORT).show()
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", bytes / kb)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (kb * kb))
            else -> String.format(Locale.US, "%.2f GB", bytes / (kb * kb * kb))
        }
    }
}
