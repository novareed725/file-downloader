package com.nova.filedownloader

import android.os.Environment
import java.io.File
import java.util.Locale

/** A status file found in WhatsApp's media folder. */
data class StatusFile(val file: File, val isVideo: Boolean)

/**
 * Looks for WhatsApp status files on the device. Encrypted statuses and locked
 * folders are reported as such instead of being shown as broken media.
 */
object StatusScanner {

    private val PACKAGES = listOf("com.whatsapp", "com.whatsapp.w4b")
    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp")
    private val VIDEO_EXT = setOf("mp4", "3gp", "mkv", "webm")
    private val ENCRYPTED_EXT = setOf("enc", "status", "crypt12", "crypt14", "crypt15")

    data class Result(
        val files: List<StatusFile>,
        val folders: Int,
        val encrypted: Boolean,
        val unreadable: Boolean
    )

    fun scan(): Result {
        val root = Environment.getExternalStorageDirectory()
        val out = mutableListOf<StatusFile>()
        var folders = 0
        var encryptedFiles = 0
        var unreadableFolders = 0

        for (pkg in PACKAGES) {
            val candidates = listOf(
                File(root, "Android/media/$pkg/WhatsApp/Media/.Statuses"),
                File(root, "$pkg/Media/.Statuses"),
                File(root, "WhatsApp/Media/.Statuses")
            )
            for (dir in candidates) {
                if (!dir.exists()) continue
                folders++
                if (!dir.canRead()) {
                    unreadableFolders++
                    continue
                }
                val children = dir.listFiles()
                if (children == null) {
                    unreadableFolders++
                    continue
                }
                for (child in children) {
                    if (!child.isFile) continue
                    val ext = child.extension.lowercase(Locale.US)
                    when {
                        ext in ENCRYPTED_EXT -> encryptedFiles++
                        ext in IMAGE_EXT && child.length() > 0 -> out.add(StatusFile(child, false))
                        ext in VIDEO_EXT && child.length() > 0 -> out.add(StatusFile(child, true))
                    }
                }
            }
        }

        val files = out.sortedByDescending { it.file.lastModified() }
        return Result(
            files = files,
            folders = folders,
            encrypted = files.isEmpty() && encryptedFiles > 0,
            unreadable = files.isEmpty() && unreadableFolders > 0
        )
    }
}
