package com.omnichat.shared.transport

import com.omnichat.shared.model.ChatMessage
import com.omnichat.shared.model.ChatPacket
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.http.encodeURLParameter
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.min

interface ChatWebSocketTransport {
    val isConnected: StateFlow<Boolean>
    val incomingPackets: SharedFlow<ChatPacket>
    fun connect(serverUrl: String, roomId: String, userId: String, userName: String)
    fun disconnect()
    suspend fun sendMessage(message: ChatMessage): Boolean
}

class WebSocketChatClient(
    private val scope: CoroutineScope,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : ChatWebSocketTransport {
    private val httpClient = HttpClient {
        install(WebSockets) {
            pingIntervalMillis = 15_000L
        }
    }

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<ChatPacket>(extraBufferCapacity = 64)
    override val incomingPackets: SharedFlow<ChatPacket> = _incomingPackets.asSharedFlow()

    private var connectionJob: Job? = null
    private var activeSession: WebSocketSession? = null

    override fun connect(serverUrl: String, roomId: String, userId: String, userName: String) {
        connectionJob?.cancel()
        connectionJob = scope.launch {
            var backoffMs = 1_000L
            while (isActive) {
                try {
                    val separator = if (serverUrl.contains("?")) "&" else "?"
                    val fullUrl = buildString {
                        append(serverUrl.trimEnd('/'))
                        append(separator)
                        append("roomId=").append(roomId.encodeURLParameter())
                        append("&userId=").append(userId.encodeURLParameter())
                        append("&userName=").append(userName.encodeURLParameter())
                    }

                    val session = httpClient.webSocketSession(fullUrl)
                    activeSession = session
                    _isConnected.value = true
                    backoffMs = 1_000L

                    for (frame in session.incoming) {
                        if (frame is Frame.Text) {
                            val packet = runCatching {
                                json.decodeFromString<ChatPacket>(frame.readText())
                            }.getOrNull()
                            if (packet != null) {
                                _incomingPackets.emit(packet)
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Network dropped or server unreachable; exponential backoff retry
                } finally {
                    activeSession = null
                    _isConnected.value = false
                }

                delay(backoffMs)
                backoffMs = min(backoffMs * 2, 16_000L)
            }
        }
    }

    override fun disconnect() {
        connectionJob?.cancel()
        connectionJob = null
        val session = activeSession
        activeSession = null
        _isConnected.value = false
        if (session != null) {
            scope.launch {
                runCatching { session.close() }
            }
        }
    }

    override suspend fun sendMessage(message: ChatMessage): Boolean {
        val session = activeSession ?: return false
        return runCatching {
            val payload = json.encodeToString(ChatPacket(type = "message", message = message))
            session.send(Frame.Text(payload))
            true
        }.getOrElse {
            _isConnected.value = false
            false
        }
    }
}
