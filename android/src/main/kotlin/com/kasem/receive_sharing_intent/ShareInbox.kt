package com.kasem.receive_sharing_intent

// Accessed on the main thread. Reserve the destination before starting any I/O.
internal class ShareInbox {
    enum class Kind { MEDIA, TEXT }

    class Ticket(val kind: Kind, val streaming: Boolean) {
        var value: String? = null
        val waiting = mutableListOf<(String?) -> Unit>()
        var discard: (() -> Unit)? = null

        fun finish(value: String?) {
            this.value = value
            val replies = waiting.toList()
            waiting.clear()
            if (replies.isNotEmpty()) discard = null
            replies.forEach { it(value) }
        }
    }

    private var latest: Ticket? = null
    private var initial: Ticket? = null
    private var lastRead: Ticket? = null
    private var hasRead = false

    fun begin(kind: Kind, streaming: Boolean): Ticket {
        val ticket = Ticket(kind, streaming)
        latest = ticket
        if (!streaming) {
            clearInitial()
            initial = ticket
        }
        return ticket
    }

    fun read(kind: Kind, reply: (String?) -> Unit) {
        val ticket = initial
        if (!hasRead || ticket?.kind == kind) {
            lastRead = ticket
            hasRead = true
        }
        if (ticket == null || ticket.kind != kind) {
            reply(null)
        } else if (ticket.value != null) {
            ticket.discard = null
            reply(ticket.value)
        } else {
            ticket.waiting.add(reply)
        }
    }

    fun complete(ticket: Ticket, value: String, sink: ((String) -> Unit)?, discard: () -> Unit) {
        if (ticket.streaming && sink != null) {
            sink(value)
            return
        }
        // A listener can disappear while a provider is still copying.
        if (ticket.streaming && ticket === latest) {
            clearInitial()
            initial = ticket
        }
        if (ticket === initial) {
            ticket.discard = discard
            ticket.finish(value)
        } else {
            discard()
        }
    }

    fun reset() {
        // A reset acknowledging a previous read must not erase a newer intent.
        if (!hasRead || lastRead === initial) clearInitial()
        hasRead = false
        lastRead = null
    }

    fun close() {
        latest = null
        clearInitial()
        lastRead = null
        hasRead = false
    }

    private fun clearInitial() {
        val old = initial ?: return
        initial = null
        if (old === latest) latest = null
        old.discard?.invoke()
        old.discard = null
        old.finish(null)
    }
}
