package com.nova.filedownloader

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.Locale

/**
 * The quality picker: a bottom sheet with the short list up front (music + video),
 * every row showing its size, and "المزيد من التنسيقات" for the rest.
 */
class QualitySheet(
    private val activity: MainActivity,
    private val result: ExtractResult
) {

    private val dialog = BottomSheetDialog(activity)
    private var rows: LinearLayout? = null
    private var expanded = false
    private var selected: MediaOption =
        result.options.getOrNull(result.defaultIndex) ?: result.options.first()

    fun show() {
        val view = LayoutInflater.from(activity).inflate(R.layout.sheet_quality, null)
        rows = view.findViewById(R.id.qsRows)
        view.findViewById<View>(R.id.btnQsDownload).setOnClickListener {
            dialog.dismiss()
            activity.startOption(result, selected)
        }
        dialog.setContentView(view)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(
                com.google.android.material.R.id.design_bottom_sheet
            )
            sheet?.setBackgroundColor(Color.TRANSPARENT)
        }
        rebuild()
        dialog.show()
    }

    private fun rebuild() {
        val container = rows ?: return
        container.removeAllViews()

        // rows without any size would break the "size on every option" rule
        val sized = result.options.filter { it.sizeBytes > 0L }.ifEmpty { result.options }
        val videos = sized.filter { it.hasVideo }.sortedByDescending { it.height }
        val audios = sized.filter { !it.hasVideo }.sortedByDescending { it.sizeBytes }

        val used = mutableSetOf<MediaOption>()
        val musicRows = mutableListOf<Pair<MediaOption, String>>()
        val videoRows = mutableListOf<Pair<MediaOption, String>>()

        val audioBest = audios.firstOrNull()
        val audioFast = audios.lastOrNull()
        if (audioFast != null && audioFast !== audioBest) {
            musicRows.add(audioFast to activity.getString(R.string.qs_audio_fast))
        }
        if (audioBest != null) {
            musicRows.add(audioBest to activity.getString(R.string.qs_audio_mp3))
        }
        musicRows.forEach { used.add(it.first) }

        fun nearest(target: Int): MediaOption? = videos.minByOrNull { Math.abs(it.height - target) }
        fun addVideoRow(option: MediaOption?, labelRes: Int) {
            if (option == null || !used.add(option)) return
            val label = if (option.height > 0) {
                activity.getString(labelRes, option.height.toString() + "p")
            } else {
                option.label
            }
            videoRows.add(option to label)
        }
        addVideoRow(nearest(360), R.string.qs_video_fast)
        addVideoRow(nearest(720), R.string.qs_video_hd)
        addVideoRow(videos.firstOrNull(), R.string.qs_video_best)

        if (musicRows.isNotEmpty()) {
            header(container, activity.getString(R.string.qs_group_music))
            musicRows.forEach { addRow(container, it.first, it.second) }
        }
        if (videoRows.isNotEmpty()) {
            header(container, activity.getString(R.string.qs_group_video))
            videoRows.forEach { addRow(container, it.first, it.second) }
        }

        val others = sized.filter { !used.contains(it) }
        if (others.isNotEmpty() || expanded) {
            divider(container)
            addMoreRow(container)
        }
        if (expanded) {
            val extra = if (others.isEmpty()) sized else others
            header(container, activity.getString(R.string.qs_group_all))
            extra.forEach { addRow(container, it, it.label) }
        }
    }

    private fun header(container: LinearLayout, text: String) {
        val view = TextView(activity)
        view.text = text
        view.textSize = 12.5f
        view.setTextColor(activity.getColor(R.color.text_secondary))
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        params.setMargins(dp(18), dp(14), dp(18), dp(4))
        view.layoutParams = params
        container.addView(view)
    }

    private fun divider(container: LinearLayout) {
        val view = View(activity)
        view.setBackgroundColor(activity.getColor(R.color.divider))
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1)
        )
        params.setMargins(0, dp(8), 0, 0)
        view.layoutParams = params
        container.addView(view)
    }

    private fun addRow(container: LinearLayout, option: MediaOption, label: String) {
        val row = LayoutInflater.from(activity)
            .inflate(R.layout.item_quality_row, container, false)
        row.findViewById<TextView>(R.id.tvQLabel).text = label
        row.findViewById<TextView>(R.id.tvQSize).text = sizeText(option)
        row.findViewById<ImageView>(R.id.imgQIcon)
            .setImageResource(if (option.hasVideo) R.drawable.ic_play_box else R.drawable.ic_music)
        val note = row.findViewById<TextView>(R.id.tvQNote)
        when {
            option.needsMerge -> {
                note.visibility = View.VISIBLE
                note.text = activity.getString(R.string.qs_merge_note)
            }
            !option.hasVideo && !option.ext.equals("mp3", ignoreCase = true) -> {
                // the audio stream keeps its own container, so say which one
                note.visibility = View.VISIBLE
                note.text = activity.getString(R.string.qs_audio_note, option.ext)
            }
        }
        row.findViewById<ImageView>(R.id.imgQRadio).setImageResource(
            if (option === selected) R.drawable.ic_radio_on else R.drawable.ic_radio_off
        )
        row.setOnClickListener {
            selected = option
            rebuild()
        }
        container.addView(row)
    }

    private fun addMoreRow(container: LinearLayout) {
        val row = LayoutInflater.from(activity)
            .inflate(R.layout.item_quality_more, container, false)
        row.findViewById<TextView>(R.id.tvMoreLabel).text =
            activity.getString(if (expanded) R.string.qs_less else R.string.qs_more)
        row.findViewById<View>(R.id.imgMoreChevron).rotation = if (expanded) 90f else 0f
        row.setOnClickListener {
            expanded = !expanded
            rebuild()
        }
        container.addView(row)
    }

    private fun sizeText(option: MediaOption): String {
        if (option.sizeBytes <= 0L) return activity.getString(R.string.qs_no_size)
        val prefix = if (option.estimated) "~" else ""
        val mb = option.sizeBytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            prefix + String.format(Locale.US, "%.1f MB", mb)
        } else {
            prefix + String.format(Locale.US, "%.0f KB", option.sizeBytes / 1024.0)
        }
    }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()
}
