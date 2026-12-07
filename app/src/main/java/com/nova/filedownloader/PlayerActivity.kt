package com.nova.filedownloader

import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity

/** Minimal full-screen player used for local files that the system has no app for. */
class PlayerActivity : AppCompatActivity() {

    private var video: VideoView? = null
    private var playButton: ImageButton? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        val uriString = intent.getStringExtra(EXTRA_URI)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val mime = intent.getStringExtra(EXTRA_MIME) ?: "video/*"
        val uri: Uri? = uriString?.let { Uri.parse(it) }

        findViewById<TextView>(R.id.tvPlayerTitle).text = title
        findViewById<View>(R.id.btnPlayerClose).setOnClickListener { finish() }

        val view = findViewById<VideoView>(R.id.videoView)
        video = view
        playButton = findViewById(R.id.btnPlayerPlay)
        playButton?.setOnClickListener { toggle() }

        if (uri == null) {
            finish()
            return
        }

        val controller = MediaController(this)
        controller.setAnchorView(view)
        view.setMediaController(controller)
        view.setVideoURI(uri)
        view.setOnPreparedListener { player: MediaPlayer ->
            player.setOnInfoListener { _, _, _ -> false }
            view.start()
            updatePlayIcon(true)
        }
        view.setOnCompletionListener { updatePlayIcon(false) }
        view.setOnErrorListener { _, _, _ ->
            findViewById<TextView>(R.id.tvPlayerTitle).text = getString(R.string.play_open_failed)
            true
        }
        view.requestFocus()
    }

    private fun toggle() {
        val view = video ?: return
        if (view.isPlaying) {
            view.pause()
            updatePlayIcon(false)
        } else {
            view.start()
            updatePlayIcon(true)
        }
    }

    private fun updatePlayIcon(playing: Boolean) {
        playButton?.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
    }

    override fun onPause() {
        super.onPause()
        video?.pause()
        updatePlayIcon(false)
    }

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_TITLE = "title"
        const val EXTRA_MIME = "mime"
    }
}
