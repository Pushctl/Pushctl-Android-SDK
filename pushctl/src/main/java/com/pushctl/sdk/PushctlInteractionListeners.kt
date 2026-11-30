package com.pushctl.sdk

internal class PushctlInteractionListeners<Event, Listener>(private val deliver: (Listener, Event) -> Unit) {
    private val listeners = linkedSetOf<Listener>()
    private val pending = ArrayDeque<Event>()

    fun add(listener: Listener): Boolean {
        val events = synchronized(this) {
            if (!listeners.add(listener)) return false
            pending.toList().also { pending.clear() }
        }
        events.forEach { deliver(listener, it) }
        return true
    }

    @Synchronized
    fun remove(listener: Listener): Boolean = listeners.remove(listener)

    fun emit(event: Event) {
        val recipients = synchronized(this) {
            if (listeners.isEmpty()) {
                if (pending.size == PENDING_LIMIT) pending.removeFirst()
                pending.addLast(event)
                return
            }
            listeners.toList()
        }
        recipients.forEach { deliver(it, event) }
    }

    private companion object {
        const val PENDING_LIMIT = 32
    }
}
