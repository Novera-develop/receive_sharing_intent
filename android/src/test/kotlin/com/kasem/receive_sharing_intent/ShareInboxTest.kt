package com.kasem.receive_sharing_intent

import com.kasem.receive_sharing_intent.ShareInbox.Kind.MEDIA
import com.kasem.receive_sharing_intent.ShareInbox.Kind.TEXT
import org.junit.Assert.*
import org.junit.Test

class ShareInboxTest {
    private val inbox = ShareInbox()
    private val values = mutableListOf<String?>()
    private val reply: (String?) -> Unit = { values.add(it) }
    private var discarded = 0

    @Test fun pendingReadWaitsAndDoesNotAlsoStream() {
        val ticket = inbox.begin(MEDIA, false)
        inbox.read(MEDIA, reply)
        inbox.read(MEDIA, reply)
        assertTrue(values.isEmpty())
        inbox.complete(ticket, "one", reply) { discarded++ }
        inbox.reset()
        inbox.read(MEDIA, reply)
        assertEquals(listOf("one", "one", null), values)
        assertEquals(0, discarded)
    }

    @Test fun resetAfterReadKeepsNewerShare() {
        val first = inbox.begin(MEDIA, false)
        inbox.complete(first, "old", null) { discarded++ }
        inbox.read(MEDIA, reply)
        val next = inbox.begin(MEDIA, false)
        inbox.reset()
        inbox.read(MEDIA, reply)
        inbox.complete(next, "new", null) { discarded++ }
        assertEquals(listOf("old", "new"), values)
        assertEquals(0, discarded)
    }

    @Test fun resetBeforeCompletionClearsWaitersAndDiscardsLateResult() {
        val first = inbox.begin(MEDIA, false)
        inbox.read(MEDIA, reply)
        inbox.reset()
        val next = inbox.begin(TEXT, false)
        inbox.complete(next, "new", null) { discarded++ }
        inbox.complete(first, "old", reply) { discarded++ }
        inbox.read(TEXT, reply)
        assertEquals(listOf(null, "new"), values)
        assertEquals(1, discarded)
    }

    @Test fun replacingPendingShareCannotEraseNewerText() {
        val first = inbox.begin(MEDIA, false)
        inbox.read(MEDIA, reply)
        val next = inbox.begin(TEXT, false)
        inbox.complete(next, "new", null) { discarded++ }
        inbox.complete(first, "old", null) { discarded++ }
        inbox.reset()
        inbox.read(TEXT, reply)
        assertEquals(listOf(null, "new"), values)
        assertEquals(1, discarded)
    }

    @Test fun initialAndStreamingSharesAreSeparate() {
        val initial = inbox.begin(MEDIA, false)
        inbox.read(MEDIA, reply)
        val stream = inbox.begin(MEDIA, true)
        inbox.complete(initial, "initial", reply) { discarded++ }
        inbox.reset()
        inbox.complete(stream, "stream", reply) { discarded++ }
        inbox.read(MEDIA, reply)
        assertEquals(listOf("initial", "stream", null), values)
        assertEquals(0, discarded)
    }

    @Test fun listenerLossKeepsOnlyTheNewestUndeliveredResult() {
        val first = inbox.begin(MEDIA, true)
        val second = inbox.begin(MEDIA, true)
        inbox.complete(first, "first", null) { discarded++ }
        inbox.complete(second, "second", null) { discarded++ }
        inbox.read(MEDIA, reply)
        assertEquals(listOf("second"), values)
        assertEquals(1, discarded)
    }

    @Test fun detachingDoesNotReviveAnInFlightStream() {
        val streaming = inbox.begin(MEDIA, true)
        inbox.close()
        inbox.complete(streaming, "old", null) { discarded++ }
        inbox.read(MEDIA, reply)
        assertEquals(listOf(null), values)
        assertEquals(1, discarded)
    }

    @Test fun onlyUnclaimedCopiesAreDiscarded() {
        val initial = inbox.begin(MEDIA, false)
        inbox.complete(initial, "first", null) { discarded++ }
        val second = inbox.begin(MEDIA, false)
        inbox.complete(second, "second", null) { discarded++ }
        inbox.read(MEDIA, reply)
        inbox.close()
        assertEquals(listOf("second"), values)
        assertEquals(1, discarded)
    }
}
