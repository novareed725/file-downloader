package com.nova.filedownloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Lists WhatsApp status files that are actually readable on this device. */
class StatusesFragment : Fragment(R.layout.fragment_statuses) {

    private var message: TextView? = null
    private var allow: MaterialButton? = null
    private var list: RecyclerView? = null
    private var adapter: StatusAdapter? = null
    private var scanning = false

    private val readPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) scan() else showMessage(getString(R.string.status_need_access), true)
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        message = view.findViewById(R.id.tvStatusMessage)
        allow = view.findViewById(R.id.btnStatusAllow)
        list = view.findViewById(R.id.rvStatuses)

        adapter = StatusAdapter(emptyList()) { item -> save(item) }
        list?.layoutManager = LinearLayoutManager(requireContext())
        list?.adapter = adapter

        view.findViewById<View>(R.id.btnStatusBack).setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        allow?.setOnClickListener { requestAccess() }
        view.findViewById<View>(R.id.btnStatusRefresh).setOnClickListener { scan() }
    }

    override fun onResume() {
        super.onResume()
        scan()
    }

    private fun hasAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }

    private fun requestAccess() {
        val context = context ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                .setData(Uri.parse("package:" + context.packageName))
            try {
                startActivity(appIntent)
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (e2: Exception) {
                    showMessage(getString(R.string.status_unreadable), false)
                }
            }
        } else {
            readPermission.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    private fun scan() {
        if (!isAdded || scanning) return
        if (!hasAccess()) {
            showMessage(getString(R.string.status_need_access), true)
            return
        }
        scanning = true
        thread {
            val result = try {
                StatusScanner.scan()
            } catch (e: Exception) {
                null
            }
            activity?.runOnUiThread {
                scanning = false
                if (!isAdded) return@runOnUiThread
                when {
                    result == null -> showMessage(getString(R.string.status_unreadable), true)
                    result.files.isNotEmpty() -> {
                        adapter?.submit(result.files)
                        list?.visibility = View.VISIBLE
                        message?.visibility = View.GONE
                        allow?.visibility = View.GONE
                    }
                    result.encrypted -> showMessage(getString(R.string.status_encrypted), false)
                    result.folders == 0 -> showMessage(getString(R.string.status_no_folder), false)
                    else -> showMessage(getString(R.string.status_unreadable), true)
                }
            }
        }
    }

    private fun showMessage(text: String, canAllow: Boolean) {
        list?.visibility = View.GONE
        adapter?.submit(emptyList())
        message?.visibility = View.VISIBLE
        message?.text = text
        allow?.visibility = if (canAllow) View.VISIBLE else View.GONE
    }

    private fun save(item: StatusFile) {
        val main = activity as? MainActivity ?: return
        val context = requireContext().applicationContext
        val mime = if (item.isVideo) "video/mp4" else "image/jpeg"
        main.toast(getString(R.string.status_saving))
        thread {
            try {
                val result = FileDownloader.importFile(
                    context,
                    item.file,
                    "status_" + item.file.name,
                    mime,
                    AtomicBoolean(false)
                ) { _, _ -> }
                HistoryStore(context).add(
                    HistoryItem(
                        result.name,
                        result.uriString,
                        result.displayPath,
                        result.size,
                        System.currentTimeMillis()
                    )
                )
                main.runOnUiThread { main.toast(getString(R.string.status_saved)) }
            } catch (e: Exception) {
                val text = e.message ?: getString(R.string.status_save_failed)
                main.runOnUiThread { main.toast(text) }
            }
        }
    }

    private class StatusAdapter(
        private var items: List<StatusFile>,
        private val onSave: (StatusFile) -> Unit
    ) : RecyclerView.Adapter<StatusAdapter.Holder>() {

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val thumb: ImageView = view.findViewById(R.id.imgStatusThumb)
            val name: TextView = view.findViewById(R.id.tvStatusName)
            val meta: TextView = view.findViewById(R.id.tvStatusMeta)
            val save: MaterialButton = view.findViewById(R.id.btnStatusSave)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_status, parent, false)
            return Holder(view)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.name.text = item.file.name
            holder.meta.text = describe(item, holder.itemView.context)
            holder.save.setOnClickListener { onSave(item) }
            holder.thumb.setImageResource(
                if (item.isVideo) R.drawable.ic_play_box else R.drawable.ic_file
            )
            if (!item.isVideo) {
                thread {
                    val bitmap = decode(item.file, 160)
                    if (bitmap != null) {
                        holder.thumb.post {
                            if (holder.name.text == item.file.name) {
                                holder.thumb.setImageBitmap(bitmap)
                            }
                        }
                    }
                }
            }
        }

        fun submit(list: List<StatusFile>) {
            items = list
            notifyDataSetChanged()
        }

        private fun describe(item: StatusFile, context: android.content.Context): String {
            val kind = context.getString(
                if (item.isVideo) R.string.status_video else R.string.status_image
            )
            val size = item.file.length()
            val readable = when {
                size < 1024L -> "$size B"
                size < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", size / 1024.0)
                else -> String.format(Locale.US, "%.1f MB", size / (1024.0 * 1024.0))
            }
            return kind + " · " + readable
        }

        private fun decode(file: File, target: Int): Bitmap? = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth > 0 && bounds.outWidth / sample > target * 2) sample *= 2
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } catch (e: Exception) {
            null
        }
    }
}
