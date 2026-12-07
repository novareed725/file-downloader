package com.nova.filedownloader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Tiny image loader for search thumbnails (no extra dependency). */
object Thumbnails {

    private val cache = object : LruCache<String, Bitmap>(60) {}

    fun load(url: String, view: ImageView) {
        val cached = cache.get(url)
        if (cached != null) {
            view.setImageBitmap(cached)
            return
        }
        view.setImageResource(R.drawable.ic_play_box)
        view.tag = url
        thread {
            val bitmap = try {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                connection.setRequestProperty("User-Agent", "Mozilla/5.0")
                val bytes = connection.inputStream.use { it.readBytes() }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (e: Exception) {
                null
            }
            if (bitmap != null) {
                cache.put(url, bitmap)
                view.post {
                    if (view.tag == url) view.setImageBitmap(bitmap)
                }
            }
        }
    }
}
