package com.example.data.network

import com.example.data.model.DiscoveredBulb
import com.example.data.model.ScanProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class SubnetScanner(
    private val scannerApiClient: TasmotaApiClient = TasmotaApiClient(TasmotaApiClient.scannerClient())
) {
    /**
     * Detects the active device IPv4 /24 prefix (e.g. "192.168.1") via NetworkInterface,
     * preferring Wi-Fi interfaces and private LAN addresses without requiring Location permissions.
     */
    fun detectLocalSubnetPrefix(fallbackIp: String): String {
        val candidates = mutableListOf<Pair<Int, String>>()
        try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val ifaceName = iface.name.lowercase()
                for (addr in Collections.list(iface.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val parts = ip.split(".")
                        if (parts.size == 4 && addr.isSiteLocalAddress) {
                            val priority = when {
                                ifaceName.startsWith("wlan") -> 0
                                ifaceName.startsWith("eth") -> 1
                                ifaceName.startsWith("en") -> 2
                                else -> 3
                            }
                            candidates.add(priority to "${parts[0]}.${parts[1]}.${parts[2]}")
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Fall through to fallbackIp derivation
        }

        candidates.minByOrNull { it.first }?.second?.let { return it }

        val fallbackParts = TasmotaApiClient.sanitizeHost(fallbackIp).split(".")
        return if (fallbackParts.size == 4 && fallbackParts.all { it.toIntOrNull() in 0..255 }) {
            "${fallbackParts[0]}.${fallbackParts[1]}.${fallbackParts[2]}"
        } else {
            "192.168.1"
        }
    }

    /**
     * Scans all 254 host addresses on the /24 subnet concurrently with a bounded semaphore,
     * querying `Status 11` with Tasmota's required CSRF `Referer` header.
     */
    fun scanSubnet(subnetPrefix: String): Flow<ScanProgress> = channelFlow {
        val total = 254
        val scanned = AtomicInteger(0)
        val foundMutex = Mutex()
        val foundList = mutableListOf<DiscoveredBulb>()
        val semaphore = Semaphore(permits = 28)

        send(
            ScanProgress(
                subnetPrefix = subnetPrefix,
                scannedCount = 0,
                totalCount = total,
                foundBulbs = emptyList(),
                isScanning = true,
                hasCompleted = false
            )
        )

        coroutineScope {
            (1..total).map { hostOctet ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val candidateIp = "$subnetPrefix.$hostOctet"
                        val result = scannerApiClient.executeCommand(candidateIp, "Status 11")
                        val discovered = result.getOrNull()?.let { res ->
                            // Confirm it is genuinely a Tasmota device by verifying StatusSTS object
                            val sts = res.json.optJSONObject("StatusSTS")
                            if (sts != null) {
                                val patch = TasmotaApiClient.parseStatusPatch(res.json)
                                DiscoveredBulb(
                                    ip = candidateIp,
                                    isPoweredOn = patch.isPoweredOn ?: false,
                                    dimmer = patch.dimmer ?: 0,
                                    rgbHex = patch.rgbHex ?: "FFFFFF",
                                    ct = patch.ct ?: 326,
                                    wifiSsid = patch.wifiSsid,
                                    latencyMs = res.latencyMs
                                )
                            } else null
                        }

                        val count = scanned.incrementAndGet()
                        val snapshot = if (discovered != null) {
                            foundMutex.withLock {
                                foundList.add(discovered)
                                foundList.sortedBy { it.ip.substringAfterLast('.').toIntOrNull() ?: 0 }
                            }
                        } else null

                        if (snapshot != null || count % 8 == 0 || count == total) {
                            val currentFound = snapshot ?: foundMutex.withLock { foundList.toList() }
                            trySend(
                                ScanProgress(
                                    subnetPrefix = subnetPrefix,
                                    scannedCount = count,
                                    totalCount = total,
                                    foundBulbs = currentFound,
                                    isScanning = count < total,
                                    hasCompleted = count == total
                                )
                            )
                        }
                    }
                }
            }.awaitAll()
        }

        val finalFound = foundMutex.withLock { foundList.toList() }
        send(
            ScanProgress(
                subnetPrefix = subnetPrefix,
                scannedCount = total,
                totalCount = total,
                foundBulbs = finalFound,
                isScanning = false,
                hasCompleted = true
            )
        )
    }.flowOn(Dispatchers.IO)
}
