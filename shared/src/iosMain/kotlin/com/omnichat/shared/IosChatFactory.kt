package com.omnichat.shared

import com.omnichat.shared.network.IosNetworkMonitor
import com.omnichat.shared.p2p.IosLocalP2PTransport
import com.omnichat.shared.p2p.IosP2PBridge

object IosChatFactory {
    fun createP2PTransport(bridge: IosP2PBridge): IosLocalP2PTransport =
        IosLocalP2PTransport(bridge = bridge)

    fun createEngine(
        p2pTransport: IosLocalP2PTransport,
        userName: String = "Pengguna iOS",
        serverUrl: String = "ws://localhost:8080/ws/chat",
        roomId: String = "global",
    ): HybridChatEngine {
        return HybridChatEngine(
            networkMonitor = IosNetworkMonitor(),
            localP2P = p2pTransport,
            initialUserName = userName,
            initialServerUrl = serverUrl,
            initialRoomId = roomId,
        )
    }
}
