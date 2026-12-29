package com.kasem.receive_sharing_intent

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class ShareBatchTest {
    @Test fun streamTypesNeverTreatAPathAsText() {
        assertEquals(ShareItem.FILE, ShareItem.streamType("text/plain"))
        assertEquals(ShareItem.FILE, ShareItem.streamType("text/csv"))
        assertEquals(ShareItem.FILE, ShareItem.streamType(null))
        assertEquals(ShareItem.IMAGE, ShareItem.streamType("image/png"))
        assertEquals(ShareItem.VIDEO, ShareItem.streamType("video/mp4"))
    }

    @Test fun nullStreamIsTextOnlyWhenTextIsPresent() {
        val caption = "caption"
        assertTrue(hasTextWithoutStream(null, caption))
        assertFalse(hasTextWithoutStream("stream", caption))
        assertFalse(hasTextWithoutStream(null, ""))
        assertFalse(hasTextWithoutStream(null, null))
        val missing = collectShares(listOf(null), null, false) { _, _ -> null }
        assertEquals(ShareItem("1", ShareItem.TEXT, MISSING_ITEMS), missing.single())
    }

    @Test fun captionIsPreservedExactlyOnceAfterStreams() {
        val caption = "  first\nsecond  "
        for (paths in listOf(listOf("a"), listOf("a", "b", "a"))) {
            val items = collectShares(paths, caption, false) { path, _ ->
                ShareItem(path, ShareItem.FILE)
            }
            assertEquals(paths + caption, items.map { it.path })
            assertEquals(1, items.count { it.type == ShareItem.TEXT })
            assertEquals(caption, items.last().path)
        }
    }

    @Test fun unreadableItemsDoNotHideLaterStreams() {
        val items = collectShares(listOf("a", "b", "c", "d", "e"), "caption", false) { path, index ->
            when (index) {
                1 -> throw SecurityException()
                2 -> throw IOException()
                3 -> null
                else -> ShareItem(path, ShareItem.FILE)
            }
        }
        assertEquals(listOf("a", "e", "caption", "3"), items.map { it.path })
        assertEquals(MISSING_ITEMS, items.last().mimeType)
    }

    @Test fun allMissingPhotosStillProduceAMarker() {
        val items = collectShares(listOf(1, 2), "", true) { _, _ -> null }
        assertEquals(ShareItem("2", ShareItem.TEXT, MISSING_PHOTOS), items.single())
    }

    @Test fun partialAndEmptyCacheOutputsAreRemoved() {
        val file = File.createTempFile("share", ".tmp")
        try {
            assertThrows(IOException::class.java) {
                writeCacheFile(file) {
                    it.write(1)
                    throw IOException()
                }
            }
            assertFalse(file.exists())
            assertNull(writeCacheFile(file) { false })
            assertFalse(file.exists())
            assertNull(writeCacheFile(file) { true })
            assertFalse(file.exists())
            assertEquals(file.path, writeCacheFile(file) { it.write(1); true })
            assertEquals(1L, file.length())
        } finally {
            file.delete()
        }
    }
}
