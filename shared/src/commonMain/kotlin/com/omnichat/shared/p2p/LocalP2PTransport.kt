package com.omnichat.shared.p2p

import com.omnichat.shared.model.ChatMessage
import com.omnichat.shared.model.PeerDevice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Platform-specific local/zero-internet P2P transport:
 * - Android: NsdManager (mDNS) + local TCP Socket server/client (works over Wi-Fi, Hotspot, Wi-Fi Direct)
 * - iOS: Bonjour / MultipeerConnectivity bridge (works over Wi-Fi, Hotspot, Bluetooth)
 */
interface LocalP2PTransport {
    val discoveredPeers: StateFlow<List<PeerDevice>>
    val incomingMessages: Flow<ChatMessage>

    fun start(localUserId: String, localUserName: String)
    fun stop()
    suspend fun sendToAllPeers(message: ChatMessage): Boolean
}
