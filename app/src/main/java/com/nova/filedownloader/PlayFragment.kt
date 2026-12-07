package com.nova.filedownloader

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class PlayFragment : Fragment(R.layout.fragment_play), DownloadController.Listener {

    private lateinit var adapter: HistoryAdapter
    private var empty: TextView? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        empty = view.findViewById(R.id.tvPlayEmpty)
        adapter = HistoryAdapter(
            emptyList(),
            onClick = { item -> openItem(item) },
            onMore = { item -> showItemMenu(item) }
        )
        val list = view.findViewById<RecyclerView>(R.id.rvLibrary)
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter
        refresh()
    }

    override fun onStart() {
        super.onStart()
        DownloadController.addListener(this)
        refresh()
    }

    override fun onStop() {
        DownloadController.removeListener(this)
        super.onStop()
    }

    override fun onState(state: DownloadController.State) {
        // the home tab owns the progress card
    }

    override fun onLibraryChanged() {
        refresh()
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
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, MediaUris.mimeOf(context, uri, item.name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            (activity as? MainActivity)?.toast(getString(R.string.err_no_app))
        }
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
        val manager = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as? android.content.ClipboardManager
        manager?.setPrimaryClip(
            android.content.ClipData.newPlainText("path", item.path)
        )
        (activity as? MainActivity)?.toast(getString(R.string.copied_path))
    }
}
