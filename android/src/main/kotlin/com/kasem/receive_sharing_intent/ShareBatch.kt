package com.kasem.receive_sharing_intent

import java.io.File
import java.io.OutputStream

internal const val MISSING_ITEMS = "application/vnd.share.missing-items"
internal const val MISSING_PHOTOS = "application/vnd.share.missing-photos"

internal data class ShareItem(
    val path: String,
    val type: String,
    val mimeType: String? = null,
    val thumbnail: String? = null,
    val duration: Long? = null
) {
    companion object {
        const val IMAGE = "image"
        const val VIDEO = "video"
        const val FILE = "file"
        const val TEXT = "text"
        const val URL = "url"

        fun streamType(mime: String?) = when {
            mime?.startsWith("image/", ignoreCase = true) == true -> IMAGE
            mime?.startsWith("video/", ignoreCase = true) == true -> VIDEO
            else -> FILE
        }
    }
}

internal fun hasTextWithoutStream(stream: Any?, text: String?): Boolean =
    stream == null && !text.isNullOrEmpty()

internal fun <T> collectShares(
    streams: List<T>,
    caption: String?,
    imagesOnly: Boolean,
    read: (T, Int) -> ShareItem?
): List<ShareItem> {
    val items = streams.mapIndexedNotNullTo(mutableListOf()) { index, stream ->
        try {
            read(stream, index)
        } catch (_: Exception) {
            null
        }
    }
    val missing = streams.size - items.size
    if (!caption.isNullOrEmpty()) items.add(ShareItem(caption, ShareItem.TEXT, "text/plain"))
    if (missing > 0) {
        val marker = if (imagesOnly) MISSING_PHOTOS else MISSING_ITEMS
        items.add(ShareItem(missing.toString(), ShareItem.TEXT, marker))
    }
    return items
}

internal fun writeCacheFile(target: File, write: (OutputStream) -> Boolean): String? {
    var complete = false
    try {
        val written = target.outputStream().use(write)
        complete = written && target.length() > 0
        return if (complete) target.path else null
    } finally {
        if (!complete) target.delete()
    }
}
