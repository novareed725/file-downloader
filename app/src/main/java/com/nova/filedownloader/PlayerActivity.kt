package com.nova.filedownloader

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlin.concurrent.thread

/**
 * In-app player: plays a downloaded file, or previews a link straight from the
 * direct stream yt-dlp resolves (progressive, with sound).
 */
class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private var status: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        status = findViewById(R.id.tvPlayerStatus)
        findViewById<TextView>(R.id.tvPlayerTitle).text =
            intent.getStringExtra(EXTRA_TITLE).orEmpty()
        findViewById<View>(R.id.btnPlayerClose).setOnClickListener { finish() }

        val localUri = intent.getStringExtra(EXTRA_URI)
        val pageUrl = intent.getStringExtra(EXTRA_PAGE_URL)
        when {
            localUri != null -> play(Uri.parse(localUri), emptyMap())
            pageUrl != null -> preparePreview(pageUrl)
            else -> showStatus(getString(R.string.play_open_failed))
        }
    }

    private fun preparePreview(pageUrl: String) {
        showStatus(getString(R.string.player_preparing))
        thread {
            val direct = try {
                StreamExtractor.previewStream(applicationContext, pageUrl)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (direct == null) {
                    showStatus(getString(R.string.player_preview_unavailable))
                } else {
                    hideStatus()
                    play(
                        Uri.parse(direct),
                        mapOf("Referer" to pageUrl, "User-Agent" to BROWSER_USER_AGENT)
                    )
                }
            }
        }
    }

    private fun play(uri: Uri, headers: Map<String, String>) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(BROWSER_USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
        if (headers.isNotEmpty()) httpFactory.setDefaultRequestProperties(headers)
        val dataSource = DefaultDataSource.Factory(this, httpFactory)
        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .build()
        player = exo

        findViewById<PlayerView>(R.id.playerView).player = exo
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                showStatus(getString(R.string.player_preview_unavailable))
            }
        })
        exo.setMediaItem(MediaItem.fromUri(uri))
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun showStatus(text: String) {
        status?.text = text
        status?.visibility = View.VISIBLE
    }

    private fun hideStatus() {
        status?.visibility = View.GONE
    }

    override fun onStop() {
        super.onStop()
        // a preview must not keep downloading in the background
        releasePlayer()
    }

    private fun releasePlayer() {
        player?.let {
            it.stop()
            it.release()
        }
        player = null
        findViewById<PlayerView>(R.id.playerView).player = null
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_PAGE_URL = "page_url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_MIME = "mime"

        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Mobile Safari/537.36"

        fun localIntent(context: Context, uri: Uri, title: String): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_URI, uri.toString())
                .putExtra(EXTRA_TITLE, title)

        fun previewIntent(context: Context, pageUrl: String, title: String): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_PAGE_URL, pageUrl)
                .putExtra(EXTRA_TITLE, title)
    }
}
