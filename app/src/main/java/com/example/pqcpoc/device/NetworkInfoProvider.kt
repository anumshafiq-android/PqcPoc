package com.example.pqcpoc.device

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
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
class NetworkInfoProvider(context: Context) {
    private val context = context.applicationContext
    private val cm = this.context.getSystemService(ConnectivityManager::class.java)
    private val _snapshot = MutableStateFlow(NetworkSnapshot(NetworkType.NONE, null, false))
    val snapshot: StateFlow<NetworkSnapshot> = _snapshot.asStateFlow()

    @Volatile private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var current: Network? = null
    @Volatile private var lastCaps: NetworkCapabilities? = null
    @Volatile private var lastLp: LinkProperties? = null

    fun start() {
        if (callback != null) return
        val cb = makeCallback()
        callback = cb
        cm.registerDefaultNetworkCallback(cb)
    }

    fun stop() {
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
        current = null
        lastCaps = null
        lastLp = null
    }

    /** Call after the location permission changes or location services are switched on. */
    fun restart() { stop(); start() }

    private fun makeCallback(): ConnectivityManager.NetworkCallback =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = capsChanged(this, network, caps)
                override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = linkChanged(this, network, lp)
                override fun onLost(network: Network) = lost(this, network)
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = capsChanged(this, network, caps)
                override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = linkChanged(this, network, lp)
                override fun onLost(network: Network) = lost(this, network)
            }
        }

    private fun capsChanged(source: ConnectivityManager.NetworkCallback, network: Network, caps: NetworkCapabilities) {
        if (callback !== source) return
        if (network != current) lastLp = null
        current = network
        lastCaps = caps
        update(caps, lastLp)
    }

    private fun linkChanged(source: ConnectivityManager.NetworkCallback, network: Network, lp: LinkProperties) {
        if (callback !== source) return
        if (network != current) return
        lastLp = lp
        lastCaps?.let { update(it, lp) }
    }

    private fun lost(source: ConnectivityManager.NetworkCallback, network: Network) {
        if (callback !== source || network != current) return
        current = null
        lastCaps = null
        lastLp = null
        _snapshot.value = NetworkSnapshot(NetworkType.NONE, null, false)
    }

    private fun update(caps: NetworkCapabilities, lp: LinkProperties?) {
        val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val vpnOrProxy = isVpn || lp?.httpProxy != null || cm.defaultProxy != null
        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.MOBILE
            // A VPN hides the underlying transport; fall back to what WifiManager reports.
            isVpn && legacySsid() != null -> NetworkType.WIFI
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
        val fromCaps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            clean((caps.transportInfo as? WifiInfo)?.ssid)
        } else null
        // Under a VPN transportInfo is not a WifiInfo, so fall back to WifiManager.
        return fromCaps ?: legacySsid()
    }

    @Suppress("DEPRECATION")
    private fun legacySsid(): String? =
        clean(context.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid)

    private fun clean(raw: String?): String? =
        raw?.removeSurrounding("\"")?.takeUnless { it.isBlank() || it == WifiManager.UNKNOWN_SSID }
}
