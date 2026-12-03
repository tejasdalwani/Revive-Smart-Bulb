package com.example.data.network

import android.net.Network
import java.util.concurrent.atomic.AtomicLong

/**
 * Process-wide holder for the currently active local Wi-Fi [Network].
 *
 * Binding OkHttp sockets directly to this Wi-Fi [Network] ensures local LAN traffic
 * (e.g. 192.168.1.7) bypasses cellular / mobile-data routing and works even when the
 * Wi-Fi router has no internet access (unvalidated network).
 */
object ActiveWifiNetworkHolder {
    @Volatile
    private var activeWifiNetwork: Network? = null

    private val generationCounter = AtomicLong(0L)

    data class Snapshot(
        val network: Network?,
        val networkHandle: Long?,
        val generation: Long
    )

    fun current(): Snapshot {
        val net = activeWifiNetwork
        val handle = try {
            net?.networkHandle
        } catch (_: Throwable) {
            null
        }
        return Snapshot(
            network = net,
            networkHandle = handle,
            generation = generationCounter.get()
        )
    }

    fun update(network: Network?) {
        val currentNet = activeWifiNetwork
        if (currentNet != network) {
            activeWifiNetwork = network
            generationCounter.incrementAndGet()
        }
    }

    /**
     * Forces clients to rebuild sockets on the next request even if the same Network
     * instance is still reported (for example, after IP/route re-negotiation or Doze wake).
     */
    fun bumpGeneration() {
        generationCounter.incrementAndGet()
    }

    fun clearIfMatches(network: Network) {
        if (activeWifiNetwork == network) {
            activeWifiNetwork = null
            generationCounter.incrementAndGet()
        }
    }

    fun reset() {
        activeWifiNetwork = null
        generationCounter.incrementAndGet()
    }
}
