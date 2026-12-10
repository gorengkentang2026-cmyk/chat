import SwiftUI
import Shared

struct ContentView: View {
    @StateObject private var viewModel = ChatViewModel()
    @State private var inputText = ""
    @State private var showSettings = false
    @State private var showPeers = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if viewModel.uiState.pendingOutboxCount > 0 {
                    Text("\(viewModel.uiState.pendingOutboxCount) pesan menunggu jaringan untuk dikirim otomatis")
                        .font(.caption)
                        .padding(.vertical, 6)
                        .frame(maxWidth: .infinity)
                        .background(Color.orange.opacity(0.18))
                }

                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 8) {
                            ForEach(viewModel.uiState.messages, id: \.id) { msg in
                                MessageBubbleView(
                                    message: msg,
                                    isMine: msg.senderId == viewModel.uiState.currentUserId
                                )
                                .id(msg.id)
                            }
                        }
                        .padding(12)
                    }
                    .onChange(of: viewModel.uiState.messages.count) { _ in
                        if let lastId = viewModel.uiState.messages.last?.id {
                            withAnimation {
                                proxy.scrollTo(lastId, anchor: .bottom)
                            }
                        }
                    }
                }

                Divider()

                HStack(spacing: 8) {
                    TextField(placeholderText, text: $inputText, axis: .vertical)
                        .textFieldStyle(.roundedBorder)
                        .lineLimit(1...4)

                    Button {
                        let trimmed = inputText.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !trimmed.isEmpty else { return }
                        viewModel.sendMessage(trimmed)
                        inputText = ""
                    } label: {
                        Image(systemName: "paperplane.fill")
                            .foregroundColor(.white)
                            .padding(10)
                            .background(Color.accentColor)
                            .clipShape(Circle())
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(.ultraThinMaterial)
            }
            .navigationTitle("OmniChat • #\(viewModel.uiState.roomId)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .principal) {
                    VStack(spacing: 2) {
                        Text("OmniChat • #\(viewModel.uiState.roomId)")
                            .font(.headline)
                        Text(viewModel.uiState.networkStatus.description_)
                            .font(.caption2)
                            .foregroundColor(statusColor)
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    HStack {
                        Button { showPeers = true } label: {
                            Image(systemName: "antenna.radiowaves.left.and.right")
                        }
                        Button { showSettings = true } label: {
                            Image(systemName: "gearshape")
                        }
                    }
                }
            }
            .sheet(isPresented: $showSettings) {
                SettingsSheet(
                    userName: viewModel.uiState.currentUserName,
                    serverUrl: viewModel.uiState.serverUrl,
                    roomId: viewModel.uiState.roomId
                ) { name, url, room in
                    viewModel.updateSettings(userName: name, serverUrl: url, roomId: room)
                }
            }
            .sheet(isPresented: $showPeers) {
                PeersSheet(state: viewModel.uiState)
            }
        }
    }

    private var placeholderText: String {
        switch viewModel.uiState.activeMode {
        case .internetWs: return "Kirim via Internet..."
        case .localP2p: return "Kirim via P2P Lokal..."
        default: return "Offline (otomatis terkirim nanti)..."
        }
    }

    private var statusColor: Color {
        if viewModel.uiState.networkStatus.isWsConnected { return .green }
        if viewModel.uiState.networkStatus.activePeersCount > 0 { return .blue }
        return .red
    }
}

private struct MessageBubbleView: View {
    let message: ChatMessage
    let isMine: Bool

    var body: some View {
        HStack {
            if isMine { Spacer(minLength: 48) }

            VStack(alignment: .leading, spacing: 4) {
                if !isMine {
                    Text(message.senderName)
                        .font(.caption2.bold())
                        .foregroundColor(.accentColor)
                }
                Text(message.content)
                    .font(.body)

                HStack(spacing: 4) {
                    Spacer()
                    Text("\(transportLabel) • \(formattedTime)")
                        .font(.caption2)
                        .foregroundColor(.secondary)
                    if isMine {
                        Image(systemName: statusIcon)
                            .font(.caption2)
                            .foregroundColor(.secondary)
                    }
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(isMine ? Color.accentColor.opacity(0.18) : Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 14))

            if !isMine { Spacer(minLength: 48) }
        }
    }

    private var transportLabel: String {
        switch message.transport {
        case .internetWs: return "WS"
        case .localP2p: return "P2P"
        default: return "Antre"
        }
    }

    private var statusIcon: String {
        switch message.status {
        case .pendingOffline, .sending: return "clock"
        case .sent: return "checkmark"
        case .delivered: return "checkmark.circle.fill"
        default: return "exclamationmark.triangle"
        }
    }

    private var formattedTime: String {
        let date = Date(timeIntervalSince1970: TimeInterval(message.timestampMillis) / 1000.0)
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm"
        return formatter.string(from: date)
    }
}

private struct SettingsSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State var userName: String
    @State var serverUrl: String
    @State var roomId: String
    let onSave: (String, String, String) -> Void

    var body: some View {
        NavigationStack {
            Form {
                TextField("Nama Tampilan", text: $userName)
                TextField("WebSocket Server URL", text: $serverUrl)
                    .keyboardType(.URL)
                    .autocapitalization(.none)
                TextField("Room ID", text: $roomId)
                    .autocapitalization(.none)
            }
            .navigationTitle("Pengaturan Koneksi")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Batal") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Simpan") {
                        onSave(userName, serverUrl, roomId)
                        dismiss()
                    }
                }
            }
        }
    }
}

private struct PeersSheet: View {
    @Environment(\.dismiss) private var dismiss
    let state: ChatUiState

    var body: some View {
        NavigationStack {
            List {
                Section("Pengguna Online (Server)") {
                    if state.onlineUsers.isEmpty {
                        Text("Tidak ada pengguna online atau belum terhubung ke server.")
                            .foregroundColor(.secondary)
                    } else {
                        ForEach(state.onlineUsers, id: \.self) { user in
                            Text(user)
                        }
                    }
                }
                Section("Peer P2P Terdekat (Wi-Fi / Bluetooth)") {
                    if state.nearbyPeers.isEmpty {
                        Text("Belum ada perangkat OmniChat terdekat.")
                            .foregroundColor(.secondary)
                    } else {
                        ForEach(state.nearbyPeers, id: \.id) { peer in
                            VStack(alignment: .leading) {
                                Text(peer.name).font(.headline)
                                Text(peer.transportLabel).font(.caption).foregroundColor(.secondary)
                            }
                        }
                    }
                }
            }
            .navigationTitle("Jaringan & Peer")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Tutup") { dismiss() }
                }
            }
        }
    }
}
