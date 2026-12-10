package com.omnichat.shared.network

import com.omnichat.shared.model.NetworkType
import kotlinx.coroutines.flow.StateFlow

interface NetworkMonitor {
    val networkType: StateFlow<NetworkType>
    val isInternetAvailable: StateFlow<Boolean>
    fun start()
    fun stop()
}
