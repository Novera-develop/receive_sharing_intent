package com.kasem.receive_sharing_intent

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.webkit.MimeTypeMap
import java.io.File
import java.util.UUID

object FileDirectory {
    fun getAbsolutePath(context: Context, uri: Uri): String? {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            return uri.path?.takeIf { File(it).run { isFile && canRead() && length() > 0 } }
        }
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null

        // Keep the original URI grant, including for document and cloud providers.
        var cursor: Cursor? = null
        val column = "_display_name"
        val projection = arrayOf(column)
        var targetFile: File? = null
        try {
            cursor = context.contentResolver.query(uri, projection, null, null, null)
            if (cursor != null && cursor.moveToFirst()) {
                val columnIndex = cursor.getColumnIndex(column)
                val fileName = if (columnIndex >= 0) cursor.getString(columnIndex) else null
                if (!fileName.isNullOrBlank()) {
                    // A provider name is a label, never a cache path.
                    val safeFileName = File(fileName).name.ifBlank { "shared-file" }
                    targetFile = File(
                            context.cacheDir,
                            "bfshare-${UUID.randomUUID()}-$safeFileName"
                    )
                }
            }
        } catch (_: Exception) {
            // Some providers do not expose a display name.
            targetFile = null
        } finally {
            cursor?.close()
        }

        if (targetFile == null) {
            val mimeType = context.contentResolver.getType(uri)
            val prefix = with(mimeType ?: "") {
                when {
                    startsWith("image") -> "IMG"
                    startsWith("video") -> "VID"
                    else -> "FILE"
                }
            }
            val extension = MimeTypeMap.getSingleton()
                    .getExtensionFromMimeType(mimeType)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { ".$it" }
                    ?: ""
            val logicalFileName = when (prefix) {
                "IMG" -> "shared-image$extension"
                "VID" -> "shared-video$extension"
                else -> "shared-file$extension"
            }
            targetFile = File(
                    context.cacheDir,
                    "bfshare-${UUID.randomUUID()}-$logicalFileName"
            )
        }

        return writeCacheFile(targetFile) { output ->
            context.contentResolver.openInputStream(uri)?.use { input ->
                input.copyTo(output) > 0
            } ?: false
        }
    }
}
