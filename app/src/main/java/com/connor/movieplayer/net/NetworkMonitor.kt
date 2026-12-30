package com.connor.movieplayer.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The download gate's network classification and the evidence behind it,
 * for the local diagnostics log. The evidence fields report the inputs
 * the classification reads; [NetworkClass.unmetered] is the decision the
 * code draws from them, unchanged.
 */
data class NetworkClass(
    /** An active default network with readable capabilities exists. */
    val activeNetwork: Boolean,
    val transports: List<String>,
    val notMetered: Boolean,
    /** The INTERNET capability the same capabilities object serves
     *  to [NetworkMonitor.online]. */
    val internet: Boolean,
    /** The gate's decision: the NOT_METERED capability alone. */
    val unmetered: Boolean,
) {
    /** The flat payload keys both telemetry events carry. */
    fun evidence(): Map<String, Any?> = mapOf(
        "netActive" to activeNetwork,
        "netTransports" to transports,
        "netNotMetered" to notMetered,
        "netInternet" to internet,
        "netUnmetered" to unmetered,
    )
}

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

    /** The current classification with the evidence behind it. */
    fun classify(): NetworkClass {
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            ?: return NetworkClass(false, emptyList(), false, false, false)
        return classifyCaps(caps)
    }

    private fun isCurrentlyUnmetered(): Boolean = classify().unmetered

    protected open fun isCurrentlyOnline(): Boolean {
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        /**
         * Evidence from one network's capabilities. Internal for the test.
         *
         * The gate's unmetered read is the NOT_METERED capability of the
         * active network alone; nothing here changes that. On Android < 13
         * an active VPN network advertises the underlying transport without
         * that flag (the flag reaches VPN networks only from Android 13),
         * and some OEM builds withhold the flag on Wi-Fi. Both shapes read
         * as metered here, and which of them a given device hit is not
         * determinable from this code: the evidence below exists so the
         * events export answers it, not guesswork.
         */
        internal fun classifyCaps(caps: NetworkCapabilities): NetworkClass {
            val notMetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            return NetworkClass(
                activeNetwork = true,
                transports = (NetworkCapabilities.TRANSPORT_CELLULAR..NetworkCapabilities.TRANSPORT_LOWPAN)
                    .filter { caps.hasTransport(it) }
                    .map { transportName(it) },
                notMetered = notMetered,
                internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                unmetered = notMetered,
            )
        }

        private fun transportName(transport: Int) = when (transport) {
            NetworkCapabilities.TRANSPORT_CELLULAR -> "cellular"
            NetworkCapabilities.TRANSPORT_WIFI -> "wifi"
            NetworkCapabilities.TRANSPORT_BLUETOOTH -> "bluetooth"
            NetworkCapabilities.TRANSPORT_ETHERNET -> "ethernet"
            NetworkCapabilities.TRANSPORT_VPN -> "vpn"
            else -> "transport_$transport"
        }
    }
}
