package com.omnichat.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.omnichat.android.ui.ChatScreen
import com.omnichat.shared.HybridChatEngine
import com.omnichat.shared.network.AndroidNetworkMonitor
import com.omnichat.shared.p2p.AndroidLocalP2PTransport

class MainActivity : ComponentActivity() {
    private lateinit var chatEngine: HybridChatEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        chatEngine = HybridChatEngine(
            networkMonitor = AndroidNetworkMonitor(applicationContext),
            localP2P = AndroidLocalP2PTransport(applicationContext),
            initialUserName = "Android-${android.os.Build.MODEL.take(10)}",
            initialServerUrl = "ws://10.0.2.2:8080/ws/chat",
        )
        chatEngine.start()

        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colors) {
                val uiState by chatEngine.uiState.collectAsState()
                ChatScreen(
                    state = uiState,
                    onSendMessage = { chatEngine.sendMessage(it) },
                    onUpdateSettings = { name, url, room ->
                        chatEngine.updateProfileAndServer(name, url, room)
                    },
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::chatEngine.isInitialized) {
            chatEngine.stop()
        }
    }
}
