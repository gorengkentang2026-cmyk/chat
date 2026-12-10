package com.omnichat.shared.storage

import com.omnichat.shared.model.ChatMessage
import com.omnichat.shared.model.MessageStatus
import com.omnichat.shared.model.TransportMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MessageStore {
    private val mutex = Mutex()
    private val messageList = mutableListOf<ChatMessage>()
    private val seenIds = HashSet<String>()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _pendingOutboxCount = MutableStateFlow(0)
    val pendingOutboxCount: StateFlow<Int> = _pendingOutboxCount.asStateFlow()

    suspend fun upsertMessage(message: ChatMessage) = mutex.withLock {
        val existingIndex = messageList.indexOfFirst { it.id == message.id }
        if (existingIndex >= 0) {
            messageList[existingIndex] = message
        } else if (seenIds.add(message.id)) {
            messageList.add(message)
            messageList.sortBy { it.timestampMillis }
        }
        publishLocked()
    }

    suspend fun upsertAll(messages: List<ChatMessage>) = mutex.withLock {
        var changed = false
        for (msg in messages) {
            val idx = messageList.indexOfFirst { it.id == msg.id }
            if (idx >= 0) {
                messageList[idx] = msg
                changed = true
            } else if (seenIds.add(msg.id)) {
                messageList.add(msg)
                changed = true
            }
        }
        if (changed) {
            messageList.sortBy { it.timestampMillis }
            publishLocked()
        }
    }

    suspend fun updateStatus(
        messageId: String,
        status: MessageStatus,
        transport: TransportMode? = null,
    ) = mutex.withLock {
        val idx = messageList.indexOfFirst { it.id == messageId }
        if (idx >= 0) {
            val current = messageList[idx]
            messageList[idx] = current.copy(
                status = status,
                transport = transport ?: current.transport,
            )
            publishLocked()
        }
    }

    suspend fun getPendingOutbox(senderId: String): List<ChatMessage> = mutex.withLock {
        messageList.filter {
            it.senderId == senderId &&
                (it.status == MessageStatus.PENDING_OFFLINE || it.status == MessageStatus.FAILED)
        }
    }

    private fun publishLocked() {
        val snapshot = messageList.toList()
        _messages.value = snapshot
        _pendingOutboxCount.value = snapshot.count {
            it.status == MessageStatus.PENDING_OFFLINE || it.status == MessageStatus.FAILED
        }
    }
}
