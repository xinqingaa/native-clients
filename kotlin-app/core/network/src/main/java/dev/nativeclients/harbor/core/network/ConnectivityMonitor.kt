package dev.nativeclients.harbor.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import dev.nativeclients.harbor.core.model.NetworkRoute
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

fun Context.defaultNetworkRoutes(allowLoopback: Boolean): Flow<Long?> = callbackFlow {
    val connectivity = getSystemService(ConnectivityManager::class.java)
    val fallback = NetworkRoute.Loopback.id.takeIf { allowLoopback }
    var current: Network? = null
    var receivedCallback = false
    fun publish(network: Network?) {
        current = network
        trySend(network?.networkHandle ?: fallback)
    }
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            receivedCallback = true
            publish(network)
        }

        override fun onLost(network: Network) {
            receivedCallback = true
            if (current == network) publish(null)
        }
    }
    val handler = Handler(Looper.getMainLooper())
    connectivity.registerDefaultNetworkCallback(callback, handler)
    handler.post { if (!receivedCallback) publish(connectivity.activeNetwork) }
    awaitClose { connectivity.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()
