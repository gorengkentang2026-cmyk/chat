package com.omnichat.shared.p2p

import com.omnichat.shared.model.ChatMessage
import com.omnichat.shared.model.PeerDevice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Bridge interface implemented in Swift using MultipeerConnectivity (Wi-Fi + Bluetooth P2P).
 */
interface IosP2PBridge {
    fun startAdvertisingAndBrowsing(userId: String, userName: String)
    fun stop()
    fun broadcastJson(jsonPayload: String): Boolean
}

class IosLocalP2PTransport(
    private val bridge: IosP2PBridge? = null,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : LocalP2PTransport {

    private val _discoveredPeers = MutableStateFlow<List<PeerDevice>>(emptyList())
    override val discoveredPeers: StateFlow<List<PeerDevice>> = _discoveredPeers.asStateFlow()

    private val _incomingMessages = MutableSharedFlow<ChatMessage>(extraBufferCapacity = 32)
    override val incomingMessages: Flow<ChatMessage> = _incomingMessages.asSharedFlow()

    override fun start(localUserId: String, localUserName: String) {
        bridge?.startAdvertisingAndBrowsing(localUserId, localUserName)
    }

    override fun stop() {
        bridge?.stop()
        _discoveredPeers.value = emptyList()
    }

    override suspend fun sendToAllPeers(message: ChatMessage): Boolean {
        val b = bridge ?: return false
        val payload = json.encodeToString(message)
        return b.broadcastJson(payload)
    }

    fun onPeersUpdated(peers: List<PeerDevice>) {
        _discoveredPeers.value = peers
    }

    fun onIncomingJson(jsonPayload: String) {
        val msg = runCatching { json.decodeFromString<ChatMessage>(jsonPayload) }.getOrNull() ?: return
        _incomingMessages.tryEmit(msg)
    }
}
