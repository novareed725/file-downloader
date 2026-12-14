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
    val headers: Map<String, String>,
    val estimated: Boolean = false
) {
    val hasVideo: Boolean get() = kind != MediaKind.AUDIO_ONLY
    val needsMerge: Boolean get() = kind == MediaKind.VIDEO_ONLY
}

data class ExtractResult(
    val title: String,
    val pageUrl: String,
    val options: List<MediaOption>,
    val defaultIndex: Int,
    val durationSeconds: Long = 0L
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

    private const val MAX_OPTIONS = 40

    private data class CachedResult(val result: ExtractResult, val at: Long)

    private val cache = object : LinkedHashMap<String, CachedResult>(8, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, CachedResult>?
        ): Boolean = size > 8
    }

    private const val CACHE_TTL_MS = 30 * 60 * 1000L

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

    /** ffmpeg is only needed for merging, so it loads on the first merge, not on every extraction. */
    private fun ensureFfmpeg(context: Context) {
        ensureReady(context)
        if (ffmpegReady) return
        synchronized(initLock) {
            if (ffmpegReady) return
            try {
                FFmpeg.getInstance().init(context.applicationContext)
                ffmpegReady = true
            } catch (e: Exception) {
                ffmpegReady = false
            }
        }
    }

    /** Called at app start so the engine is already unpacked when the first link arrives. */
    fun warmUp(context: Context) {
        try {
            ensureReady(context)
        } catch (e: Exception) {
            // retried on the first real extraction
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

    // ---------- keyword search ----------

    data class SearchItem(
        val id: String,
        val title: String,
        val durationSeconds: Long,
        val uploader: String,
        val pageUrl: String,
        val thumbnailUrl: String
    )

    /**
     * Keyword search through yt-dlp (ytsearch). YouTube is the only site with a
     * reliable search that needs no sign-in, so that is what this returns.
     */
    fun search(context: Context, query: String, count: Int): List<SearchItem> {
        ensureReady(context)
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val request = YoutubeDLRequest("ytsearch" + count.coerceIn(1, 40) + ":" + clean)
        request.addOption("--flat-playlist")
        request.addOption("--skip-download")
        request.addOption("--no-warnings")
        request.addOption("--ignore-errors")
        request.addOption(
            "--print",
            "%(id)s|::|%(title)s|::|%(duration)s|::|%(uploader)s|::|%(webpage_url)s"
        )
        val response = try {
            YoutubeDL.getInstance().execute(request) { _, _, _ -> }
        } catch (e: Exception) {
            throw ExtractionException(searchMessage(e))
        }
        val items = mutableListOf<SearchItem>()
        response.out?.lineSequence()?.forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || !line.contains("|::|")) return@forEach
            val parts = line.split("|::|")
            if (parts.size < 5) return@forEach
            val id = parts[0].trim()
            if (id.isEmpty() || id == "NA") return@forEach
            val title = parts[1].trim()
            val duration = parts[2].trim().toDoubleOrNull()?.toLong() ?: 0L
            val uploader = parts[3].trim().let { if (it == "NA") "" else it }
            val pageUrl = parts[4].trim().let {
                if (it.startsWith("http")) it else "https://www.youtube.com/watch?v=" + id
            }
            items.add(
                SearchItem(
                    id = id,
                    title = title,
                    durationSeconds = duration,
                    uploader = uploader,
                    pageUrl = pageUrl,
                    thumbnailUrl = "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg"
                )
            )
        }
        return items
    }

    private fun searchMessage(e: Exception): String {
        val raw = shortMessage(e)
        val lower = raw.lowercase(Locale.US)
        return when {
            lower.contains("sign in") || lower.contains("bot") ->
                "يوتيوب طلب تأكيد إنك مش بوت، فالبحث مش راضي يرجع نتايج. جرّب تاني بعد شوية"
            lower.isBlank() -> "البحث مش راضي يشتغل دلوقتي"
            else -> raw
        }
    }

    // ---------- listing ----------

    fun listOptions(context: Context, pageUrl: String): ExtractResult {
        ensureReady(context)

        synchronized(cache) { cache[pageUrl] }?.let { cached ->
            if (System.currentTimeMillis() - cached.at < CACHE_TTL_MS) return cached.result
        }

        val info: VideoInfo = try {
            YoutubeDL.getInstance().getInfo(fastInfoRequest(pageUrl))
        } catch (e: Exception) {
            // the shortcut can break on some videos: retry once with the plain request
            try {
                YoutubeDL.getInstance().getInfo(plainInfoRequest(pageUrl))
            } catch (e2: Exception) {
                throw ExtractionException(shortMessage(e2))
            }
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

        val duration: Long = if (info.duration > 0) info.duration.toLong() else 0L
        val videoPool = combined + videoOnly
        val options = mutableListOf<MediaOption>()
        val usedHeights = mutableSetOf<Int>()

        // one entry per resolution, highest first; a single file with sound wins ties
        for (format in dedupeByHeight(videoPool)) {
            addVideoOption(options, usedHeights, format, duration)
        }

        // every usable audio stream (the picker shows the best two up front)
        val audioPool = dedupeAudio(audioOnly)
            .sortedByDescending { if (it.abr > 0) it.abr else it.tbr }
        for (format in audioPool.take(4)) {
            val rate = if (format.abr > 0) " ~" + format.abr + "kbps" else ""
            options.add(
                toOption(
                    format,
                    MediaKind.AUDIO_ONLY,
                    "صوت فقط — " + extOf(format, "m4a") + rate,
                    duration
                )
            )
        }

        // a merged file also carries the audio track, so add its size in
        val bestAudioBytes = audioPool.maxByOrNull { scoreOf(it) }?.let { estimateBytes(it, duration) } ?: 0L
        if (bestAudioBytes > 0L) {
            for (index in options.indices) {
                val option = options[index]
                if (option.kind == MediaKind.VIDEO_ONLY && option.sizeBytes > 0L) {
                    options[index] = option.copy(sizeBytes = option.sizeBytes + bestAudioBytes)
                }
            }
        }

        if (options.isEmpty()) {
            val direct = bestDirectUrl(pageUrl)
            if (direct.isNullOrBlank()) {
                throw ExtractionException("مفيش تدفق مباشر متاح من الرابط ده")
            }
            val single = ExtractResult(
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
            synchronized(cache) {
                cache[pageUrl] = CachedResult(single, System.currentTimeMillis())
            }
            return single
        }

        val trimmed = options.take(MAX_OPTIONS)
        val result = ExtractResult(
            title = title,
            pageUrl = pageUrl,
            options = trimmed,
            defaultIndex = defaultIndexOf(trimmed),
            durationSeconds = duration
        )
        synchronized(cache) {
            cache[pageUrl] = CachedResult(result, System.currentTimeMillis())
        }
        return result
    }

    /**
     * Listing formats needs a real resolve, but two yt-dlp shortcuts cut the
     * slow part: skip the watch webpage and player config fetches, and skip the
     * extra format-availability check.
     */
    private fun fastInfoRequest(pageUrl: String): YoutubeDLRequest {
        val request = YoutubeDLRequest(pageUrl)
        request.addOption("--no-playlist")
        request.addOption("--no-warnings")
        request.addOption("--socket-timeout", "8")
        request.addOption("--retries", "1")
        request.addOption("--no-check-formats")
        request.addOption("--extractor-args", "youtube:player_skip=webpage,configs")
        return request
    }

    private fun plainInfoRequest(pageUrl: String): YoutubeDLRequest {
        val request = YoutubeDLRequest(pageUrl)
        request.addOption("--no-playlist")
        request.addOption("--no-warnings")
        request.addOption("--socket-timeout", "10")
        request.addOption("--retries", "1")
        return request
    }

    /** One entry per height; a single file with sound wins over a stream that needs merging. */
    private fun bestAtHeight(pool: List<VideoFormat>, height: Int?): VideoFormat? {
        val candidates = if (height == null) pool else pool.filter { it.height == height }
        return candidates.maxByOrNull { format ->
            val combinedBonus = if (classify(format) == MediaKind.COMBINED) 5_000_000_000L else 0L
            scoreOf(format) + combinedBonus
        }
    }

    private fun addVideoOption(
        options: MutableList<MediaOption>,
        usedHeights: MutableSet<Int>,
        format: VideoFormat?,
        durationSeconds: Long
    ) {
        if (format == null) return
        val kind = classify(format) ?: return
        val height = format.height
        if (height > 0 && !usedHeights.add(height)) return
        val label = if (kind == MediaKind.COMBINED) {
            "فيديو + صوت — " + qualityName(height) + " (" + extOf(format, "mp4") + ")"
        } else {
            "فيديو فقط — " + qualityName(height) + " (" + extOf(format, "mp4") + ")" +
                " · الصوت هيتدمج تلقائيًا"
        }
        options.add(toOption(format, kind, label, durationSeconds))
    }

    /** Real file size when yt-dlp reports one, otherwise bitrate x duration. */
    private fun estimateBytes(format: VideoFormat, durationSeconds: Long): Long {
        val reported = if (format.fileSize > 0) format.fileSize else format.fileSizeApproximate
        if (reported > 0) return reported
        val rateKbps = if (format.tbr > 0) format.tbr else format.abr
        if (rateKbps <= 0 || durationSeconds <= 0) return 0L
        return (rateKbps * 1000.0 / 8.0 * durationSeconds).toLong()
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

    private fun toOption(
        format: VideoFormat,
        kind: MediaKind,
        label: String,
        durationSeconds: Long = 0L
    ): MediaOption {
        val reported = if (format.fileSize > 0) format.fileSize else format.fileSizeApproximate
        val size = estimateBytes(format, durationSeconds)
        val estimated = reported <= 0 && size > 0
        return MediaOption(
            label = label,
            kind = kind,
            formatId = format.formatId ?: "",
            url = format.url ?: "",
            ext = extOf(format, if (kind == MediaKind.AUDIO_ONLY) "m4a" else "mp4").lowercase(Locale.US),
            height = format.height,
            audioBitrate = format.abr,
            sizeBytes = size,
            headers = format.httpHeaders ?: emptyMap(),
            estimated = estimated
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

    /**
     * Direct progressive stream (video with sound when possible) for the in-app
     * preview player.
     */
    fun previewStream(context: Context, pageUrl: String): String {
        ensureReady(context)
        val request = YoutubeDLRequest(pageUrl)
        request.addOption(
            "-f",
            "best[acodec!=none][vcodec!=none]/best[acodec!=none]/bestaudio/best"
        )
        request.addOption("-g")
        request.addOption("--no-playlist")
        request.addOption("--no-warnings")
        val response = try {
            YoutubeDL.getInstance().execute(request) { _, _, _ -> }
        } catch (e: Exception) {
            throw ExtractionException(shortMessage(e))
        }
        val url = response.out
            ?.lineSequence()
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("http") }
        return url ?: throw ExtractionException("مفيش مسار مباشر يتعرض منه الفيديو")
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
        ensureFfmpeg(context)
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
