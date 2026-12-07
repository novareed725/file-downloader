package com.nova.filedownloader

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

class SearchFragment : Fragment(R.layout.fragment_search) {

    private lateinit var query: EditText
    private lateinit var clipboardCard: View
    private lateinit var clipboardUrl: TextView
    private var currentClipboardUrl: String? = null
    private val store by lazy { SettingsStore(requireContext()) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        query = view.findViewById(R.id.etQuery)
        clipboardCard = view.findViewById(R.id.cardClipboard)
        clipboardUrl = view.findViewById(R.id.tvClipboardUrl)

        val prefill = arguments?.getString(ARG_PREFILL)
        if (!prefill.isNullOrBlank()) {
            query.setText(prefill)
            query.setSelection(prefill.length)
        }

        view.findViewById<View>(R.id.btnSubmit).setOnClickListener { submit() }
        view.findViewById<View>(R.id.btnClearQuery).setOnClickListener { query.setText("") }
        query.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                submit()
                true
            } else {
                false
            }
        }

        view.findViewById<View>(R.id.btnClipDownload).setOnClickListener {
            currentClipboardUrl?.let { (activity as? MainActivity)?.startDirectDownload(it) }
        }
        view.findViewById<View>(R.id.btnClipExtract).setOnClickListener {
            currentClipboardUrl?.let { (activity as? MainActivity)?.startExtraction(it) }
        }
        view.findViewById<View>(R.id.btnClearRecent).setOnClickListener {
            store.clearRecent()
            renderChips(view)
        }

        renderChips(view)
        buildSites(view)

        if (arguments?.getBoolean(ARG_AUTO) == true && !prefill.isNullOrBlank()) {
            // run once: a rotation must not start a second extraction
            arguments?.putBoolean(ARG_AUTO, false)
            (activity as? MainActivity)?.startExtraction(prefill)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshClipboard()
    }

    private fun refreshClipboard() {
        val context = context ?: return
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = manager?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            ?.trim()
            .orEmpty()
        val url = FileDownloader.normalizeUrl(text)
        currentClipboardUrl = url
        if (url == null) {
            clipboardCard.visibility = View.GONE
        } else {
            clipboardCard.visibility = View.VISIBLE
            clipboardUrl.text = url
        }
    }

    private fun submit() {
        val text = query.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            toast(getString(R.string.err_empty))
            return
        }
        store.addRecent(text)
        renderChips(requireView())
        val url = FileDownloader.normalizeUrl(text)
        if (url == null) {
            toast(getString(R.string.msg_search_needs_link))
            return
        }
        (activity as? MainActivity)?.startExtraction(url)
    }

    private fun renderChips(root: View) {
        val recentGroup = root.findViewById<ChipGroup>(R.id.chipRecent)
        val popularGroup = root.findViewById<ChipGroup>(R.id.chipPopular)
        val recentEmpty = root.findViewById<TextView>(R.id.tvRecentEmpty)
        recentGroup.removeAllViews()
        popularGroup.removeAllViews()

        val recent = store.recentSearches()
        recentEmpty.visibility = if (recent.isEmpty()) View.VISIBLE else View.GONE
        recent.forEach { text ->
            recentGroup.addView(makeChip(text) {
                query.setText(text)
                query.setSelection(text.length)
                submit()
            })
        }
        store.popularSearches().forEach { text ->
            popularGroup.addView(makeChip(text) {
                query.setText(text)
                query.setSelection(text.length)
                submit()
            })
        }
    }

    private fun makeChip(text: String, action: () -> Unit): Chip {
        val chip = Chip(requireContext())
        chip.text = text
        chip.isCheckable = false
        chip.isClickable = true
        chip.chipCornerRadius = dp(18).toFloat()
        chip.setChipBackgroundColorResource(R.color.chip_bg)
        chip.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
        chip.setOnClickListener { action() }
        return chip
    }

    private fun buildSites(root: View) {
        val row = root.findViewById<LinearLayout>(R.id.siteRow)
        val sites = listOf(
            SiteEntry(getString(R.string.site_all), R.drawable.ic_more, ""),
            SiteEntry("TikTok", R.drawable.ic_play_box, "https://www.tiktok.com"),
            SiteEntry("Facebook", R.drawable.ic_link, "https://www.facebook.com/watch"),
            SiteEntry("Instagram", R.drawable.ic_camera, "https://www.instagram.com"),
            SiteEntry("YouTube", R.drawable.ic_play, "https://m.youtube.com")
        )
        sites.forEach { site ->
            val item = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            val circle = FrameLayout(requireContext())
            circle.background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_circle_soft)
            val icon = ImageView(requireContext())
            icon.setImageResource(site.icon)
            icon.setColorFilter(ContextCompat.getColor(requireContext(), R.color.brand))
            circle.addView(icon, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            item.addView(circle, LinearLayout.LayoutParams(dp(52), dp(52)))

            val label = TextView(requireContext())
            label.text = site.label
            label.textSize = 11f
            label.gravity = Gravity.CENTER
            label.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
            val labelParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            labelParams.topMargin = dp(6)
            item.addView(label, labelParams)

            val params = LinearLayout.LayoutParams(dp(72), LinearLayout.LayoutParams.WRAP_CONTENT)
            params.setMargins(dp(4), 0, dp(4), 0)
            item.layoutParams = params
            item.setOnClickListener {
                if (site.url.isEmpty()) showAllSites() else openBrowser(site.url)
            }
            row.addView(item)
        }
    }

    private fun showAllSites() {
        val sites = listOf(
            "X (Twitter)" to "https://x.com",
            "Vimeo" to "https://vimeo.com",
            "SoundCloud" to "https://soundcloud.com",
            "Dailymotion" to "https://www.dailymotion.com",
            "Reddit" to "https://www.reddit.com",
            "Pinterest" to "https://www.pinterest.com"
        )
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.site_more)
            .setItems(sites.map { it.first }.toTypedArray()) { _, which ->
                openBrowser(sites[which].second)
            }
            .show()
    }

    private fun openBrowser(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            toast(getString(R.string.err_no_app))
        }
    }

    private fun toast(message: String) {
        (activity as? MainActivity)?.toast(message)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class SiteEntry(val label: String, val icon: Int, val url: String)

    companion object {
        private const val ARG_PREFILL = "prefill"
        private const val ARG_AUTO = "auto_extract"

        fun newInstance(prefill: String?, autoExtract: Boolean): SearchFragment {
            val args = Bundle()
            args.putString(ARG_PREFILL, prefill)
            args.putBoolean(ARG_AUTO, autoExtract)
            val fragment = SearchFragment()
            fragment.arguments = args
            return fragment
        }
    }
}
