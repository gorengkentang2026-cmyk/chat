package com.omnichat.shared.p2p

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.omnichat.shared.model.ChatMessage
import com.omnichat.shared.model.PeerDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Zero-internet LAN / Hotspot / Wi-Fi P2P transport using Android NsdManager (mDNS) + TCP Sockets.
 */
class AndroidLocalP2PTransport(
    context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : LocalP2PTransport {

    companion object {
        private const val SERVICE_TYPE = "_omnichat._tcp."
        private const val SERVICE_PREFIX = "OmniChat-"
    }

    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _discoveredPeers = MutableStateFlow<List<PeerDevice>>(emptyList())
    override val discoveredPeers: StateFlow<List<PeerDevice>> = _discoveredPeers.asStateFlow()

    private val _incomingMessages = MutableSharedFlow<ChatMessage>(extraBufferCapacity = 32)
    override val incomingMessages: Flow<ChatMessage> = _incomingMessages.asSharedFlow()

    private var serverSocket: ServerSocket? = null
    private var localServiceName: String = ""
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    override fun start(localUserId: String, localUserName: String) {
        if (serverSocket != null) return
        localServiceName = "$SERVICE_PREFIX${localUserId.take(8)}-$localUserName"

        scope.launch {
            val socket = runCatching { ServerSocket(0) }.getOrNull() ?: return@launch
            serverSocket = socket
            val port = socket.localPort

            withContext(Dispatchers.Main) {
                registerService(localServiceName, port)
                startDiscovery()
            }

            while (isActive && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                launch { handleIncomingSocket(client) }
            }
        }
    }

    override fun stop() {
        runCatching { registrationListener?.let { nsdManager.unregisterService(it) } }
        runCatching { discoveryListener?.let { nsdManager.stopServiceDiscovery(it) } }
        runCatching { serverSocket?.close() }
        serverSocket = null
        registrationListener = null
        discoveryListener = null
        _discoveredPeers.value = emptyList()
        scope.cancel()
    }

    override suspend fun sendToAllPeers(message: ChatMessage): Boolean = withContext(Dispatchers.IO) {
        val peers = _discoveredPeers.value
        if (peers.isEmpty()) return@withContext false

        val payload = json.encodeToString(message)
        var anyDelivered = false
        for (peer in peers) {
            val ok = runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(peer.host, peer.port), 2_500)
                    val writer = PrintWriter(socket.getOutputStream(), true)
                    writer.println(payload)
                }
                true
            }.getOrDefault(false)
            if (ok) anyDelivered = true
        }
        anyDelivered
    }

    private suspend fun handleIncomingSocket(socket: Socket) {
        runCatching {
            socket.use { s ->
                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                val line = reader.readLine() ?: return
                val msg = json.decodeFromString<ChatMessage>(line)
                _incomingMessages.emit(msg)
            }
        }
    }

    private fun registerService(serviceName: String, port: Int) {
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = SERVICE_TYPE
            this.port = port
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(nsdServiceInfo: NsdServiceInfo) {
                localServiceName = nsdServiceInfo.serviceName
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(arg0: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching { nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun startDiscovery() {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType != SERVICE_TYPE) return
                if (service.serviceName == localServiceName) return
                if (!service.serviceName.startsWith(SERVICE_PREFIX)) return

                @Suppress("DEPRECATION")
                nsdManager.resolveService(
                    service,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            val host = resolved.host?.hostAddress ?: return
                            val displayName = resolved.serviceName.removePrefix(SERVICE_PREFIX)
                            val peer = PeerDevice(
                                id = resolved.serviceName,
                                name = displayName,
                                host = host,
                                port = resolved.port,
                                transportLabel = "LAN / Wi-Fi P2P",
                            )
                            _discoveredPeers.update { list ->
                                (list.filterNot { it.id == peer.id } + peer)
                            }
                        }
                    },
                )
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                _discoveredPeers.update { list ->
                    list.filterNot { it.id == service.serviceName }
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        runCatching { nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }
}
