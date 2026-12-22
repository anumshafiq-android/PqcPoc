package io.github.anumshafiqandroid.pqc

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import androidx.startup.Initializer

/** Clears all statuses when the phone moves to another network. The first network seen clears nothing. */
internal class NetworkChangeRule(private val store: StatusStore) {
    private var current: Any? = null

    @Synchronized fun available(network: Any) {
        if (current != null && current != network) store.clear()
        current = network
    }

    @Synchronized fun lost(network: Any) {
        if (current != network) return
        current = null
        store.clear()
    }
}

/** Started by androidx.startup, so apps write no setup code. */
internal class NetworkWatchInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        val rule = NetworkChangeRule(Pqc.store)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = rule.available(network)
            override fun onLost(network: Network) = rule.lost(network)
        }
        try {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                manager.registerDefaultNetworkCallback(callback)
            } else {
                val internet = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                manager.registerNetworkCallback(internet, callback)
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Network changes are not watched; statuses reset only on new requests", e)
        }
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}
