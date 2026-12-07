package com.nova.filedownloader

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import java.util.Locale

data class MediaOption(
    val label: String,
    val url: String,
    val ext: String,
    val height: Int,
    val sizeBytes: Long,
    val audioOnly: Boolean,
    val headers: Map<String, String>
)

data class ExtractResult(val title: String, val options: List<MediaOption>)

class ExtractionException(message: String) : Exception(message)

/**
 * Media stream extraction for public pages, backed by yt-dlp (youtubedl-android).
 * It only resolves public, non-DRM streams and hands the direct link to the
 * normal download engine, so progress, cancellation and saving stay in one place.
 */
object StreamExtractor {

    private val initLock = Any()

    @Volatile
    private var ready = false

    private fun ensureReady(context: Context) {
        if (ready) return
        synchronized(initLock) {
            if (ready) return
            try {
                YoutubeDL.getInstance().init(context.applicationContext)
                ready = true
            } catch (e: Exception) {
                throw ExtractionException(
                    "محرك الاستخراج مش قادر يشتغل على الجهاز: " + shortMessage(e)
                )
            }
        }
    }

    fun listOptions(context: Context, pageUrl: String): ExtractResult {
        ensureReady(context)

        val info: VideoInfo = try {
            val request = YoutubeDLRequest(pageUrl)
            request.addOption("--no-playlist")
            request.addOption("--no-warnings")
            YoutubeDL.getInstance().getInfo(request)
        } catch (e: Exception) {
            throw ExtractionException(shortMessage(e))
        }

        val formats: List<VideoFormat> = info.formats ?: arrayListOf()
        val title = (info.title ?: info.fulltitle ?: "").trim()
        val options = mutableListOf<MediaOption>()

        for (format in formats) {
            val url = format.url ?: continue
            val ext = (format.ext ?: "").lowercase(Locale.US)
            val vcodec = format.vcodec ?: ""
            val acodec = format.acodec ?: ""
            val hasVideo = vcodec.isNotEmpty() && vcodec != "none"
            val hasAudio = acodec.isNotEmpty() && acodec != "none"
            // We ship no ffmpeg, so only offer streams that already carry both tracks,
            // plus audio-only streams. Video-only DASH streams would save without sound.
            if (!hasVideo && !hasAudio) continue
            if (hasVideo && !hasAudio) continue

            val size = if (format.fileSize > 0) format.fileSize else format.fileSizeApproximate
            val label = if (hasVideo && hasAudio) {
                "فيديو مع صوت - " + qualityName(format.height) +
                    " (" + ext.uppercase(Locale.US).ifEmpty { "MP4" } + ")"
            } else {
                val rate = if (format.abr > 0) " ~" + format.abr + "kbps" else ""
                "صوت فقط - " + ext.uppercase(Locale.US).ifEmpty { "M4A" } + rate
            }

            options.add(
                MediaOption(
                    label = label,
                    url = url,
                    ext = ext.ifEmpty { if (hasVideo) "mp4" else "m4a" },
                    height = format.height,
                    sizeBytes = size,
                    audioOnly = !hasVideo,
                    headers = format.httpHeaders ?: emptyMap()
                )
            )
        }

        val sorted = options
            .sortedWith(compareBy<MediaOption> { it.audioOnly }.thenByDescending { it.height })
            .distinctBy { it.label }

        if (sorted.isEmpty()) {
            val direct = bestDirectUrl(pageUrl)
            if (direct.isNullOrBlank()) {
                throw ExtractionException("مفيش تدفق مباشر متاح من الرابط ده")
            }
            return ExtractResult(
                title,
                listOf(
                    MediaOption(
                        "أفضل جودة متاحة",
                        direct,
                        "mp4",
                        0,
                        0L,
                        false,
                        emptyMap()
                    )
                )
            )
        }
        return ExtractResult(title, sorted)
    }

    private fun bestDirectUrl(pageUrl: String): String? {
        return try {
            val request = YoutubeDLRequest(pageUrl)
            request.addOption("-f", "best[acodec!=none][vcodec!=none]/best")
            request.addOption("-g")
            request.addOption("--no-playlist")
            request.addOption("--no-warnings")
            val response = YoutubeDL.getInstance().execute(request) { _, _, _ -> }
            response.out
                ?.lineSequence()
                ?.map { it.trim() }
                ?.firstOrNull { it.startsWith("http") }
        } catch (e: Exception) {
            null
        }
    }

    private fun qualityName(height: Int): String = when {
        height >= 2160 -> "4K"
        height >= 1440 -> "2K"
        height >= 1080 -> "1080p"
        height >= 720 -> "720p"
        height >= 480 -> "480p"
        height >= 360 -> "360p"
        height > 0 -> height.toString() + "p"
        else -> "جودة عادية"
    }

    private fun shortMessage(e: Exception): String {
        val raw = e.message
            ?.lineSequence()
            ?.map { it.trim() }
            ?.firstOrNull { it.isNotEmpty() && !it.startsWith("Traceback") }
            ?: "فشل الاستخراج من الرابط ده"
        val clean = raw.removePrefix("ERROR:").trim()
        return if (clean.length > 200) clean.substring(0, 200) else clean
    }
}
