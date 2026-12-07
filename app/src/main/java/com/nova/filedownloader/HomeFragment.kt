package com.nova.filedownloader

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import android.graphics.drawable.GradientDrawable

class HomeFragment : Fragment(R.layout.fragment_home), DownloadController.Listener {

    private var card: MaterialCardView? = null
    private var title: TextView? = null
    private var status: TextView? = null
    private var progress: ProgressBar? = null
    private var cancel: MaterialButton? = null
    private var extract: MaterialButton? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        buildIconGrid(view.findViewById(R.id.gridBackground))

        view.findViewById<View>(R.id.searchPill).setOnClickListener {
            (activity as? MainActivity)?.openSearch(null, false)
        }

        card = view.findViewById(R.id.cardActivity)
        title = view.findViewById(R.id.tvActivityTitle)
        status = view.findViewById(R.id.tvActivityStatus)
        progress = view.findViewById(R.id.progress)
        cancel = view.findViewById(R.id.btnActivityCancel)
        extract = view.findViewById(R.id.btnActivityExtract)

        cancel?.setOnClickListener { DownloadController.cancelAll() }
        extract?.setOnClickListener {
            val pageUrl = DownloadController.currentState().htmlPageUrl ?: return@setOnClickListener
            (activity as? MainActivity)?.startExtraction(pageUrl)
        }
        render(DownloadController.currentState())
    }

    override fun onStart() {
        super.onStart()
        DownloadController.addListener(this)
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
        // library list lives on the play tab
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
        title?.text = if (state.running > 1) {
            getString(R.string.status_active_count, state.running)
        } else {
            state.label
        }
        status?.text = state.statusText
        status?.setTextColor(
            ContextCompat.getColor(context, if (state.isError) R.color.error else R.color.text_primary)
        )
        progress?.let { bar ->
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
        cancel?.visibility = if (busy) View.VISIBLE else View.GONE
        extract?.visibility = if (!busy && state.htmlPageUrl != null) View.VISIBLE else View.GONE
    }

    private fun buildIconGrid(container: FrameLayout) {
        val context = requireContext()
        val icons = intArrayOf(
            R.drawable.ic_chat, R.drawable.ic_music, R.drawable.ic_camera, R.drawable.ic_play_box,
            R.drawable.ic_file, R.drawable.ic_folder, R.drawable.ic_bell, R.drawable.ic_link,
            R.drawable.ic_download, R.drawable.ic_settings, R.drawable.ic_restore, R.drawable.ic_moon
        )
        val colors = intArrayOf(
            R.color.pastel_blue, R.color.pastel_pink, R.color.pastel_green, R.color.pastel_yellow,
            R.color.pastel_purple, R.color.pastel_orange, R.color.pastel_teal
        )
        val tilts = floatArrayOf(-8f, 6f, -4f, 9f, -6f, 4f, -9f, 7f, -3f, 8f, -7f, 5f)
        val columns = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var index = 0
        for (rowIndex in 0 until 3) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for (columnIndex in 0 until 4) {
                val cell = FrameLayout(context)
                cell.background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(ContextCompat.getColor(context, colors[index % colors.size]))
                }
                val icon = ImageView(context)
                icon.setImageResource(icons[index % icons.size])
                icon.setColorFilter(ContextCompat.getColor(context, R.color.white))
                icon.alpha = 0.9f
                cell.addView(icon, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                cell.rotation = tilts[index % tilts.size]
                val params = LinearLayout.LayoutParams(0, dp(76), 1f)
                val gap = dp(6)
                params.setMargins(gap, gap, gap, gap)
                cell.layoutParams = params
                row.addView(cell)
                index++
            }
            row.translationX = if (rowIndex % 2 == 0) dp(12).toFloat() else -dp(16).toFloat()
            columns.addView(row)
        }
        container.addView(
            columns,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
