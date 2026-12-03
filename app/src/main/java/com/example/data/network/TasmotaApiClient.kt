package com.example.data.network

import android.net.Network
import com.example.data.model.BulbStatePatch
import com.example.data.model.HardwareTimer
import com.example.data.model.LightMode
import com.example.data.model.PowerCommand
import com.example.data.model.TasmotaPresets
import com.example.data.model.TimersPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class TasmotaCommandResponse(
    val json: JSONObject,
    val latencyMs: Long
)

data class BulbTimeStatus(
    val localTime: String?,
    val timezone: String?,
    val sunrise: String?,
    val sunset: String?,
    val isClockSynced: Boolean
)

class TasmotaApiClient private constructor(
    private val fixedClient: OkHttpClient?,
    private val useDynamicWifiBinding: Boolean
) {
    constructor() : this(fixedClient = null, useDynamicWifiBinding = true)

    constructor(httpClient: OkHttpClient) : this(fixedClient = httpClient, useDynamicWifiBinding = false)

    private val clientLock = Any()

    @Volatile
    private var activeClient: OkHttpClient = fixedClient ?: buildClientForNetwork(
        ActiveWifiNetworkHolder.current().network
    )

    @Volatile
    private var activeClientGeneration: Long = ActiveWifiNetworkHolder.current().generation

    companion object {
        private val IPV4_LITERAL_REGEX = Regex(
            "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$"
        )

        fun defaultClient(): OkHttpClient = buildClientForNetwork(null)

        fun buildClientForNetwork(wifiNetwork: Network?): OkHttpClient {
            val builder = OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .writeTimeout(3, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)

            if (wifiNetwork != null) {
                try {
                    builder.socketFactory(wifiNetwork.socketFactory)
                    builder.dns(object : Dns {
                        override fun lookup(hostname: String): List<InetAddress> {
                            // IPv4 literals resolve directly without DNS round-trip on offline routers
                            if (IPV4_LITERAL_REGEX.matches(hostname)) {
                                return listOf(InetAddress.getByName(hostname))
                            }
                            return try {
                                wifiNetwork.getAllByName(hostname).toList()
                            } catch (_: Exception) {
                                Dns.SYSTEM.lookup(hostname)
                            }
                        }
                    })
                } catch (_: Throwable) {
                    // Fallback gracefully if platform test/JVM doesn't support Network.socketFactory
                }
            }
            return builder.build()
        }

        fun scannerClient(): OkHttpClient {
            val wifiNetwork = ActiveWifiNetworkHolder.current().network
            val builder = OkHttpClient.Builder()
                .connectTimeout(650, TimeUnit.MILLISECONDS)
                .readTimeout(850, TimeUnit.MILLISECONDS)
                .writeTimeout(650, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(false)
            if (wifiNetwork != null) {
                try {
                    builder.socketFactory(wifiNetwork.socketFactory)
                } catch (_: Throwable) {
                }
            }
            return builder.build()
        }

        /**
         * Builds a Tasmota 16.0.0 compliant GET request using OkHttp's HttpUrl.Builder
         * with plain, unencoded commands (avoiding double-encoding) and the mandatory CSRF Referer header.
         */
        fun buildCommandRequest(ip: String, rawCommand: String): Request {
            val cleanHost = sanitizeHost(ip)
            val hostPart = cleanHost.substringBefore(":")
            val portPart = cleanHost.substringAfter(":", "").toIntOrNull()

            val urlBuilder = HttpUrl.Builder()
                .scheme("http")
                .host(hostPart)
                .addPathSegment("cm")
                .addQueryParameter("cmnd", rawCommand.trim())
            if (portPart != null && portPart in 1..65535) {
                urlBuilder.port(portPart)
            }
            val url = urlBuilder.build()

            return Request.Builder()
                .url(url)
                .get()
                .header("Referer", "http://$cleanHost/")
                .header("Accept", "application/json")
                .build()
        }

        fun buildSunLocationCommand(latitude: String, longitude: String): String =
            "Backlog Latitude ${latitude.trim()}; Longitude ${longitude.trim()}"

        fun sanitizeHost(raw: String): String =
            raw.trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .substringBefore("/")
                .trim()

        fun parseStatusPatch(root: JSONObject): BulbStatePatch {
            val sts = root.optJSONObject("StatusSTS") ?: root

            val powerRaw = when {
                sts.has("POWER") -> sts.optString("POWER", "")
                sts.has("POWER1") -> sts.optString("POWER1", "")
                else -> ""
            }
            val isPoweredOn = when (powerRaw.uppercase()) {
                "ON", "1", "TRUE" -> true
                "OFF", "0", "FALSE" -> false
                else -> null
            }

            val dimmer = if (sts.has("Dimmer")) {
                sts.optInt("Dimmer", -1).takeIf { it in 0..100 }
            } else null

            val ct = if (sts.has("CT")) {
                sts.optInt("CT", -1).takeIf { it in TasmotaPresets.CT_MIN_COOL..TasmotaPresets.CT_MAX_WARM }
            } else null

            val colorRaw = sts.optString("Color", "").trim().removePrefix("#").uppercase()
            val validHexColor = colorRaw.takeIf { it.length >= 6 && it.all { c -> c in '0'..'9' || c in 'A'..'F' } }
            val rgbPart = validHexColor?.take(6)
            val whitePart = validHexColor?.drop(6)
            val whiteValue = if (sts.has("White")) sts.optInt("White", -1) else -1

            val inferredMode = when {
                rgbPart != null && rgbPart != "000000" -> LightMode.RGB
                (whiteValue > 0) || (!whitePart.isNullOrEmpty() && whitePart.any { it != '0' }) -> LightMode.WHITE
                ct != null && rgbPart == null -> LightMode.WHITE
                else -> null
            }

            val cleanRgb = rgbPart?.takeIf { it != "000000" }

            val fadeEnabled = if (sts.has("Fade")) {
                val fadeStr = sts.optString("Fade", "").uppercase()
                when (fadeStr) {
                    "ON", "1", "TRUE" -> true
                    "OFF", "0", "FALSE" -> false
                    else -> null
                }
            } else null

            val speed = if (sts.has("Speed")) {
                sts.optInt("Speed", -1).takeIf { it in 1..40 }
            } else null

            val scheme = if (sts.has("Scheme")) {
                sts.optInt("Scheme", -1).takeIf { it in 0..4 }
            } else null

            val wifiObj = sts.optJSONObject("Wifi")
            val wifiSsid = wifiObj?.optString("SSId", "")?.takeIf { it.isNotBlank() }
            val wifiRssi = wifiObj?.let { if (it.has("RSSI")) it.optInt("RSSI", -1).takeIf { r -> r >= 0 } else null }

            return BulbStatePatch(
                isPoweredOn = isPoweredOn,
                dimmer = dimmer,
                rgbHex = cleanRgb,
                ct = ct,
                mode = inferredMode,
                fadeEnabled = fadeEnabled,
                speed = speed,
                scheme = scheme,
                wifiSsid = wifiSsid,
                wifiRssi = wifiRssi
            )
        }

        fun parseTimersPayload(root: JSONObject): TimersPayload {
            val globalEnabled = root.optString("Timers", "OFF").equals("ON", ignoreCase = true)
            val map = LinkedHashMap<Int, HardwareTimer>(16)

            // Collect Timer1..Timer16 whether flat or nested under Timers1..Timers4
            fun inspectObject(obj: JSONObject) {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val nested = obj.optJSONObject(key) ?: continue
                    if (key.startsWith("Timers", ignoreCase = true) && key.length > 6) {
                        inspectObject(nested)
                    } else if (key.startsWith("Timer", ignoreCase = true)) {
                        val id = key.removePrefix("Timer").toIntOrNull()
                        if (id != null && id in 1..16) {
                            map[id] = HardwareTimer(
                                id = id,
                                enable = nested.optInt("Enable", 0) == 1,
                                mode = nested.optInt("Mode", 0),
                                time = nested.optString("Time", "00:00").ifBlank { "00:00" },
                                window = nested.optInt("Window", 0).coerceIn(0, 15),
                                days = nested.optString("Days", "0000000").padEnd(7, '0').take(7),
                                repeat = nested.optInt("Repeat", 1).let { if (it == 0) 0 else 1 },
                                output = nested.optInt("Output", 1).coerceIn(1, 16),
                                action = nested.optInt("Action", 0).coerceIn(
                                    HardwareTimer.ACTION_OFF,
                                    HardwareTimer.ACTION_BLINK_OR_RULE
                                )
                            )
                        }
                    }
                }
            }

            inspectObject(root)

            val fullList = (1..16).map { id ->
                map[id] ?: HardwareTimer(
                    id = id,
                    enable = false,
                    mode = 0,
                    time = "00:00",
                    window = 0,
                    days = "0000000",
                    repeat = 1,
                    output = 1,
                    action = HardwareTimer.ACTION_ON
                )
            }
            return TimersPayload(globalEnabled = globalEnabled, timers = fullList)
        }

        fun parseTimeStatus(root: JSONObject): BulbTimeStatus {
            val tim = root.optJSONObject("StatusTIM") ?: root
            val local = tim.optString("Local", "").takeIf { it.isNotBlank() }
            val tz = tim.optString("Timezone", "").takeIf { it.isNotBlank() }
            val sunrise = tim.optString("Sunrise", "").takeIf { it.isNotBlank() }
            val sunset = tim.optString("Sunset", "").takeIf { it.isNotBlank() }
            val year = local?.take(4)?.toIntOrNull() ?: 0
            return BulbTimeStatus(
                localTime = local,
                timezone = tz,
                sunrise = sunrise,
                sunset = sunset,
                isClockSynced = year >= 2024
            )
        }
    }

    private fun resolveClient(): OkHttpClient {
        if (!useDynamicWifiBinding) {
            return activeClient
        }
        val snapshot = ActiveWifiNetworkHolder.current()
        if (snapshot.generation == activeClientGeneration) {
            return activeClient
        }
        return synchronized(clientLock) {
            val latest = ActiveWifiNetworkHolder.current()
            if (latest.generation != activeClientGeneration) {
                val previous = activeClient
                previous.dispatcher.cancelAll()
                previous.connectionPool.evictAll()
                activeClient = buildClientForNetwork(latest.network)
                activeClientGeneration = latest.generation
            }
            activeClient
        }
    }

    fun evictStaleConnections(cancelInFlight: Boolean = false) {
        val current = activeClient
        if (cancelInFlight) {
            current.dispatcher.cancelAll()
        }
        current.connectionPool.evictAll()
    }

    /**
     * Safely replaces the active OkHttpClient when the underlying Wi-Fi Network changes,
     * cancelling obsolete in-flight calls and evicting all pooled sockets.
     */
    fun resetForNetworkTransition() {
        if (!useDynamicWifiBinding) {
            evictStaleConnections(cancelInFlight = true)
            return
        }
        synchronized(clientLock) {
            val previous = activeClient
            previous.dispatcher.cancelAll()
            previous.connectionPool.evictAll()
            val latest = ActiveWifiNetworkHolder.current()
            activeClient = buildClientForNetwork(latest.network)
            activeClientGeneration = latest.generation
        }
    }

    suspend fun executeCommand(ip: String, rawCommand: String): Result<TasmotaCommandResponse> =
        withContext(Dispatchers.IO) {
            val cleanHost = sanitizeHost(ip)
            if (cleanHost.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Bulb IP address is empty."))
            }

            val request = try {
                buildCommandRequest(cleanHost, rawCommand)
            } catch (e: IllegalArgumentException) {
                return@withContext Result.failure(IllegalArgumentException("Invalid bulb address: $cleanHost"))
            }

            val client = resolveClient()
            val startNs = System.nanoTime()
            try {
                val bodyString = awaitCall(client.newCall(request))
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                if (bodyString.isBlank()) {
                    evictStaleConnections()
                    return@withContext Result.failure(
                        IOException("Empty reply from $cleanHost (verify Tasmota Referer/network).")
                    )
                }
                val json = JSONObject(bodyString)
                Result.success(TasmotaCommandResponse(json = json, latencyMs = latencyMs))
            } catch (e: SocketTimeoutException) {
                evictStaleConnections()
                Result.failure(IOException("Timed out reaching $cleanHost. Check Wi-Fi or bulb power."))
            } catch (e: IOException) {
                evictStaleConnections()
                Result.failure(IOException("Could not reach $cleanHost: ${e.message ?: "Network error"}"))
            } catch (e: Exception) {
                Result.failure(IOException("Unexpected response from $cleanHost: ${e.message ?: "Parse error"}"))
            }
        }

    private suspend fun awaitCall(call: Call): String = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWith(Result.failure(e))
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (!res.isSuccessful) {
                        if (cont.isActive) {
                            cont.resumeWith(
                                Result.failure(IOException("HTTP ${res.code} from bulb"))
                            )
                        }
                        return
                    }
                    val body = res.body?.string().orEmpty()
                    if (cont.isActive) {
                        cont.resume(body)
                    }
                }
            }
        })
    }

    suspend fun syncStatus(ip: String): Result<Pair<BulbStatePatch, Long>> =
        executeCommand(ip, "Status 11").map { res ->
            parseStatusPatch(res.json) to res.latencyMs
        }

    suspend fun setPower(ip: String, powerCommand: PowerCommand): Result<Pair<BulbStatePatch, Long>> {
        val cmd = "Backlog Fade 1; Speed 5; ${powerCommand.command}"
        return executeCommand(ip, cmd).map { res ->
            val parsed = parseStatusPatch(res.json)
            val fallbackPower = when (powerCommand) {
                PowerCommand.ON -> true
                PowerCommand.OFF -> false
                PowerCommand.TOGGLE -> null
            }
            parsed.copy(
                isPoweredOn = parsed.isPoweredOn ?: fallbackPower,
                fadeEnabled = true,
                speed = 5
            ) to res.latencyMs
        }
    }

    suspend fun setDimmer(
        ip: String,
        value: Int,
        resetScheme: Boolean = false,
        ensureSmoothFade: Boolean = true
    ): Result<Pair<BulbStatePatch, Long>> {
        val clamped = value.coerceIn(0, 100)
        val cmd = when {
            resetScheme && ensureSmoothFade -> "Backlog Scheme 0; Fade 1; Speed 5; Dimmer $clamped"
            ensureSmoothFade -> "Backlog Fade 1; Speed 5; Dimmer $clamped"
            resetScheme -> "Backlog Scheme 0; Dimmer $clamped"
            else -> "Dimmer $clamped"
        }
        return executeCommand(ip, cmd).map { res ->
            val patch = parseStatusPatch(res.json)
            patch.copy(
                scheme = if (resetScheme) 0 else patch.scheme,
                fadeEnabled = if (ensureSmoothFade) true else patch.fadeEnabled,
                speed = if (ensureSmoothFade) 5 else patch.speed,
                dimmer = patch.dimmer ?: clamped
            ) to res.latencyMs
        }
    }

    suspend fun setColorHex(
        ip: String,
        hex6: String,
        resetScheme: Boolean = false,
        ensureSmoothFade: Boolean = true
    ): Result<Pair<BulbStatePatch, Long>> {
        val cleanHex = hex6.trim().removePrefix("#").uppercase().take(6).padStart(6, '0')
        val cmd = when {
            resetScheme && ensureSmoothFade -> "Backlog Scheme 0; Fade 1; Speed 5; Color $cleanHex"
            ensureSmoothFade -> "Backlog Fade 1; Speed 5; Color $cleanHex"
            resetScheme -> "Backlog Scheme 0; Color $cleanHex"
            else -> "Color $cleanHex"
        }
        return executeCommand(ip, cmd).map { res ->
            val patch = parseStatusPatch(res.json)
            patch.copy(
                scheme = if (resetScheme) 0 else patch.scheme,
                fadeEnabled = if (ensureSmoothFade) true else patch.fadeEnabled,
                speed = if (ensureSmoothFade) 5 else patch.speed,
                rgbHex = patch.rgbHex ?: cleanHex,
                mode = LightMode.RGB
            ) to res.latencyMs
        }
    }

    suspend fun setColorTemperature(
        ip: String,
        ct: Int,
        resetScheme: Boolean = false,
        ensureSmoothFade: Boolean = true
    ): Result<Pair<BulbStatePatch, Long>> {
        val clamped = ct.coerceIn(TasmotaPresets.CT_MIN_COOL, TasmotaPresets.CT_MAX_WARM)
        val cmd = when {
            resetScheme && ensureSmoothFade -> "Backlog Scheme 0; Fade 1; Speed 5; CT $clamped"
            ensureSmoothFade -> "Backlog Fade 1; Speed 5; CT $clamped"
            resetScheme -> "Backlog Scheme 0; CT $clamped"
            else -> "CT $clamped"
        }
        return executeCommand(ip, cmd).map { res ->
            val patch = parseStatusPatch(res.json)
            patch.copy(
                scheme = if (resetScheme) 0 else patch.scheme,
                fadeEnabled = if (ensureSmoothFade) true else patch.fadeEnabled,
                speed = if (ensureSmoothFade) 5 else patch.speed,
                ct = patch.ct ?: clamped,
                mode = LightMode.WHITE
            ) to res.latencyMs
        }
    }

    suspend fun initDancePartyMode(ip: String): Result<Long> =
        executeCommand(ip, "Backlog Power ON; Scheme 0; Fade 0; Speed 1").map { it.latencyMs }

    suspend fun sendDancePartyFrame(ip: String, hex6: String, dimmer: Int): Result<Long> {
        val cleanHex = hex6.trim().removePrefix("#").uppercase().take(6).padStart(6, '0')
        val clampedDimmer = dimmer.coerceIn(1, 100)
        return executeCommand(ip, "Backlog Color $cleanHex; Dimmer $clampedDimmer").map { it.latencyMs }
    }

    suspend fun restoreSmoothTransitions(ip: String): Result<Long> =
        executeCommand(ip, "Backlog Fade 1; Speed 5").map { it.latencyMs }

    suspend fun initMusicSyncMode(ip: String): Result<Long> =
        executeCommand(ip, "Backlog Power ON; Scheme 0; Fade 0; Speed 1").map { it.latencyMs }

    suspend fun sendMusicBeat(ip: String, hex6: String, dimmer: Int): Result<Long> {
        val cleanHex = hex6.trim().removePrefix("#").uppercase().take(6).padStart(6, '0')
        val clampedDimmer = dimmer.coerceIn(40, 100)
        return executeCommand(ip, "Backlog Color $cleanHex; Dimmer $clampedDimmer").map { it.latencyMs }
    }

    suspend fun initAmbilightMode(ip: String): Result<Long> =
        executeCommand(ip, "Backlog Power ON; Scheme 0; Fade 0; Speed 1").map { it.latencyMs }

    suspend fun sendAmbilightColor(ip: String, hex6: String): Result<Long> {
        val cleanHex = hex6.trim().removePrefix("#").uppercase().take(6).padStart(6, '0')
        return executeCommand(ip, "Color $cleanHex").map { it.latencyMs }
    }

    /**
     * Updates ONLY Latitude and Longitude on Tasmota.
     * NEVER sends `Timers 1` here — global timer activation is strictly separated so changing
     * location cannot accidentally arm unrelated timers (including Action 3 Blink/Rule timers).
     */
    suspend fun configureSunLocation(ip: String, latitude: String, longitude: String): Result<Long> =
        executeCommand(ip, buildSunLocationCommand(latitude, longitude))
            .map { it.latencyMs }

    suspend fun fetchTimeStatus(ip: String): Result<BulbTimeStatus> =
        executeCommand(ip, "Status 7").map { res ->
            parseTimeStatus(res.json)
        }

    suspend fun setSunsetSunriseTimers(ip: String, enable: Boolean): Result<Long> {
        val enableInt = if (enable) 1 else 0
        val sunsetCmd =
            """Timer15 {"Enable":$enableInt,"Mode":2,"Time":"00:00","Window":0,"Days":"1111111","Repeat":1,"Output":1,"Action":1}"""
        val sunriseCmd =
            """Timer16 {"Enable":$enableInt,"Mode":1,"Time":"00:00","Window":0,"Days":"1111111","Repeat":1,"Output":1,"Action":0}"""

        val first = executeCommand(ip, sunsetCmd)
        if (first.isFailure) return first.map { it.latencyMs }
        return executeCommand(ip, sunriseCmd).map { it.latencyMs }
    }

    suspend fun setSmoothTransitions(ip: String, fadeEnabled: Boolean, speed: Int): Result<Long> {
        val fadeInt = if (fadeEnabled) 1 else 0
        val clampedSpeed = speed.coerceIn(1, 40)
        return executeCommand(ip, "Backlog Fade $fadeInt; Speed $clampedSpeed").map { it.latencyMs }
    }

    suspend fun sendBacklog(ip: String, backlogCommand: String): Result<Long> =
        executeCommand(ip, backlogCommand).map { it.latencyMs }

    suspend fun fetchTimers(ip: String): Result<TimersPayload> =
        executeCommand(ip, "Timers").map { res ->
            parseTimersPayload(res.json)
        }

    suspend fun setGlobalTimersEnabled(ip: String, enabled: Boolean): Result<Boolean> {
        val cmd = if (enabled) "Timers ON" else "Timers OFF"
        return executeCommand(ip, cmd).map { res ->
            res.json.optString("Timers", if (enabled) "ON" else "OFF").equals("ON", ignoreCase = true)
        }
    }

    suspend fun saveTimer(ip: String, timer: HardwareTimer): Result<HardwareTimer> {
        val safeId = timer.id.coerceIn(1, 16)
        val cmd = "Timer$safeId ${timer.toTasmotaJson()}"
        return executeCommand(ip, cmd).map { res ->
            val key = "Timer$safeId"
            val obj = res.json.optJSONObject(key)
            if (obj != null) {
                HardwareTimer(
                    id = safeId,
                    enable = obj.optInt("Enable", if (timer.enable) 1 else 0) == 1,
                    mode = obj.optInt("Mode", timer.mode),
                    time = obj.optString("Time", timer.time).ifBlank { timer.time },
                    window = obj.optInt("Window", timer.window).coerceIn(0, 15),
                    days = obj.optString("Days", timer.days).padEnd(7, '0').take(7),
                    repeat = obj.optInt("Repeat", timer.repeat).let { if (it == 0) 0 else 1 },
                    output = obj.optInt("Output", timer.output).coerceIn(1, 16),
                    action = obj.optInt("Action", timer.action).coerceIn(
                        HardwareTimer.ACTION_OFF,
                        HardwareTimer.ACTION_BLINK_OR_RULE
                    )
                )
            } else {
                timer.copy(id = safeId)
            }
        }
    }
}
