package com.nova.filedownloader

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import java.util.Locale
import kotlin.concurrent.thread

class SearchFragment : Fragment(R.layout.fragment_search) {

    private lateinit var query: EditText
    private lateinit var clipboardCard: View
    private lateinit var clipboardUrl: TextView
    private lateinit var browseScroll: View
    private lateinit var resultsPanel: View
    private lateinit var tabs: ChipGroup
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var resultsList: RecyclerView
    private lateinit var moreButton: MaterialButton
    private lateinit var openSiteButton: MaterialButton
    private lateinit var adapter: ResultsAdapter

    private var currentClipboardUrl: String? = null
    private var currentQuery = ""
    private var currentSite = SITE_ALL
    private var searching = false
    private val items = mutableListOf<StreamExtractor.SearchItem>()
    private val store by lazy { SettingsStore(requireContext()) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        query = view.findViewById(R.id.etQuery)
        clipboardCard = view.findViewById(R.id.cardClipboard)
        clipboardUrl = view.findViewById(R.id.tvClipboardUrl)
        browseScroll = view.findViewById(R.id.browseScroll)
        resultsPanel = view.findViewById(R.id.resultsPanel)
        tabs = view.findViewById(R.id.siteTabs)
        progress = view.findViewById(R.id.searchProgress)
        status = view.findViewById(R.id.tvSearchStatus)
        resultsList = view.findViewById(R.id.rvResults)
        moreButton = view.findViewById(R.id.btnMoreResults)
        openSiteButton = view.findViewById(R.id.btnOpenSiteSearch)

        val prefill = arguments?.getString(ARG_PREFILL)
        if (!prefill.isNullOrBlank()) {
            query.setText(prefill)
            query.setSelection(prefill.length)
        }

        adapter = ResultsAdapter(
            items,
            onClick = { item -> openQuality(item) },
            onPlay = { item -> openPreview(item) }
        )
        resultsList.layoutManager = LinearLayoutManager(requireContext())
        resultsList.adapter = adapter

        view.findViewById<View>(R.id.btnSubmit).setOnClickListener { submit() }
        view.findViewById<View>(R.id.btnClearQuery).setOnClickListener {
            query.setText("")
            showBrowse()
        }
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
        moreButton.setOnClickListener { runSearch(reset = false) }
        openSiteButton.setOnClickListener { openSiteSearch() }

        buildTabs()
        renderChips(view)
        buildSites(view)

        if (arguments?.getBoolean(ARG_AUTO) == true && !prefill.isNullOrBlank()) {
            arguments?.putBoolean(ARG_AUTO, false)
            (activity as? MainActivity)?.startExtraction(prefill)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshClipboard()
    }

    // ---------- clipboard ----------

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

    // ---------- search ----------

    private fun submit() {
        val text = query.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            toast(getString(R.string.err_empty))
            return
        }
        store.addRecent(text)
        renderChips(requireView())
        val url = FileDownloader.normalizeUrl(text)
        if (url != null) {
            (activity as? MainActivity)?.startExtraction(url)
            return
        }
        currentQuery = text
        showResults()
        if (currentSite == SITE_ALL) {
            runSearch(reset = true)
        } else {
            showSiteUnavailable()
        }
    }

    private fun runSearch(reset: Boolean) {
        if (searching) return
        if (currentQuery.isBlank()) return
        searching = true
        progress.visibility = View.VISIBLE
        moreButton.visibility = View.GONE
        openSiteButton.visibility = View.GONE
        resultsList.visibility = View.VISIBLE
        status.visibility = View.VISIBLE
        status.text = getString(R.string.search_status_loading)

        val wanted = if (reset) PAGE_SIZE else items.size + PAGE_SIZE
        val keyword = currentQuery
        val context = requireContext().applicationContext

        thread {
            val found = try {
                StreamExtractor.search(context, keyword, wanted)
            } catch (e: Exception) {
                null
            }
            val error = found == null
            activity?.runOnUiThread {
                searching = false
                progress.visibility = View.GONE
                if (!isAdded || currentQuery != keyword) return@runOnUiThread
                when {
                    error -> {
                        status.visibility = View.VISIBLE
                        status.text = getString(R.string.search_error)
                    }
                    found.isNullOrEmpty() -> {
                        items.clear()
                        adapter.notifyDataSetChanged()
                        status.visibility = View.VISIBLE
                        status.text = getString(R.string.search_no_results)
                    }
                    else -> {
                        items.clear()
                        items.addAll(found)
                        adapter.notifyDataSetChanged()
                        status.visibility = View.VISIBLE
                        status.text = getString(R.string.search_results_source)
                        moreButton.visibility =
                            if (found.size >= wanted) View.VISIBLE else View.GONE
                    }
                }
            }
        }
    }

    private fun openQuality(item: StreamExtractor.SearchItem) {
        (activity as? MainActivity)?.startExtraction(item.pageUrl)
    }

    private fun openPreview(item: StreamExtractor.SearchItem) {
        val context = context ?: return
        startActivity(PlayerActivity.previewIntent(context, item.pageUrl, item.title))
    }

    private fun showBrowse() {
        browseScroll.visibility = View.VISIBLE
        resultsPanel.visibility = View.GONE
    }

    private fun showResults() {
        browseScroll.visibility = View.GONE
        resultsPanel.visibility = View.VISIBLE
    }

    private fun showSiteUnavailable() {
        showResults()
        items.clear()
        adapter.notifyDataSetChanged()
        resultsList.visibility = View.GONE
        moreButton.visibility = View.GONE
        progress.visibility = View.GONE
        openSiteButton.visibility = View.VISIBLE
        status.visibility = View.VISIBLE
        status.text = getString(R.string.search_site_unavailable, siteLabel(currentSite))
    }

    private fun siteLabel(site: String): String = when (site) {
        SITE_GOOGLE -> "Google"
        SITE_TIKTOK -> "TikTok"
        SITE_FACEBOOK -> "Facebook"
        SITE_INSTAGRAM -> "Instagram"
        else -> getString(R.string.search_tab_all)
    }

    private fun openSiteSearch() {
        val text = currentQuery.ifBlank { query.text?.toString()?.trim().orEmpty() }
        if (text.isEmpty()) {
            toast(getString(R.string.err_empty))
            return
        }
        val encoded = Uri.encode(text)
        val url = when (currentSite) {
            SITE_GOOGLE -> "https://www.google.com/search?q=$encoded"
            SITE_TIKTOK -> "https://www.tiktok.com/search?q=$encoded"
            SITE_FACEBOOK -> "https://www.facebook.com/search/videos/?q=$encoded"
            SITE_INSTAGRAM ->
                "https://www.instagram.com/explore/tags/" + encoded.replace("%20", "")
            else -> "https://www.google.com/search?q=$encoded"
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            toast(getString(R.string.err_no_app))
        }
    }

    // ---------- tabs ----------

    private fun buildTabs() {
        val entries = listOf(
            SITE_ALL to getString(R.string.search_tab_all),
            SITE_GOOGLE to getString(R.string.search_tab_google),
            SITE_TIKTOK to getString(R.string.search_tab_tiktok),
            SITE_FACEBOOK to getString(R.string.search_tab_facebook),
            SITE_INSTAGRAM to getString(R.string.search_tab_instagram)
        )
        tabs.removeAllViews()
        entries.forEach { (site, label) ->
            val chip = Chip(requireContext())
            chip.text = label
            chip.isCheckable = true
            chip.isChecked = site == currentSite
            chip.tag = site
            chip.chipCornerRadius = dp(18).toFloat()
            chip.setOnClickListener {
                currentSite = site
                if (currentQuery.isBlank()) {
                    showBrowse()
                } else if (site == SITE_ALL) {
                    runSearch(reset = true)
                } else {
                    showSiteUnavailable()
                }
            }
            tabs.addView(chip)
        }
    }

    // ---------- chips and sites ----------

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

    // ---------- results list ----------

    private class ResultsAdapter(
        private val items: List<StreamExtractor.SearchItem>,
        private val onClick: (StreamExtractor.SearchItem) -> Unit,
        private val onPlay: (StreamExtractor.SearchItem) -> Unit
    ) : RecyclerView.Adapter<ResultsAdapter.Holder>() {

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val thumb: ImageView = view.findViewById(R.id.imgResultThumb)
            val title: TextView = view.findViewById(R.id.tvResultTitle)
            val meta: TextView = view.findViewById(R.id.tvResultMeta)
            val download: View = view.findViewById(R.id.btnResultDownload)
            val play: View = view.findViewById(R.id.btnResultPlay)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_search_result, parent, false)
            return Holder(view)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            val source = if (item.uploader.isBlank()) "youtube" else item.uploader
            holder.meta.text = source + "  ·  " + duration(item.durationSeconds)
            holder.thumb.setImageResource(R.drawable.ic_play_box)
            Thumbnails.load(item.thumbnailUrl, holder.thumb)
            holder.itemView.setOnClickListener { onClick(item) }
            holder.download.setOnClickListener { onClick(item) }
            holder.play.setOnClickListener { onPlay(item) }
        }

        private fun duration(seconds: Long): String {
            if (seconds <= 0L) return "-"
            val minutes = seconds / 60
            val rest = seconds % 60
            return String.format(Locale.US, "%d:%02d", minutes, rest)
        }
    }

    companion object {
        private const val ARG_PREFILL = "prefill"
        private const val ARG_AUTO = "auto_extract"
        private const val PAGE_SIZE = 10
        private const val SITE_ALL = "all"
        private const val SITE_GOOGLE = "google"
        private const val SITE_TIKTOK = "tiktok"
        private const val SITE_FACEBOOK = "facebook"
        private const val SITE_INSTAGRAM = "instagram"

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
