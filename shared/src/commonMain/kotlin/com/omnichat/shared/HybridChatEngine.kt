package com.omnichat.shared

import com.omnichat.shared.model.ChatMessage
import com.omnichat.shared.model.ChatUiState
import com.omnichat.shared.model.MessageStatus
import com.omnichat.shared.model.NetworkStatus
import com.omnichat.shared.model.NetworkType
import com.omnichat.shared.model.TransportMode
import com.omnichat.shared.network.NetworkMonitor
import com.omnichat.shared.p2p.LocalP2PTransport
import com.omnichat.shared.storage.MessageStore
import com.omnichat.shared.transport.ChatWebSocketTransport
import com.omnichat.shared.transport.WebSocketChatClient
import com.omnichat.shared.util.Cancellable
import com.omnichat.shared.util.currentTimeMillis
import com.omnichat.shared.util.randomUuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Core hybrid chat orchestrator for all networks:
 * 1. Internet available (Wi-Fi / Cellular 4G/5G / Ethernet) -> WebSocketChatClient
 * 2. No internet or server unreachable, but local peers discovered -> LocalP2PTransport (LAN/Hotspot/Multipeer)
 * 3. Completely offline -> MessageStore outbox queue; auto-flushed when any transport becomes available.
 */
class HybridChatEngine(
    private val networkMonitor: NetworkMonitor,
    private val localP2P: LocalP2PTransport,
    private val store: MessageStore = MessageStore(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
    private val wsTransport: ChatWebSocketTransport = WebSocketChatClient(scope),
    initialUserId: String = "user-${randomUuid().take(6)}",
    initialUserName: String = "Pengguna",
    initialServerUrl: String = "ws://10.0.2.2:8080/ws/chat",
    initialRoomId: String = "global",
) {
    private val _uiState = MutableStateFlow(
        ChatUiState(
            currentUserId = initialUserId,
            currentUserName = initialUserName,
            roomId = initialRoomId,
            serverUrl = initialServerUrl,
        ),
    )
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var started = false

    fun start() {
        if (started) return
        started = true

        networkMonitor.start()
        val state = _uiState.value
        localP2P.start(state.currentUserId, state.currentUserName)
        wsTransport.connect(
            serverUrl = state.serverUrl,
            roomId = state.roomId,
            userId = state.currentUserId,
            userName = state.currentUserName,
        )

        observeConnectivityAndState()
        observeIncomingWebSocket()
        observeIncomingP2P()
    }

    fun stop() {
        started = false
        wsTransport.disconnect()
        localP2P.stop()
        networkMonitor.stop()
        scope.cancel()
    }

    fun updateProfileAndServer(userName: String, serverUrl: String, roomId: String) {
        val cleanName = userName.trim().ifEmpty { _uiState.value.currentUserName }
        val cleanUrl = serverUrl.trim().ifEmpty { _uiState.value.serverUrl }
        val cleanRoom = roomId.trim().ifEmpty { _uiState.value.roomId }

        _uiState.update {
            it.copy(
                currentUserName = cleanName,
                serverUrl = cleanUrl,
                roomId = cleanRoom,
            )
        }
        wsTransport.disconnect()
        wsTransport.connect(
            serverUrl = cleanUrl,
            roomId = cleanRoom,
            userId = _uiState.value.currentUserId,
            userName = cleanName,
        )
    }

    fun sendMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        val state = _uiState.value
        val msg = ChatMessage(
            id = randomUuid(),
            roomId = state.roomId,
            senderId = state.currentUserId,
            senderName = state.currentUserName,
            content = trimmed,
            timestampMillis = currentTimeMillis(),
            transport = state.activeMode,
            status = MessageStatus.PENDING_OFFLINE,
        )

        scope.launch {
            store.upsertMessage(msg)
            deliverMessage(msg)
        }
    }

    suspend fun flushOutbox() {
        val pending = store.getPendingOutbox(_uiState.value.currentUserId)
        for (msg in pending) {
            deliverMessage(msg)
        }
    }

    /**
     * Swift-friendly observer for iOS SwiftUI ViewModel.
     */
    fun observeState(onChange: (ChatUiState) -> Unit): Cancellable {
        val job = scope.launch {
            uiState.collect { onChange(it) }
        }
        return object : Cancellable {
            override fun cancel() {
                job.cancel()
            }
        }
    }

    private suspend fun deliverMessage(message: ChatMessage) {
        // Priority 1: Internet WebSocket
        if (wsTransport.isConnected.value) {
            store.updateStatus(message.id, MessageStatus.SENDING, TransportMode.INTERNET_WS)
            val sent = wsTransport.sendMessage(message.copy(transport = TransportMode.INTERNET_WS))
            if (sent) {
                store.updateStatus(message.id, MessageStatus.SENT, TransportMode.INTERNET_WS)
                return
            }
        }

        // Priority 2: Local P2P / LAN / Bluetooth Mesh when peers are nearby
        if (localP2P.discoveredPeers.value.isNotEmpty()) {
            store.updateStatus(message.id, MessageStatus.SENDING, TransportMode.LOCAL_P2P)
            val sentP2P = localP2P.sendToAllPeers(message.copy(transport = TransportMode.LOCAL_P2P))
            if (sentP2P) {
                store.updateStatus(message.id, MessageStatus.SENT, TransportMode.LOCAL_P2P)
                return
            }
        }

        // Priority 3: Keep queued offline; will auto-flush when network/peers appear
        store.updateStatus(message.id, MessageStatus.PENDING_OFFLINE, TransportMode.OFFLINE_QUEUE)
    }

    private fun observeConnectivityAndState() {
        scope.launch {
            combine(
                networkMonitor.networkType,
                networkMonitor.isInternetAvailable,
                wsTransport.isConnected,
                localP2P.discoveredPeers,
                store.messages,
                store.pendingOutboxCount,
            ) { values ->
                val netType = values[0] as NetworkType
                val hasInternet = values[1] as Boolean
                val wsConnected = values[2] as Boolean
                @Suppress("UNCHECKED_CAST")
                val peers = values[3] as List<com.omnichat.shared.model.PeerDevice>
                @Suppress("UNCHECKED_CAST")
                val messages = values[4] as List<ChatMessage>
                val pendingCount = values[5] as Int

                val activeMode = when {
                    wsConnected -> TransportMode.INTERNET_WS
                    peers.isNotEmpty() -> TransportMode.LOCAL_P2P
                    else -> TransportMode.OFFLINE_QUEUE
                }

                val effectiveType = when {
                    netType != NetworkType.OFFLINE -> netType
                    peers.isNotEmpty() -> NetworkType.LAN_P2P
                    else -> NetworkType.OFFLINE
                }

                val description = buildStatusDescription(effectiveType, wsConnected, peers.size)

                _uiState.update { current ->
                    current.copy(
                        networkStatus = NetworkStatus(
                            primaryType = effectiveType,
                            isInternetAvailable = hasInternet,
                            isWsConnected = wsConnected,
                            activePeersCount = peers.size,
                            description = description,
                        ),
                        messages = messages,
                        pendingOutboxCount = pendingCount,
                        nearbyPeers = peers,
                        activeMode = activeMode,
                    )
                }
                activeMode
            }.collect { activeMode ->
                if (activeMode != TransportMode.OFFLINE_QUEUE) {
                    flushOutbox()
                }
            }
        }
    }

    private fun observeIncomingWebSocket() {
        scope.launch {
            wsTransport.incomingPackets.collect { packet ->
                when (packet.type) {
                    "history" -> {
                        packet.messages?.let { store.upsertAll(it) }
                    }
                    "message" -> {
                        packet.message?.let { msg ->
                            store.upsertMessage(msg.copy(status = MessageStatus.DELIVERED))
                        }
                    }
                    "ack" -> {
                        packet.messageId?.let { id ->
                            store.updateStatus(id, MessageStatus.DELIVERED, TransportMode.INTERNET_WS)
                        }
                    }
                    "presence" -> {
                        _uiState.update {
                            it.copy(onlineUsers = packet.users.orEmpty())
                        }
                    }
                }
            }
        }
    }

    private fun observeIncomingP2P() {
        scope.launch {
            localP2P.incomingMessages.collect { msg ->
                store.upsertMessage(
                    msg.copy(
                        transport = TransportMode.LOCAL_P2P,
                        status = MessageStatus.DELIVERED,
                    ),
                )
            }
        }
    }

    private fun buildStatusDescription(
        type: NetworkType,
        wsConnected: Boolean,
        peerCount: Int,
    ): String {
        val netLabel = when (type) {
            NetworkType.WIFI -> "Wi-Fi"
            NetworkType.CELLULAR -> "Seluler (4G/5G)"
            NetworkType.ETHERNET -> "Ethernet"
            NetworkType.LAN_P2P -> "P2P Lokal"
            NetworkType.OFFLINE -> "Offline"
        }
        return when {
            wsConnected && peerCount > 0 -> "$netLabel • Server + $peerCount Peer P2P"
            wsConnected -> "$netLabel • Terhubung ke Server"
            peerCount > 0 -> "$netLabel • Mode P2P ($peerCount peer)"
            type != NetworkType.OFFLINE -> "$netLabel • Menyambungkan ulang..."
            else -> "Offline • Pesan diantrekan"
        }
    }
}
