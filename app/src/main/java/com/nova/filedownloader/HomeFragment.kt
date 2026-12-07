package com.nova.filedownloader

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment

/** Home stays clean: the app name and the search pill, nothing else. */
class HomeFragment : Fragment(R.layout.fragment_home) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        buildIconGrid(view.findViewById(R.id.gridBackground))
        view.findViewById<View>(R.id.searchPill).setOnClickListener {
            (activity as? MainActivity)?.openSearch(null, false)
        }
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
