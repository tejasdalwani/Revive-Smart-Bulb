package com.example.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicLong

data class WifiLinkState(
    val network: Network? = null,
    val networkHandle: Long? = null,
    val hasIpv4Route: Boolean = false,
    val hasInternetCapability: Boolean = false,
    val transitionId: Long = 0L
) {
    val isConnected: Boolean get() = network != null
    val isReadyForLocalLan: Boolean get() = network != null && hasIpv4Route
}

/**
 * Tracks the active Wi-Fi [Network] and its [LinkProperties] across disconnects, reconnects,
 * mobile-data fallback, and offline (no-internet) local routers.
 *
 * Key guarantees:
 * - Removes NET_CAPABILITY_INTERNET from the NetworkRequest so local Wi-Fi routers without
 *   internet access are still tracked.
 * - Tracks the specific [Network] identity so a late onLost(oldNetwork) never clobbers a
 *   newer onAvailable(newNetwork).
 * - Monitors onLinkPropertiesChanged() and onCapabilitiesChanged() so reconnection waits for
 *   IPv4 address/routing readiness instead of firing only one premature request in onAvailable().
 */
class WifiNetworkTracker(context: Context) {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val transitionCounter = AtomicLong(0L)
    private val stateLock = Any()
    private var trackedNetwork: Network? = null
    private var registered = false

    private val _state = MutableStateFlow(WifiLinkState())
    val state: StateFlow<WifiLinkState> = _state.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val cm = connectivityManager ?: return
            val caps = safeGetCapabilities(cm, network)
            if (caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return

            val lp = safeGetLinkProperties(cm, network)
            synchronized(stateLock) {
                trackedNetwork = network
                ActiveWifiNetworkHolder.update(network)
                emitStateLocked(
                    network = network,
                    hasIpv4 = hasUsableIpv4(lp),
                    hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                )
            }
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            val cm = connectivityManager ?: return
            val caps = safeGetCapabilities(cm, network)
            if (caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return

            synchronized(stateLock) {
                // Adopt network if none was tracked yet, or update if this is our active Wi-Fi network
                if (trackedNetwork != null && trackedNetwork != network) return
                trackedNetwork = network
                ActiveWifiNetworkHolder.update(network)

                val ipv4Ready = hasUsableIpv4(linkProperties)
                val prev = _state.value
                val becameReady = ipv4Ready && !prev.hasIpv4Route
                if (becameReady) {
                    ActiveWifiNetworkHolder.bumpGeneration()
                }
                if (becameReady || prev.network != network || prev.hasIpv4Route != ipv4Ready) {
                    emitStateLocked(
                        network = network,
                        hasIpv4 = ipv4Ready,
                        hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                    )
                }
            }
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (!networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return
            val cm = connectivityManager ?: return
            val lp = safeGetLinkProperties(cm, network)

            synchronized(stateLock) {
                if (trackedNetwork != null && trackedNetwork != network) return
                val adopted = trackedNetwork == null
                trackedNetwork = network
                ActiveWifiNetworkHolder.update(network)

                val ipv4Ready = hasUsableIpv4(lp)
                val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val prev = _state.value
                if (adopted || prev.hasIpv4Route != ipv4Ready || prev.hasInternetCapability != hasInternet) {
                    emitStateLocked(
                        network = network,
                        hasIpv4 = ipv4Ready,
                        hasInternet = hasInternet
                    )
                }
            }
        }

        override fun onLost(network: Network) {
            synchronized(stateLock) {
                // CRITICAL: Ignore late onLost callbacks for an older Wi-Fi Network when a newer one is active
                if (trackedNetwork != network) return
                trackedNetwork = null
                ActiveWifiNetworkHolder.clearIfMatches(network)
                emitStateLocked(
                    network = null,
                    hasIpv4 = false,
                    hasInternet = false
                )
            }
        }
    }

    fun start() {
        val cm = connectivityManager ?: return
        synchronized(stateLock) {
            if (registered) return
            // Seed with any already-connected Wi-Fi network before registering callback
            refreshActiveWifiLocked(cm, forceBump = false)
            try {
                val request = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    // Do NOT require internet validation or internet capability for local LAN bulbs
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, callback)
                registered = true
            } catch (_: Exception) {
                registered = false
            }
        }
    }

    /**
     * Re-queries Android's ConnectivityManager for the currently connected Wi-Fi Network
     * (useful on Activity ON_RESUME or manual Refresh after Doze / background suspension).
     */
    fun refreshSnapshot(forceSocketReset: Boolean = false): WifiLinkState {
        val cm = connectivityManager ?: return _state.value
        synchronized(stateLock) {
            refreshActiveWifiLocked(cm, forceBump = forceSocketReset)
            return _state.value
        }
    }

    fun stop() {
        val cm = connectivityManager ?: return
        synchronized(stateLock) {
            if (!registered) return
            try {
                cm.unregisterNetworkCallback(callback)
            } catch (_: Exception) {
            }
            registered = false
        }
    }

    private fun refreshActiveWifiLocked(cm: ConnectivityManager, forceBump: Boolean) {
        val discovered = findBestWifiNetwork(cm)
        val changed = discovered != trackedNetwork
        trackedNetwork = discovered
        if (discovered != null) {
            ActiveWifiNetworkHolder.update(discovered)
            if (forceBump && !changed) {
                ActiveWifiNetworkHolder.bumpGeneration()
            }
            val lp = safeGetLinkProperties(cm, discovered)
            val caps = safeGetCapabilities(cm, discovered)
            emitStateLocked(
                network = discovered,
                hasIpv4 = hasUsableIpv4(lp),
                hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            )
        } else {
            ActiveWifiNetworkHolder.update(null)
            if (changed || _state.value.network != null) {
                emitStateLocked(network = null, hasIpv4 = false, hasInternet = false)
            }
        }
    }

    private fun findBestWifiNetwork(cm: ConnectivityManager): Network? {
        // Check activeNetwork first if it's Wi-Fi
        val active = try {
            cm.activeNetwork
        } catch (_: Exception) {
            null
        }
        if (active != null && isWifiNetwork(cm, active)) {
            return active
        }

        // Otherwise scan allNetworks (handles cellular-as-default when Wi-Fi has no internet!)
        @Suppress("DEPRECATION")
        val all = try {
            cm.allNetworks
        } catch (_: Exception) {
            emptyArray()
        }
        val wifiNetworks = all.filter { isWifiNetwork(cm, it) }
        // Prefer a Wi-Fi network that already has an IPv4 address assigned
        return wifiNetworks.firstOrNull { hasUsableIpv4(safeGetLinkProperties(cm, it)) }
            ?: wifiNetworks.firstOrNull()
    }

    private fun isWifiNetwork(cm: ConnectivityManager, network: Network): Boolean {
        val caps = safeGetCapabilities(cm, network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun emitStateLocked(network: Network?, hasIpv4: Boolean, hasInternet: Boolean) {
        val handle = try {
            network?.networkHandle
        } catch (_: Throwable) {
            null
        }
        _state.value = WifiLinkState(
            network = network,
            networkHandle = handle,
            hasIpv4Route = hasIpv4,
            hasInternetCapability = hasInternet,
            transitionId = transitionCounter.incrementAndGet()
        )
    }

    private fun safeGetCapabilities(cm: ConnectivityManager, network: Network): NetworkCapabilities? =
        try {
            cm.getNetworkCapabilities(network)
        } catch (_: Exception) {
            null
        }

    private fun safeGetLinkProperties(cm: ConnectivityManager, network: Network): LinkProperties? =
        try {
            cm.getLinkProperties(network)
        } catch (_: Exception) {
            null
        }

    private fun hasUsableIpv4(lp: LinkProperties?): Boolean {
        if (lp == null) return false
        return lp.linkAddresses.any { linkAddr ->
            val addr = linkAddr.address
            addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress
        }
    }
}
