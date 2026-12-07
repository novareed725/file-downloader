package com.nova.filedownloader

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Small helpers behind the settings rows that really do something. */
object LibraryTools {

    /** Adds files that exist in the download folder but are missing from the library list. */
    fun restoreMissing(context: Context): Int {
        val store = HistoryStore(context)
        val known = store.load().map { it.name }.toMutableSet()
        var added = 0

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED
            )
            val selection = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?"
            val args = arrayOf("Download/FileDownloader%")
            try {
                context.contentResolver.query(collection, projection, selection, args, null)?.use { cursor ->
                    val idIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                    val dateIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameIndex) ?: continue
                        if (known.contains(name)) continue
                        val id = cursor.getLong(idIndex)
                        val uri = ContentUris.withAppendedId(collection, id)
                        store.add(
                            HistoryItem(
                                name,
                                uri.toString(),
                                "Download/FileDownloader/" + name,
                                cursor.getLong(sizeIndex),
                                cursor.getLong(dateIndex) * 1000L
                            )
                        )
                        known.add(name)
                        added++
                    }
                }
            } catch (e: Exception) {
                // ignore a failed scan
            }
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "FileDownloader"
            )
            dir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                if (known.contains(file.name)) return@forEach
                store.add(
                    HistoryItem(
                        file.name,
                        Uri.fromFile(file).toString(),
                        file.absolutePath,
                        file.length(),
                        file.lastModified()
                    )
                )
                known.add(file.name)
                added++
            }
        }
        return added
    }

    /** Removes leftover temp/partial files from interrupted merges. */
    fun cleanJunk(context: Context): Int {
        var removed = 0
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        val media = File(base, "media")
        if (media.exists()) {
            media.listFiles()?.forEach { child ->
                if (child.isDirectory) {
                    if (child.name.startsWith("tmp_")) {
                        removed += countFiles(child)
                        child.deleteRecursively()
                    }
                } else if (child.name.endsWith(".part") || child.length() == 0L) {
                    if (child.delete()) removed++
                }
            }
        }
        return removed
    }

    private fun countFiles(dir: File): Int {
        var count = 0
        dir.listFiles()?.forEach { if (it.isFile) count++ }
        return count
    }

    fun downloadsBySize(context: Context): List<HistoryItem> =
        HistoryStore(context).load().sortedByDescending { it.size }

    fun deleteFile(context: Context, item: HistoryItem): Boolean {
        val deleted = try {
            val uri = Uri.parse(item.uri)
            if (uri.scheme == "content") {
                context.contentResolver.delete(uri, null, null) > 0
            } else {
                val path = uri.path
                if (path == null) false else File(path).delete()
            }
        } catch (e: Exception) {
            false
        }
        HistoryStore(context).remove(item)
        return deleted
    }
}
