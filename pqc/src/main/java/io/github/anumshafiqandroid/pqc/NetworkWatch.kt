package io.github.anumshafiqandroid.pqc

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import androidx.startup.Initializer
import java.net.Socket

/**
 * True once network changes are watched in this process. Until then no group is reported, because a status could
 * outlive the network it was seen on. Stays false in processes where androidx.startup does not run.
 */
@Volatile internal var networkWatched = false

internal fun whileNetworkWatched(groupOf: (Socket) -> String?): (Socket) -> String? =
    { socket -> if (networkWatched) groupOf(socket) else null }

/** Clears all statuses when the phone changes or loses its network. The first network seen clears nothing. */
internal class NetworkChangeRule(private val store: StatusStore) {
    private var last: Any? = null

    @Synchronized fun available(network: Any) {
        if (last != null && last != network) store.clear()
        last = network
    }

    // Any loss counts: Android 5-6 report every network here, not only the one in use.
    fun lost() = store.clear()
}

/** Started by androidx.startup, so apps write no setup code. */
internal class NetworkWatchInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        val rule = NetworkChangeRule(Pqc.store)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = rule.available(network)
            override fun onLost(network: Network) = rule.lost()
        }
        try {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                manager.registerDefaultNetworkCallback(callback)
            } else {
                val internet = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                manager.registerNetworkCallback(internet, callback)
            }
            networkWatched = true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Network changes cannot be watched, so status stays UNKNOWN", e)
        }
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}
