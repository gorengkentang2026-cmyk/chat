package com.omnichat.shared.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.omnichat.shared.model.NetworkType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AndroidNetworkMonitor(context: Context) : NetworkMonitor {
    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _networkType = MutableStateFlow(NetworkType.OFFLINE)
    override val networkType: StateFlow<NetworkType> = _networkType.asStateFlow()

    private val _isInternetAvailable = MutableStateFlow(false)
    override val isInternetAvailable: StateFlow<Boolean> = _isInternetAvailable.asStateFlow()

    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshState()
        override fun onLost(network: Network) = refreshState()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            refreshState()
        }
    }

    override fun start() {
        if (registered) return
        refreshState()
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            connectivityManager.registerNetworkCallback(request, callback)
            registered = true
        }
    }

    override fun stop() {
        if (!registered) return
        runCatching {
            connectivityManager.unregisterNetworkCallback(callback)
        }
        registered = false
    }

    private fun refreshState() {
        val activeNetwork = connectivityManager.activeNetwork
        val caps = connectivityManager.getNetworkCapabilities(activeNetwork)
        if (caps == null) {
            _networkType.value = NetworkType.OFFLINE
            _isInternetAvailable.value = false
            return
        }

        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkType.ETHERNET
            else -> NetworkType.OFFLINE
        }
        _networkType.value = type
        _isInternetAvailable.value = hasInternet && type != NetworkType.OFFLINE
    }
}
