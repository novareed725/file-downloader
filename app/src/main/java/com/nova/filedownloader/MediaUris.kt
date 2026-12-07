package com.nova.filedownloader

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

object MediaUris {

    fun resolve(context: Context, item: HistoryItem): Uri? {
        val parsed = Uri.parse(item.uri)
        if (parsed.scheme == "file") {
            val path = parsed.path ?: return null
            val file = File(path)
            if (!file.exists()) return null
            return try {
                FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            } catch (e: Exception) {
                null
            }
        }
        return parsed
    }

    fun mimeOf(context: Context, uri: Uri, name: String): String {
        val fromProvider = context.contentResolver.getType(uri)
        if (fromProvider != null && fromProvider != "application/octet-stream") return fromProvider
        val extension = name.substringAfterLast('.', "").lowercase(Locale.US)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "*/*"
    }
}
