package com.nova.filedownloader

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

class PlayFragment : Fragment(R.layout.fragment_play), DownloadController.Listener {

    private lateinit var adapter: HistoryAdapter
    private var empty: TextView? = null
    private var card: MaterialCardView? = null
    private var cardTitle: TextView? = null
    private var cardText: TextView? = null
    private var cardProgress: ProgressBar? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        empty = view.findViewById(R.id.tvPlayEmpty)
        card = view.findViewById(R.id.cardPlayStatus)
        cardTitle = view.findViewById(R.id.tvPlayStatusTitle)
        cardText = view.findViewById(R.id.tvPlayStatusText)
        cardProgress = view.findViewById(R.id.progressPlay)
        view.findViewById<MaterialButton>(R.id.btnPlayCancel).setOnClickListener {
            DownloadController.cancelAll()
        }

        adapter = HistoryAdapter(
            emptyList(),
            onClick = { item -> openItem(item) },
            onMore = { item -> showItemMenu(item) },
            onPlay = { item -> playInApp(item) }
        )
        val list = view.findViewById<RecyclerView>(R.id.rvLibrary)
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter
        refresh()
        render(DownloadController.currentState())
    }

    override fun onStart() {
        super.onStart()
        DownloadController.addListener(this)
        refresh()
        render(DownloadController.currentState())
    }

    override fun onStop() {
        DownloadController.removeListener(this)
        super.onStop()
    }

    override fun onState(state: DownloadController.State) {
        render(state)
    }

    override fun onLibraryChanged() {
        refresh()
    }

    private fun render(state: DownloadController.State) {
        val cardView = card ?: return
        val context = context ?: return
        val busy = state.running > 0 || state.queued > 0
        if (!busy && state.statusText.isBlank()) {
            cardView.visibility = View.GONE
            return
        }
        cardView.visibility = View.VISIBLE
        cardTitle?.text = if (state.running > 1) {
            getString(R.string.status_active_count, state.running)
        } else {
            state.label
        }
        cardText?.text = state.statusText
        cardText?.setTextColor(
            ContextCompat.getColor(context, if (state.isError) R.color.error else R.color.text_primary)
        )
        cardProgress?.let { bar ->
            if (state.percent >= 0) {
                bar.isIndeterminate = false
                bar.progress = state.percent
                bar.visibility = View.VISIBLE
            } else if (busy) {
                bar.isIndeterminate = true
                bar.visibility = View.VISIBLE
            } else {
                bar.visibility = View.GONE
            }
        }
    }

    private fun refresh() {
        if (!isAdded) return
        val items = HistoryStore(requireContext()).load()
        adapter.submit(items)
        empty?.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openItem(item: HistoryItem) {
        val context = context ?: return
        val uri = MediaUris.resolve(context, item)
        if (uri == null) {
            (activity as? MainActivity)?.toast(getString(R.string.err_missing))
            refresh()
            return
        }
        val mime = MediaUris.mimeOf(context, uri, item.name)
        if (mime.startsWith("video/") || mime.startsWith("audio/")) {
            startActivity(PlayerActivity.localIntent(context, uri, item.name))
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            (activity as? MainActivity)?.toast(getString(R.string.err_no_app))
        }
    }

    private fun playInApp(item: HistoryItem) {
        val context = context ?: return
        val uri = MediaUris.resolve(context, item)
        if (uri == null) {
            (activity as? MainActivity)?.toast(getString(R.string.err_missing))
            refresh()
            return
        }
        startActivity(PlayerActivity.localIntent(context, uri, item.name))
    }

    private fun showItemMenu(item: HistoryItem) {
        val context = context ?: return
        val options = arrayOf(
            getString(R.string.btn_play),
            getString(R.string.btn_delete),
            getString(R.string.row_copy_path)
        )
        AlertDialog.Builder(context)
            .setTitle(item.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openItem(item)
                    1 -> confirmDelete(item)
                    else -> copyPath(item)
                }
            }
            .show()
    }

    private fun confirmDelete(item: HistoryItem) {
        val context = context ?: return
        AlertDialog.Builder(context)
            .setMessage(getString(R.string.btn_delete) + " " + item.name + "؟")
            .setPositiveButton(R.string.btn_delete) { _, _ ->
                val ok = LibraryTools.deleteFile(requireContext(), item)
                if (!ok) (activity as? MainActivity)?.toast(getString(R.string.err_generic))
                refresh()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun copyPath(item: HistoryItem) {
        val context = context ?: return
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        manager?.setPrimaryClip(ClipData.newPlainText("path", item.path))
        (activity as? MainActivity)?.toast(getString(R.string.copied_path))
    }
}
