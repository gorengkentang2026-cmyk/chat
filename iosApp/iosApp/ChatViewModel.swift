import Foundation
import MultipeerConnectivity
import Shared
import UIKit

final class MultipeerP2PBridge: NSObject, IosP2PBridge {
    private let serviceType = "omnichat-p2p"
    private var peerID: MCPeerID?
    private var session: MCSession?
    private var advertiser: MCNearbyServiceAdvertiser?
    private var browser: MCNearbyServiceBrowser?

    weak var transport: IosLocalP2PTransport?

    func startAdvertisingAndBrowsing(userId: String, userName: String) {
        stop()
        let myPeer = MCPeerID(displayName: "\(userName)-\(userId.prefix(4))")
        let mcSession = MCSession(peer: myPeer, securityIdentity: nil, encryptionPreference: .required)
        mcSession.delegate = self

        let mcAdvertiser = MCNearbyServiceAdvertiser(peer: myPeer, discoveryInfo: nil, serviceType: serviceType)
        mcAdvertiser.delegate = self
        mcAdvertiser.startAdvertisingPeer()

        let mcBrowser = MCNearbyServiceBrowser(peer: myPeer, serviceType: serviceType)
        mcBrowser.delegate = self
        mcBrowser.startBrowsingForPeers()

        self.peerID = myPeer
        self.session = mcSession
        self.advertiser = mcAdvertiser
        self.browser = mcBrowser
    }

    func stop() {
        advertiser?.stopAdvertisingPeer()
        browser?.stopBrowsingForPeers()
        session?.disconnect()
        advertiser = nil
        browser = nil
        session = nil
    }

    func broadcastJson(jsonPayload: String) -> Bool {
        guard let session = session, !session.connectedPeers.isEmpty,
              let data = jsonPayload.data(using: .utf8) else {
            return false
        }
        do {
            try session.send(data, toPeers: session.connectedPeers, with: .reliable)
            return true
        } catch {
            return false
        }
    }

    private func syncPeers() {
        let peers = (session?.connectedPeers ?? []).map { peer in
            PeerDevice(
                id: peer.displayName,
                name: peer.displayName,
                host: "multipeer",
                port: 0,
                transportLabel: "Wi-Fi / Bluetooth P2P"
            )
        }
        DispatchQueue.main.async {
            self.transport?.onPeersUpdated(peers: peers)
        }
    }
}

extension MultipeerP2PBridge: MCSessionDelegate {
    func session(_ session: MCSession, peer peerID: MCPeerID, didChange state: MCSessionState) {
        syncPeers()
    }

    func session(_ session: MCSession, didReceive data: Data, fromPeer peerID: MCPeerID) {
        if let json = String(data: data, encoding: .utf8) {
            DispatchQueue.main.async {
                self.transport?.onIncomingJson(jsonPayload: json)
            }
        }
    }

    func session(_ session: MCSession, didReceive stream: InputStream, withName streamName: String, fromPeer peerID: MCPeerID) {}
    func session(_ session: MCSession, didStartReceivingResourceWithName resourceName: String, fromPeer peerID: MCPeerID, with progress: Progress) {}
    func session(_ session: MCSession, didFinishReceivingResourceWithName resourceName: String, fromPeer peerID: MCPeerID, at localURL: URL?, withError error: Error?) {}
}

extension MultipeerP2PBridge: MCNearbyServiceAdvertiserDelegate {
    func advertiser(_ advertiser: MCNearbyServiceAdvertiser, didReceiveInvitationFromPeer peerID: MCPeerID, withContext context: Data?, invitationHandler: @escaping (Bool, MCSession?) -> Void) {
        invitationHandler(true, session)
    }
}

extension MultipeerP2PBridge: MCNearbyServiceBrowserDelegate {
    func browser(_ browser: MCNearbyServiceBrowser, foundPeer peerID: MCPeerID, withDiscoveryInfo info: [String: String]?) {
        guard let session = session else { return }
        browser.invitePeer(peerID, to: session, withContext: nil, timeout: 10)
    }

    func browser(_ browser: MCNearbyServiceBrowser, lostPeer peerID: MCPeerID) {
        syncPeers()
    }
}

final class ChatViewModel: ObservableObject {
    @Published var uiState: ChatUiState

    private let bridge: MultipeerP2PBridge
    private let p2pTransport: IosLocalP2PTransport
    private let engine: HybridChatEngine
    private var cancellable: Cancellable?

    init() {
        let bridge = MultipeerP2PBridge()
        let p2p = IosChatFactory.shared.createP2PTransport(bridge: bridge)
        bridge.transport = p2p

        let engine = IosChatFactory.shared.createEngine(
            p2pTransport: p2p,
            userName: UIDevice.current.name,
            serverUrl: "ws://localhost:8080/ws/chat",
            roomId: "global"
        )

        self.bridge = bridge
        self.p2pTransport = p2p
        self.engine = engine
        self.uiState = engine.uiState.value as! ChatUiState

        self.cancellable = engine.observeState { [weak self] newState in
            DispatchQueue.main.async {
                self?.uiState = newState
            }
        }
        engine.start()
    }

    deinit {
        cancellable?.cancel()
        engine.stop()
    }

    func sendMessage(_ text: String) {
        engine.sendMessage(text: text)
    }

    func updateSettings(userName: String, serverUrl: String, roomId: String) {
        engine.updateProfileAndServer(userName: userName, serverUrl: serverUrl, roomId: roomId)
    }
}
