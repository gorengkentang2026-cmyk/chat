package com.omnichat.shared

import com.omnichat.shared.model.ChatMessage
import com.omnichat.shared.model.ChatPacket
import com.omnichat.shared.model.MessageStatus
import com.omnichat.shared.model.NetworkType
import com.omnichat.shared.model.PeerDevice
import com.omnichat.shared.model.TransportMode
import com.omnichat.shared.network.NetworkMonitor
import com.omnichat.shared.p2p.LocalP2PTransport
import com.omnichat.shared.storage.MessageStore
import com.omnichat.shared.transport.ChatWebSocketTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private class FakeNetworkMonitor : NetworkMonitor {
    override val networkType = MutableStateFlow(NetworkType.OFFLINE)
    override val isInternetAvailable = MutableStateFlow(false)
    override fun start() {}
    override fun stop() {}
}

private class FakeP2PTransport : LocalP2PTransport {
    override val discoveredPeers = MutableStateFlow<List<PeerDevice>>(emptyList())
    val sentP2P = mutableListOf<ChatMessage>()
    override val incomingMessages: Flow<ChatMessage> = MutableSharedFlow(extraBufferCapacity = 16)
    override fun start(localUserId: String, localUserName: String) {}
    override fun stop() {}
    override suspend fun sendToAllPeers(message: ChatMessage): Boolean {
        if (discoveredPeers.value.isEmpty()) return false
        sentP2P.add(message)
        return true
    }
}

private class FakeWsTransport : ChatWebSocketTransport {
    override val isConnected = MutableStateFlow(false)
    override val incomingPackets: SharedFlow<ChatPacket> = MutableSharedFlow(extraBufferCapacity = 16)
    val sentWs = mutableListOf<ChatMessage>()
    override fun connect(serverUrl: String, roomId: String, userId: String, userName: String) {}
    override fun disconnect() {}
    override suspend fun sendMessage(message: ChatMessage): Boolean {
        if (!isConnected.value) return false
        sentWs.add(message)
        return true
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class HybridChatEngineTest {

    @Test
    fun offlineMessageQueuesAndAutoFlushesWhenWebSocketConnects() = runTest(UnconfinedTestDispatcher()) {
        val network = FakeNetworkMonitor()
        val p2p = FakeP2PTransport()
        val ws = FakeWsTransport()
        val store = MessageStore()

        val engine = HybridChatEngine(
            networkMonitor = network,
            localP2P = p2p,
            store = store,
            scope = backgroundScope,
            wsTransport = ws,
            initialUserId = "u1",
            initialUserName = "Roli",
        )
        engine.start()

        // 1. Offline: message should be queued
        engine.sendMessage("Halo offline!")
        assertEquals(1, engine.uiState.value.messages.size)
        assertEquals(MessageStatus.PENDING_OFFLINE, engine.uiState.value.messages.first().status)
        assertEquals(1, engine.uiState.value.pendingOutboxCount)

        // 2. Internet/WebSocket comes online: outbox flushes automatically
        network.networkType.value = NetworkType.CELLULAR
        network.isInternetAvailable.value = true
        ws.isConnected.value = true

        assertEquals(1, ws.sentWs.size)
        assertEquals(MessageStatus.SENT, engine.uiState.value.messages.first().status)
        assertEquals(TransportMode.INTERNET_WS, engine.uiState.value.messages.first().transport)
        assertEquals(0, engine.uiState.value.pendingOutboxCount)
    }

    @Test
    fun fallsBackToLocalP2PWhenInternetIsUnavailable() = runTest(UnconfinedTestDispatcher()) {
        val network = FakeNetworkMonitor()
        val p2p = FakeP2PTransport()
        val ws = FakeWsTransport()
        val store = MessageStore()

        p2p.discoveredPeers.value = listOf(
            PeerDevice(id = "peer-1", name = "Budi", host = "192.168.43.5", port = 9000),
        )

        val engine = HybridChatEngine(
            networkMonitor = network,
            localP2P = p2p,
            store = store,
            scope = backgroundScope,
            wsTransport = ws,
            initialUserId = "u1",
            initialUserName = "Roli",
        )
        engine.start()

        engine.sendMessage("Halo via P2P tanpa kuota!")
        assertEquals(1, p2p.sentP2P.size)
        assertEquals(TransportMode.LOCAL_P2P, engine.uiState.value.messages.first().transport)
        assertEquals(MessageStatus.SENT, engine.uiState.value.messages.first().status)
    }
}
