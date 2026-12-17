package com.example.pqcpoc.device

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.TelephonyManager
import com.example.pqcpoc.model.NetworkSnapshot
import com.example.pqcpoc.model.NetworkType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tracks the default network. Wi-Fi SSID needs ACCESS_FINE_LOCATION + location services on;
 * without them the name is null and the UI offers a manual label.
 */
class NetworkInfoProvider(private val context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val _snapshot = MutableStateFlow(NetworkSnapshot(NetworkType.NONE, null, false))
    val snapshot: StateFlow<NetworkSnapshot> = _snapshot.asStateFlow()
    private var callback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (callback != null) return
        val cb = makeCallback()
        cm.registerDefaultNetworkCallback(cb)
        callback = cb
    }

    fun stop() {
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
    }

    /** Call after the location permission changes or location services are switched on. */
    fun restart() { stop(); start() }

    private fun makeCallback(): ConnectivityManager.NetworkCallback =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = update(caps)
                override fun onLost(network: Network) = lost()
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = update(caps)
                override fun onLost(network: Network) = lost()
            }
        }

    private fun lost() { _snapshot.value = NetworkSnapshot(NetworkType.NONE, null, false) }

    private fun update(caps: NetworkCapabilities) {
        val vpnOrProxy = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || cm.defaultProxy != null
        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.MOBILE
            else -> NetworkType.OTHER
        }
        val name = when (type) {
            NetworkType.WIFI -> wifiSsid(caps)
            NetworkType.MOBILE -> context.getSystemService(TelephonyManager::class.java)
                ?.networkOperatorName?.takeIf { it.isNotBlank() }
            else -> null
        }
        _snapshot.value = NetworkSnapshot(type, name, vpnOrProxy)
    }

    private fun wifiSsid(caps: NetworkCapabilities): String? {
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (caps.transportInfo as? WifiInfo)?.ssid
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
        }
        return raw?.removeSurrounding("\"")?.takeUnless { it.isBlank() || it == WifiManager.UNKNOWN_SSID }
    }
}
