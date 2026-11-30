package dev.nativeclients.harbor.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

fun Context.defaultNetworkRoutes(allowLoopback: Boolean) = callbackFlow<Network?> {
    val connectivity = getSystemService(ConnectivityManager::class.java)
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            trySend(network)
        }

        override fun onLost(network: Network) {
            // A replacement default network may already be available.
            trySend(connectivity.activeNetwork)
        }
    }
    val handler = Handler(Looper.getMainLooper())
    connectivity.registerDefaultNetworkCallback(callback, handler)
    handler.post { trySend(connectivity.activeNetwork) }
    awaitClose { connectivity.unregisterNetworkCallback(callback) }
}.distinctUntilChanged().map { it != null || allowLoopback }
