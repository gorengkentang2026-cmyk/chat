package com.omnichat.shared.model

import kotlinx.serialization.Serializable

@Serializable
enum class NetworkType {
    WIFI,
    CELLULAR,
    ETHERNET,
    LAN_P2P,
    OFFLINE,
}

@Serializable
enum class TransportMode {
    INTERNET_WS,
    LOCAL_P2P,
    OFFLINE_QUEUE,
}

@Serializable
enum class MessageStatus {
    PENDING_OFFLINE,
    SENDING,
    SENT,
    DELIVERED,
    FAILED,
}

@Serializable
data class ChatMessage(
    val id: String,
    val roomId: String,
    val senderId: String,
    val senderName: String,
    val content: String,
    val timestampMillis: Long,
    val transport: TransportMode = TransportMode.INTERNET_WS,
    val status: MessageStatus = MessageStatus.PENDING_OFFLINE,
)

@Serializable
data class PeerDevice(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val transportLabel: String = "LAN / P2P",
)

@Serializable
data class NetworkStatus(
    val primaryType: NetworkType = NetworkType.OFFLINE,
    val isInternetAvailable: Boolean = false,
    val isWsConnected: Boolean = false,
    val activePeersCount: Int = 0,
    val description: String = "Offline",
)

@Serializable
data class ChatPacket(
    val type: String,
    val message: ChatMessage? = null,
    val messages: List<ChatMessage>? = null,
    val messageId: String? = null,
    val roomId: String? = null,
    val onlineCount: Int? = null,
    val users: List<String>? = null,
)

data class ChatUiState(
    val currentUserId: String = "",
    val currentUserName: String = "",
    val roomId: String = "global",
    val serverUrl: String = "ws://10.0.2.2:8080/ws/chat",
    val networkStatus: NetworkStatus = NetworkStatus(),
    val messages: List<ChatMessage> = emptyList(),
    val pendingOutboxCount: Int = 0,
    val nearbyPeers: List<PeerDevice> = emptyList(),
    val onlineUsers: List<String> = emptyList(),
    val activeMode: TransportMode = TransportMode.OFFLINE_QUEUE,
)
