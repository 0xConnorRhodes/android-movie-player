package com.connor.movieplayer.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Tracks device connectivity so playback and sync can short-circuit network
 * calls while offline. Local playback must never block on a connect timeout,
 * and pending CouchDB pushes queue for later — [online] is the signal both use.
 *
 * Treats "a default network advertising INTERNET capability" as online. The
 * real reachability test is the API call itself; [PendingSyncStore] guarantees
 * eventual delivery regardless, so a false-positive here only costs one failed
 * request, never lost data.
 *
 * Open only so Robolectric tests can force the offline state.
 */
open class NetworkMonitor(context: Context) {
    private val cm = context.applicationContext
        .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _online = MutableStateFlow(isCurrentlyOnline())
    val online: StateFlow<Boolean> = _online

    /** True on an unmetered network (Wi-Fi, ethernet). Downloads
     *  wait for this unless allowed otherwise. */
    private val _unmetered = MutableStateFlow(isCurrentlyUnmetered())
    val unmetered: StateFlow<Boolean> = _unmetered

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = publish()
        override fun onLost(network: Network) = publish()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = publish()
    }

    fun register() {
        runCatching {
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, callback)
        }
        // Seed from live state in case a callback already fired during build.
        _online.value = isCurrentlyOnline()
        _unmetered.value = isCurrentlyUnmetered()
    }

    fun unregister() {
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    private fun publish() {
        _online.value = isCurrentlyOnline()
        _unmetered.value = isCurrentlyUnmetered()
    }

    private fun isCurrentlyUnmetered(): Boolean {
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    protected open fun isCurrentlyOnline(): Boolean {
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
