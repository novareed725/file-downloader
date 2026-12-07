package com.nova.filedownloader

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLDecoder
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException

class DownloadResult(
    val name: String,
    val uriString: String,
    val displayPath: String,
    val size: Long
)

class DownloadException(message: String) : Exception(message)

/** The URL answered with a web page (HTML) instead of a file, so nothing was written. */
class HtmlPageException(val pageUrl: String) :
    Exception("الرابط ده صفحة ويب مش ملف مباشر، فمش هينفع أحفظه كملف")

object FileDownloader {

    private const val CONNECT_TIMEOUT_MS = 20000
    private const val READ_TIMEOUT_MS = 30000
    private const val BUFFER_SIZE = 64 * 1024
    private const val MAX_REDIRECTS = 5
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/122.0.0.0 Mobile Safari/537.36"

    /** Returns the trimmed URL when it is a usable http/https link, otherwise null. */
    fun normalizeUrl(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val lower = text.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        return try {
            val url = URL(text)
            if (url.host.isNullOrBlank()) null else text
        } catch (e: Exception) {
            null
        }
    }

    fun download(
        context: Context,
        rawUrl: String,
        cancelled: AtomicBoolean,
        preferredName: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        speedLimitBytesPerSecond: Int = 0,
        onProgress: (Long, Long) -> Unit
    ): DownloadResult {
        val url = normalizeUrl(rawUrl) ?: throw DownloadException("الرابط غير صالح")
        var connection: HttpURLConnection? = null
        var sink: Sink? = null
        try {
            val conn = open(url, cancelled, extraHeaders)
            connection = conn

            val code = conn.responseCode
            if (code < 200 || code > 299) {
                throw DownloadException(httpMessage(code))
            }

            val contentType = conn.contentType
            val finalUrl = conn.url?.toString() ?: url
            if (isWebPage(contentType)) {
                throw HtmlPageException(finalUrl)
            }
            val total = conn.contentLengthLong
            val fileName = preferredFileName(preferredName, contentType)
                ?: resolveFileName(conn, finalUrl, contentType)

            val target = openSink(context, fileName, contentType)
            sink = target

            onProgress(0L, total)
            val input = conn.inputStream
            val buffer = ByteArray(BUFFER_SIZE)
            var written = 0L
            var lastEmit = 0L
            val startedAt = System.currentTimeMillis()
            while (true) {
                if (cancelled.get()) throw DownloadException("اتلغى التحميل")
                val read = input.read(buffer)
                if (read < 0) break
                target.output.write(buffer, 0, read)
                written += read
                if (speedLimitBytesPerSecond > 0) {
                    val expectedMs = written * 1000L / speedLimitBytesPerSecond
                    val elapsedMs = System.currentTimeMillis() - startedAt
                    val sleep = expectedMs - elapsedMs
                    if (sleep > 0L) {
                        try {
                            Thread.sleep(sleep.coerceAtMost(500L))
                        } catch (e: InterruptedException) {
                            throw DownloadException("اتلغى التحميل")
                        }
                    }
                }
                val now = System.currentTimeMillis()
                if (now - lastEmit >= 150L) {
                    lastEmit = now
                    onProgress(written, total)
                }
            }
            target.output.flush()
            target.commit()
            onProgress(written, total)
            return DownloadResult(fileName, target.uriString, target.displayPath, written)
        } catch (e: DownloadException) {
            sink?.abort()
            throw e
        } catch (e: SocketTimeoutException) {
            sink?.abort()
            throw DownloadException("انتهت مهلة الاتصال بالسيرفر")
        } catch (e: UnknownHostException) {
            sink?.abort()
            throw DownloadException("مفيش اتصال بالإنترنت أو العنوان مش موجود")
        } catch (e: SSLException) {
            sink?.abort()
            throw DownloadException("مشكلة في الاتصال الآمن (SSL)")
        } catch (e: IOException) {
            sink?.abort()
            throw DownloadException("انقطع الاتصال أثناء التحميل")
        } finally {
            try {
                sink?.output?.close()
            } catch (e: Exception) {
                // ignore
            }
            connection?.disconnect()
        }
    }

    /** Copies an already-downloaded local file into the downloads collection. */
    fun importFile(
        context: Context,
        source: File,
        displayName: String,
        mimeType: String,
        cancelled: AtomicBoolean,
        onProgress: (Long, Long) -> Unit
    ): DownloadResult {
        val safeName = sanitize(displayName).ifEmpty { "media_" + System.currentTimeMillis() }
        val sink = openSink(context, safeName, mimeType)
        try {
            val total = source.length()
            val input = FileInputStream(source)
            try {
                val buffer = ByteArray(BUFFER_SIZE)
                var written = 0L
                var lastEmit = 0L
                onProgress(0L, total)
                while (true) {
                    if (cancelled.get()) throw DownloadException("اتلغى التحميل")
                    val read = input.read(buffer)
                    if (read < 0) break
                    sink.output.write(buffer, 0, read)
                    written += read
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 150L) {
                        lastEmit = now
                        onProgress(written, total)
                    }
                }
                sink.output.flush()
                sink.commit()
                onProgress(written, total)
                return DownloadResult(safeName, sink.uriString, sink.displayPath, written)
            } finally {
                try {
                    input.close()
                } catch (e: Exception) {
                    // ignore
                }
            }
        } catch (e: Exception) {
            sink.abort()
            throw e
        } finally {
            try {
                sink.output.close()
            } catch (e: Exception) {
                // ignore
            }
        }
    }

    private class Sink(
        val output: OutputStream,
        val uriString: String,
        val displayPath: String,
        private val doCommit: () -> Unit,
        private val doAbort: () -> Unit
    ) {
        fun commit() {
            doCommit()
        }

        fun abort() {
            doAbort()
        }
    }

    private fun open(
        url: String,
        cancelled: AtomicBoolean,
        extraHeaders: Map<String, String> = emptyMap()
    ): HttpURLConnection {
        var current = url
        var hops = 0
        while (hops <= MAX_REDIRECTS) {
            if (cancelled.get()) throw DownloadException("اتلغى التحميل")
            val parsed = URL(current)
            val conn = parsed.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", BROWSER_USER_AGENT)
            conn.setRequestProperty("Accept", "*/*")
            for ((name, value) in extraHeaders) {
                if (name.isNotBlank() && value.isNotBlank()) {
                    try {
                        conn.setRequestProperty(name, value)
                    } catch (e: Exception) {
                        // ignore a header the platform refuses
                    }
                }
            }

            val code = conn.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw DownloadException("السيرفر رجّع تحويل بدون عنوان")
                current = URL(parsed, location).toString()
                hops++
                continue
            }
            return conn
        }
        throw DownloadException("تحويلات كتير من السيرفر")
    }

    private fun openSink(context: Context, fileName: String, contentType: String?): Sink {
        val mime = if (contentType.isNullOrBlank()) {
            "application/octet-stream"
        } else {
            contentType.substringBefore(";").trim()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues()
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime)
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FileDownloader")
            values.put(MediaStore.MediaColumns.IS_PENDING, 1)

            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: throw DownloadException("مش قادر أعمل ملف في مجلد التنزيلات")
            val out = resolver.openOutputStream(uri)
                ?: throw DownloadException("مش قادر أفتح الملف للكتابة")

            return Sink(
                out,
                uri.toString(),
                "Download/FileDownloader/$fileName",
                {
                    val done = ContentValues()
                    done.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, done, null, null)
                },
                {
                    try {
                        resolver.delete(uri, null, null)
                    } catch (e: Exception) {
                        // ignore
                    }
                }
            )
        }

        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "FileDownloader"
        )
        if (!dir.exists() && !dir.mkdirs()) throw DownloadException("مش قادر أعمل مجلد التنزيلات")
        val file = uniqueFile(dir, fileName)
        val out = FileOutputStream(file)
        return Sink(
            out,
            Uri.fromFile(file).toString(),
            file.absolutePath,
            { },
            {
                try {
                    file.delete()
                } catch (e: Exception) {
                    // ignore
                }
            }
        )
    }

    private fun uniqueFile(dir: File, name: String): File {
        var file = File(dir, name)
        if (!file.exists()) return file
        val hasExtension = name.contains('.')
        val base = if (hasExtension) name.substringBeforeLast('.') else name
        val ext = if (hasExtension) "." + name.substringAfterLast('.') else ""
        var index = 1
        while (file.exists() && index < 1000) {
            file = File(dir, "$base ($index)$ext")
            index++
        }
        return file
    }

    private fun preferredFileName(preferredName: String?, contentType: String?): String? {
        val clean = sanitize(preferredName)
        if (clean.isEmpty()) return null
        if (clean.contains('.')) return clean
        val extension = extensionFor(contentType)
        return if (extension == null) clean else clean + extension
    }

    private fun resolveFileName(conn: HttpURLConnection, finalUrl: String, contentType: String?): String {
        var name: String? = null

        val disposition = conn.getHeaderField("Content-Disposition")
        if (!disposition.isNullOrBlank()) {
            val extended = Regex("filename\\*\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE).find(disposition)
            if (extended != null) {
                var value = extended.groupValues[1].trim().trim('"')
                val split = value.indexOf("''")
                if (split >= 0) {
                    val charset = value.substring(0, split).ifBlank { "UTF-8" }
                    val encoded = value.substring(split + 2)
                    value = try {
                        URLDecoder.decode(encoded, charset)
                    } catch (e: Exception) {
                        encoded
                    }
                }
                name = value
            } else {
                val plain = Regex("filename\\s*=\\s*(\"[^\"]*\"|[^;]+)", RegexOption.IGNORE_CASE).find(disposition)
                if (plain != null) {
                    name = plain.groupValues[1].trim().trim('"')
                }
            }
        }

        if (name.isNullOrBlank()) {
            name = try {
                val segment = Uri.parse(finalUrl).lastPathSegment
                if (segment.isNullOrBlank()) null else segment
            } catch (e: Exception) {
                null
            }
        }

        var clean = sanitize(name)
        if (clean.isEmpty()) {
            clean = "file_" + System.currentTimeMillis()
        }
        if (!clean.contains('.')) {
            val extension = extensionFor(contentType)
            if (extension != null) clean = clean + extension
        }
        return clean
    }

    private fun sanitize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var text = raw.trim()
        try {
            text = URLDecoder.decode(text, "UTF-8")
        } catch (e: Exception) {
            // keep as is
        }
        text = text.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]"), "_")
        text = text.trim().trim('.')
        if (text.length > 100) {
            val dot = text.lastIndexOf('.')
            if (dot in 1 until text.length - 1 && text.length - dot <= 10 && 100 - (text.length - dot) > 1) {
                text = text.substring(0, 100 - (text.length - dot)) + text.substring(dot)
            } else {
                text = text.substring(0, 100)
            }
        }
        return text
    }

    /** True for HTML/XHTML responses: those are web pages, never files to save. */
    fun isWebPage(contentType: String?): Boolean {
        val mime = contentType?.substringBefore(";")?.trim()?.lowercase(Locale.US) ?: return false
        return mime == "text/html" || mime == "application/xhtml+xml" || mime == "application/xhtml"
    }

    private fun extensionFor(contentType: String?): String? {
        val type = contentType?.substringBefore(";")?.trim()?.lowercase(Locale.US) ?: return null
        return when {
            type.contains("pdf") -> ".pdf"
            type.contains("zip") -> ".zip"
            type.contains("json") -> ".json"
            type.contains("html") -> ".html"
            type.contains("plain") -> ".txt"
            type.contains("jpeg") -> ".jpg"
            type.contains("png") -> ".png"
            type.contains("apk") -> ".apk"
            type.startsWith("image/") -> ".jpg"
            type.startsWith("video/") -> ".mp4"
            type.startsWith("audio/") -> ".mp3"
            else -> null
        }
    }

    private fun httpMessage(code: Int): String = when (code) {
        400 -> "طلب غير صحيح (400)"
        401 -> "الرابط محتاج تسجيل دخول (401)"
        403 -> "السيرفر رفض الوصول (403)"
        404 -> "الملف مش موجود على السيرفر (404)"
        408 -> "السيرفر ما ردّش في الوقت (408)"
        410 -> "الملف اتشال من السيرفر (410)"
        429 -> "طلبات كتير على السيرفر، جرّب بعد شوية (429)"
        in 500..599 -> "خطأ من السيرفر ($code)"
        else -> "السيرفر رجّع خطأ ($code)"
    }
}
