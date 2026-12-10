package com.omnichat.shared.network

import com.omnichat.shared.model.NetworkType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_monitor_t
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.darwin.dispatch_get_main_queue

class IosNetworkMonitor : NetworkMonitor {
    private val _networkType = MutableStateFlow(NetworkType.OFFLINE)
    override val networkType: StateFlow<NetworkType> = _networkType.asStateFlow()

    private val _isInternetAvailable = MutableStateFlow(false)
    override val isInternetAvailable: StateFlow<Boolean> = _isInternetAvailable.asStateFlow()

    private var monitor: nw_path_monitor_t? = null

    override fun start() {
        if (monitor != null) return
        val pathMonitor = nw_path_monitor_create()
        nw_path_monitor_set_update_handler(pathMonitor) { path ->
            if (path == null) return@nw_path_monitor_set_update_handler
            val satisfied = nw_path_get_status(path) == nw_path_status_satisfied
            val type = when {
                !satisfied -> NetworkType.OFFLINE
                nw_path_uses_interface_type(path, nw_interface_type_wifi) -> NetworkType.WIFI
                nw_path_uses_interface_type(path, nw_interface_type_cellular) -> NetworkType.CELLULAR
                nw_path_uses_interface_type(path, nw_interface_type_wired) -> NetworkType.ETHERNET
                else -> NetworkType.OFFLINE
            }
            _networkType.value = type
            _isInternetAvailable.value = satisfied && type != NetworkType.OFFLINE
        }
        nw_path_monitor_set_queue(pathMonitor, dispatch_get_main_queue())
        nw_path_monitor_start(pathMonitor)
        monitor = pathMonitor
    }

    override fun stop() {
        monitor?.let { nw_path_monitor_cancel(it) }
        monitor = null
    }
}
