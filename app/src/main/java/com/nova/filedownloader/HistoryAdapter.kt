package com.nova.filedownloader

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryAdapter(
    private var items: List<HistoryItem>,
    private val onClick: (HistoryItem) -> Unit,
    private val onMore: (HistoryItem) -> Unit,
    private val onPlay: (HistoryItem) -> Unit
) : RecyclerView.Adapter<HistoryAdapter.Holder>() {

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.tvName)
        val meta: TextView = view.findViewById(R.id.tvMeta)
        val more: ImageButton = view.findViewById(R.id.btnItemMore)
        val play: ImageButton = view.findViewById(R.id.btnItemPlay)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_history, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.name.text = item.name
        holder.meta.text = formatSize(item.size) + " · " +
            SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(item.time))
        holder.itemView.setOnClickListener { onClick(item) }
        holder.more.setOnClickListener { onMore(item) }
        holder.play.setOnClickListener { onPlay(item) }
    }

    fun submit(list: List<HistoryItem>) {
        items = list
        notifyDataSetChanged()
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "-"
        val kb = 1024.0
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", bytes / kb)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (kb * kb))
            else -> String.format(Locale.US, "%.2f GB", bytes / (kb * kb * kb))
        }
    }
}
