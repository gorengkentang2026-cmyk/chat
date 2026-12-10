package com.omnichat.server

import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

@Serializable
data class WireMessage(
    val id: String,
    val roomId: String,
    val senderId: String,
    val senderName: String,
    val content: String,
    val timestampMillis: Long,
    val transport: String = "INTERNET_WS",
    val status: String = "SENT",
)

@Serializable
data class WirePacket(
    val type: String,
    val message: WireMessage? = null,
    val messages: List<WireMessage>? = null,
    val messageId: String? = null,
    val roomId: String? = null,
    val onlineCount: Int? = null,
    val users: List<String>? = null,
)

data class ConnectedClient(
    val userId: String,
    val userName: String,
    val roomId: String,
    val session: WebSocketSession,
)

class ChatRoomManager(
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val maxHistoryPerRoom: Int = 100,
) {
    private val rooms = ConcurrentHashMap<String, CopyOnWriteArrayList<ConnectedClient>>()
    private val history = ConcurrentHashMap<String, CopyOnWriteArrayList<WireMessage>>()

    val totalConnections: Int
        get() = rooms.values.sumOf { it.size }

    suspend fun join(client: ConnectedClient) {
        val clients = rooms.computeIfAbsent(client.roomId) { CopyOnWriteArrayList() }
        clients.add(client)

        val recent = history[client.roomId]?.toList().orEmpty()
        if (recent.isNotEmpty()) {
            sendPacket(client, WirePacket(type = "history", messages = recent))
        }
        broadcastPresence(client.roomId)
    }

    suspend fun leave(client: ConnectedClient) {
        rooms[client.roomId]?.remove(client)
        broadcastPresence(client.roomId)
    }

    suspend fun broadcastMessage(sender: ConnectedClient, message: WireMessage) {
        val normalized = message.copy(status = "DELIVERED")
        val roomHistory = history.computeIfAbsent(sender.roomId) { CopyOnWriteArrayList() }
        if (roomHistory.none { it.id == normalized.id }) {
            roomHistory.add(normalized)
            while (roomHistory.size > maxHistoryPerRoom) {
                roomHistory.removeAt(0)
            }
        }

        // Send ACK back to sender immediately
        sendPacket(
            sender,
            WirePacket(type = "ack", messageId = normalized.id, roomId = sender.roomId),
        )

        val packet = WirePacket(type = "message", message = normalized)
        val clients = rooms[sender.roomId].orEmpty()
        for (client in clients) {
            if (client.userId != sender.userId) {
                sendPacket(client, packet)
            }
        }
    }

    private suspend fun broadcastPresence(roomId: String) {
        val clients = rooms[roomId].orEmpty()
        val users = clients.map { it.userName }.distinct()
        val packet = WirePacket(
            type = "presence",
            roomId = roomId,
            onlineCount = clients.size,
            users = users,
        )
        for (client in clients) {
            sendPacket(client, packet)
        }
    }

    suspend fun sendPong(client: ConnectedClient) {
        sendPacket(client, WirePacket(type = "pong"))
    }

    private suspend fun sendPacket(client: ConnectedClient, packet: WirePacket) {
        runCatching {
            client.session.send(Frame.Text(json.encodeToString(packet)))
        }
    }
}
