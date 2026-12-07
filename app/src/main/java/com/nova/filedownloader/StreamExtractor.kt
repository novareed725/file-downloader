package com.nova.filedownloader

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class MediaKind { COMBINED, VIDEO_ONLY, AUDIO_ONLY }

data class MediaOption(
    val label: String,
    val kind: MediaKind,
    val formatId: String,
    val url: String,
    val ext: String,
    val height: Int,
    val audioBitrate: Int,
    val sizeBytes: Long,
    val headers: Map<String, String>
) {
    val hasVideo: Boolean get() = kind != MediaKind.AUDIO_ONLY
    val needsMerge: Boolean get() = kind == MediaKind.VIDEO_ONLY
}

data class ExtractResult(
    val title: String,
    val pageUrl: String,
    val options: List<MediaOption>,
    val defaultIndex: Int
)

class ExtractionException(message: String) : Exception(message)

/**
 * Media stream extraction for public pages, backed by yt-dlp (youtubedl-android)
 * plus its bundled ffmpeg for merging separate video/audio streams.
 */
object StreamExtractor {

    private val initLock = Any()

    @Volatile
    private var ready = false

    @Volatile
    private var ffmpegReady = false

    @Volatile
    private var currentProcessId: String? = null

    private const val MAX_OPTIONS = 14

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
            try {
                FFmpeg.getInstance().init(context.applicationContext)
                ffmpegReady = true
            } catch (e: Exception) {
                ffmpegReady = false
            }
        }
    }

    fun cancelCurrent() {
        val id = currentProcessId ?: return
        try {
            YoutubeDL.getInstance().destroyProcessById(id)
        } catch (e: Exception) {
            // nothing to cancel
        }
    }

    // ---------- listing ----------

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

        val combined = mutableListOf<VideoFormat>()
        val videoOnly = mutableListOf<VideoFormat>()
        val audioOnly = mutableListOf<VideoFormat>()

        for (format in formats) {
            if (format.url.isNullOrBlank()) continue
            when (classify(format)) {
                MediaKind.COMBINED -> combined.add(format)
                MediaKind.VIDEO_ONLY -> videoOnly.add(format)
                MediaKind.AUDIO_ONLY -> audioOnly.add(format)
                null -> Unit
            }
        }

        val options = mutableListOf<MediaOption>()

        // merged files first: one entry per resolution
        for (format in dedupeByHeight(combined)) {
            options.add(
                toOption(
                    format,
                    MediaKind.COMBINED,
                    "فيديو + صوت — " + qualityName(format.height) + " (" + extOf(format, "mp4") + ")"
                )
            )
        }
        // video-only streams: offered with automatic audio merge
        for (format in dedupeByHeight(videoOnly)) {
            options.add(
                toOption(
                    format,
                    MediaKind.VIDEO_ONLY,
                    "فيديو فقط — " + qualityName(format.height) + " (" + extOf(format, "mp4") + ")" +
                        " · الصوت هيتدمج تلقائيًا"
                )
            )
        }
        // audio-only streams: keep the best couple
        for (format in dedupeAudio(audioOnly).take(2)) {
            val rate = if (format.abr > 0) " ~" + format.abr + "kbps" else ""
            options.add(
                toOption(
                    format,
                    MediaKind.AUDIO_ONLY,
                    "صوت فقط — " + extOf(format, "m4a") + rate
                )
            )
        }

        if (options.isEmpty()) {
            val direct = bestDirectUrl(pageUrl)
            if (direct.isNullOrBlank()) {
                throw ExtractionException("مفيش تدفق مباشر متاح من الرابط ده")
            }
            return ExtractResult(
                title = title,
                pageUrl = pageUrl,
                options = listOf(
                    MediaOption(
                        "أفضل جودة متاحة",
                        MediaKind.COMBINED,
                        "best",
                        direct,
                        "mp4",
                        0,
                        0,
                        0L,
                        emptyMap()
                    )
                ),
                defaultIndex = 0
            )
        }

        val trimmed = options.take(MAX_OPTIONS)
        return ExtractResult(
            title = title,
            pageUrl = pageUrl,
            options = trimmed,
            defaultIndex = defaultIndexOf(trimmed)
        )
    }

    /**
     * Sorts one extracted format by its tracks. When yt-dlp does not report codecs
     * (plain file links, e.g. archive.org), the extension and resolution decide.
     */
    private fun classify(format: VideoFormat): MediaKind? {
        val vcodec = (format.vcodec ?: "").lowercase(Locale.US)
        val acodec = (format.acodec ?: "").lowercase(Locale.US)
        val hasVideo = vcodec.isNotEmpty() && vcodec != "none"
        val hasAudio = acodec.isNotEmpty() && acodec != "none"
        if (hasVideo && hasAudio) return MediaKind.COMBINED
        if (hasVideo) return MediaKind.VIDEO_ONLY
        if (hasAudio) return MediaKind.AUDIO_ONLY

        val ext = (format.ext ?: "").lowercase(Locale.US)
        val note = (format.formatNote ?: "").lowercase(Locale.US)
        return when {
            format.height > 0 || format.width > 0 -> MediaKind.COMBINED
            ext in VIDEO_EXTENSIONS -> MediaKind.COMBINED
            ext in AUDIO_EXTENSIONS -> MediaKind.AUDIO_ONLY
            note.contains("audio") -> MediaKind.AUDIO_ONLY
            note.contains("video") -> MediaKind.COMBINED
            else -> null
        }
    }

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "avi", "flv", "ts", "m4v", "3gp", "ogv", "mpg", "mpeg", "wmv"
    )

    private val AUDIO_EXTENSIONS = setOf(
        "m4a", "mp3", "opus", "ogg", "aac", "flac", "wav", "weba", "oga"
    )

    /** Highest resolution that carries video (merged files win ties). */
    private fun defaultIndexOf(options: List<MediaOption>): Int {
        var bestIndex = 0
        var bestHeight = -1
        var bestIsCombined = false
        options.forEachIndexed { index, option ->
            if (!option.hasVideo) return@forEachIndexed
            val isCombined = option.kind == MediaKind.COMBINED
            val better = option.height > bestHeight ||
                (option.height == bestHeight && isCombined && !bestIsCombined)
            if (better) {
                bestIndex = index
                bestHeight = option.height
                bestIsCombined = isCombined
            }
        }
        return bestIndex
    }

    private fun dedupeByHeight(formats: List<VideoFormat>): List<VideoFormat> {
        val best = LinkedHashMap<Int, VideoFormat>()
        for (format in formats) {
            val height = if (format.height > 0) format.height else 0
            val current = best[height]
            if (current == null || scoreOf(format) > scoreOf(current)) {
                best[height] = format
            }
        }
        return best.values.sortedByDescending { it.height }
    }

    private fun dedupeAudio(formats: List<VideoFormat>): List<VideoFormat> {
        val best = LinkedHashMap<String, VideoFormat>()
        for (format in formats) {
            val ext = extOf(format, "audio").lowercase(Locale.US)
            val current = best[ext]
            if (current == null || scoreOf(format) > scoreOf(current)) {
                best[ext] = format
            }
        }
        return best.values.sortedByDescending { it.abr }
    }

    /** Prefer higher bitrate, then mp4 (plays everywhere), then bigger known size. */
    private fun scoreOf(format: VideoFormat): Long {
        val bitrate = if (format.tbr > 0) format.tbr else format.abr
        val mp4Bonus = if (extOf(format, "").equals("mp4", true)) 1_000_000L else 0L
        val size = if (format.fileSize > 0) format.fileSize else format.fileSizeApproximate
        return mp4Bonus + bitrate.toLong() * 1000L + (size / 1024L)
    }

    private fun toOption(format: VideoFormat, kind: MediaKind, label: String): MediaOption {
        val size = if (format.fileSize > 0) format.fileSize else format.fileSizeApproximate
        return MediaOption(
            label = label,
            kind = kind,
            formatId = format.formatId ?: "",
            url = format.url ?: "",
            ext = extOf(format, if (kind == MediaKind.AUDIO_ONLY) "m4a" else "mp4").lowercase(Locale.US),
            height = format.height,
            audioBitrate = format.abr,
            sizeBytes = size,
            headers = format.httpHeaders ?: emptyMap()
        )
    }

    private fun extOf(format: VideoFormat, fallback: String): String {
        val ext = format.ext ?: ""
        return if (ext.isBlank()) fallback else ext.uppercase(Locale.US)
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

    // ---------- downloading with merge ----------

    /**
     * Downloads the chosen video-only stream plus the best audio and merges them
     * with the bundled ffmpeg. Returns the finished file inside a temp folder;
     * the caller imports it into Downloads and deletes the folder.
     */
    fun downloadMerged(
        context: Context,
        pageUrl: String,
        formatId: String,
        cancelled: AtomicBoolean,
        onProgress: (Float, Long) -> Unit
    ): File {
        ensureReady(context)
        if (!ffmpegReady) {
            throw ExtractionException("أداة الدمج (ffmpeg) مش اشتغلت على الجهاز، فمش هقدر أدمج الصوت مع الفيديو")
        }
        if (formatId.isBlank()) {
            throw ExtractionException("الصيغة المختارة مش متاحة للدمج")
        }

        val base = context.getExternalFilesDir(null) ?: context.filesDir
        val work = File(File(base, "media"), "tmp_" + System.currentTimeMillis())
        if (!work.exists() && !work.mkdirs()) {
            throw ExtractionException("مش قادر أجهّز مجلد مؤقت للدمج")
        }

        val processId = "merge-" + System.currentTimeMillis()
        currentProcessId = processId
        try {
            val request = YoutubeDLRequest(pageUrl)
            request.addOption("-f", formatId + "+bestaudio/" + formatId + "/best")
            request.addOption("--no-playlist")
            request.addOption("--no-warnings")
            request.addOption("--no-mtime")
            request.addOption("--merge-output-format", "mp4")
            request.addOption("-o", File(work, "media.%(ext)s").absolutePath)

            YoutubeDL.getInstance().execute(request, processId) { progress, eta, _ ->
                onProgress(progress, eta)
            }

            if (cancelled.get()) throw ExtractionException("اتلغى التحميل")

            val produced = work.listFiles()
                ?.filter { it.isFile && it.length() > 0 && !it.name.endsWith(".part") }
                .orEmpty()
            val result = produced.maxByOrNull { it.length() }
                ?: throw ExtractionException("الدمج مكتملش — مفيش ملف ناتج")

            for (file in produced) {
                if (file.absolutePath != result.absolutePath) file.delete()
            }
            return result
        } catch (e: ExtractionException) {
            work.deleteRecursively()
            throw e
        } catch (e: Exception) {
            work.deleteRecursively()
            throw ExtractionException(mergeErrorMessage(e))
        } finally {
            currentProcessId = null
        }
    }

    private fun mergeErrorMessage(e: Exception): String {
        val raw = shortMessage(e)
        return if (raw.isBlank()) "فشل تحميل أو دمج المسار المختار" else "فشل التحميل/الدمج: " + raw
    }

    private fun shortMessage(e: Exception): String {
        val raw = e.message
            ?.lineSequence()
            ?.map { it.trim() }
            ?.firstOrNull { it.isNotEmpty() && !it.startsWith("Traceback") }
            ?: ""
        val clean = raw.removePrefix("ERROR:").trim()
        val friendly = friendlyError(clean)
        return if (friendly.length > 200) friendly.substring(0, 200) else friendly
    }

    /** Turns the most common yt-dlp failures into something readable in Arabic. */
    private fun friendlyError(message: String): String {
        val lower = message.lowercase(Locale.US)
        return when {
            lower.contains("sign in to confirm") || lower.contains("not a bot") ->
                "الموقع طلب تسجيل دخول للتحقق إنك مش بوت. جرّب تاني بعد شوية أو من شبكة تانية"
            lower.contains("private video") || lower.contains("this video is private") ->
                "المحتوى ده خاص مش متاح للتحميل"
            lower.contains("video unavailable") || lower.contains("not available") ->
                "المحتوى مش متاح من الرابط ده"
            lower.contains("unsupported url") ->
                "الموقع ده مش مدعوم للاستخراج"
            lower.contains("requested format is not available") ->
                "الصيغة المطلوبة مش متاحة"
            lower.contains("timed out") || lower.contains("timeout") ->
                "انتهت مهلة الاتصال بالسيرفر"
            message.isBlank() -> "فشل الاستخراج من الرابط ده"
            else -> message
        }
    }
}

/** File name used for an extracted download: title + quality + extension. */
fun mediaFileName(title: String, option: MediaOption): String {
    val base = title.ifBlank { "media" }.trim()
    val quality = when {
        option.kind == MediaKind.AUDIO_ONLY -> " [صوت]"
        option.height > 0 -> " [" + option.height + "p]"
        else -> ""
    }
    val extension = when {
        option.needsMerge -> "mp4"
        option.ext.isNotBlank() -> option.ext
        option.kind == MediaKind.AUDIO_ONLY -> "m4a"
        else -> "mp4"
    }
    return base + quality + "." + extension
}
