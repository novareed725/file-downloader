package com.nova.filedownloader

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment

/**
 * A platform's own page inside the app. He signs in once; the WebView's cookie
 * jar keeps the session on the device. We never see or store his password.
 */
class WebSearchFragment : Fragment(R.layout.fragment_web) {

    private var web: WebView? = null
    private var progress: ProgressBar? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val platform = arguments?.getString(ARG_PLATFORM) ?: PLATFORM_GOOGLE
        val query = arguments?.getString(ARG_QUERY).orEmpty()

        view.findViewById<TextView>(R.id.tvWebTitle).text = label(platform)
        progress = view.findViewById(R.id.webProgress)
        val note = view.findViewById<TextView>(R.id.tvWebNote)

        val webView = view.findViewById<WebView>(R.id.webView)
        web = webView

        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mediaPlaybackRequiresUserGesture = true
            builtInZoomControls = false
            displayZoomControls = false
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val url = request.url.toString()
                if (isMediaPage(url)) {
                    (activity as? MainActivity)?.startExtraction(url)
                    return true
                }
                return false
            }

            override fun onPageFinished(view: WebView, url: String?) {
                progress?.visibility = View.GONE
                CookieManager.getInstance().flush()
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress?.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
            }
        }

        view.findViewById<View>(R.id.btnWebBack).setOnClickListener {
            if (webView.canGoBack()) webView.goBack() else parentFragmentManager.popBackStack()
        }
        view.findViewById<View>(R.id.btnWebDownload).setOnClickListener {
            val current = webView.url ?: return@setOnClickListener
            (activity as? MainActivity)?.startExtraction(current)
        }
        view.findViewById<View>(R.id.btnWebLogout).setOnClickListener { confirmLogout() }

        val prefs = requireContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getBoolean("seen_" + platform, false)
        progress?.visibility = View.VISIBLE
        if (!seen) {
            prefs.edit().putBoolean("seen_" + platform, true).apply()
            note.visibility = View.VISIBLE
            webView.loadUrl(loginUrl(platform))
        } else {
            note.visibility = View.GONE
            webView.loadUrl(if (query.isNotBlank()) searchUrl(platform, query) else homeUrl(platform))
        }
    }

    private fun confirmLogout() {
        val context = context ?: return
        AlertDialog.Builder(context)
            .setMessage(R.string.web_logout_confirm)
            .setPositiveButton(R.string.web_logout) { _, _ ->
                val manager = CookieManager.getInstance()
                manager.removeAllCookies(null)
                manager.flush()
                web?.clearCache(true)
                web?.clearHistory()
                web?.loadUrl(homeUrl(arguments?.getString(ARG_PLATFORM) ?: PLATFORM_GOOGLE))
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroyView() {
        val view = web
        web = null
        view?.let {
            it.loadUrl("about:blank")
            it.clearHistory()
            it.removeAllViews()
            it.destroy()
        }
        super.onDestroyView()
    }

    private fun isMediaPage(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("youtube.com/watch") ||
            lower.contains("youtu.be/") ||
            lower.contains("youtube.com/shorts/") ||
            lower.contains("tiktok.com/") && lower.contains("/video/") ||
            lower.contains("instagram.com/reel") ||
            lower.contains("instagram.com/p/") ||
            lower.contains("instagram.com/tv/") ||
            lower.contains("facebook.com/watch") ||
            lower.contains("facebook.com/reel") ||
            lower.contains("/videos/")
    }

    private fun label(platform: String): String = when (platform) {
        PLATFORM_TIKTOK -> "TikTok"
        PLATFORM_FACEBOOK -> "Facebook"
        PLATFORM_INSTAGRAM -> "Instagram"
        else -> "Google"
    }

    companion object {
        private const val ARG_PLATFORM = "platform"
        private const val ARG_QUERY = "query"
        private const val PREFS = "web_sessions"

        const val PLATFORM_GOOGLE = "google"
        const val PLATFORM_TIKTOK = "tiktok"
        const val PLATFORM_FACEBOOK = "facebook"
        const val PLATFORM_INSTAGRAM = "instagram"

        fun newInstance(platform: String, query: String?): WebSearchFragment {
            val args = Bundle()
            args.putString(ARG_PLATFORM, platform)
            args.putString(ARG_QUERY, query)
            val fragment = WebSearchFragment()
            fragment.arguments = args
            return fragment
        }

        private fun loginUrl(platform: String): String = when (platform) {
            PLATFORM_TIKTOK -> "https://www.tiktok.com/login"
            PLATFORM_FACEBOOK -> "https://m.facebook.com/login.php"
            PLATFORM_INSTAGRAM -> "https://www.instagram.com/accounts/login/"
            else -> "https://accounts.google.com/ServiceLogin"
        }

        private fun homeUrl(platform: String): String = when (platform) {
            PLATFORM_TIKTOK -> "https://www.tiktok.com"
            PLATFORM_FACEBOOK -> "https://m.facebook.com"
            PLATFORM_INSTAGRAM -> "https://www.instagram.com"
            else -> "https://www.google.com"
        }

        private fun searchUrl(platform: String, query: String): String {
            val encoded = Uri.encode(query)
            return when (platform) {
                PLATFORM_TIKTOK -> "https://www.tiktok.com/search?q=$encoded"
                PLATFORM_FACEBOOK -> "https://m.facebook.com/search/videos/?q=$encoded"
                PLATFORM_INSTAGRAM ->
                    "https://www.instagram.com/explore/tags/" + encoded.replace("%20", "")
                else -> "https://www.google.com/search?q=$encoded"
            }
        }
    }
}
