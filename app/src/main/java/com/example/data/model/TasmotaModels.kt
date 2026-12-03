package com.example.data.model

import androidx.compose.runtime.Immutable

enum class LightMode {
    RGB,
    WHITE
}

enum class PowerCommand(val command: String) {
    ON("Power ON"),
    OFF("Power OFF"),
    TOGGLE("Power TOGGLE")
}

sealed interface ConnectionStatus {
    data object Idle : ConnectionStatus
    data object Syncing : ConnectionStatus
    data class Connected(val latencyMs: Long) : ConnectionStatus
    data class Error(val message: String) : ConnectionStatus
}

@Immutable
data class BulbState(
    val isPoweredOn: Boolean = false,
    val dimmer: Int = 75,
    val rgbHex: String = "FF9A3C",
    val ct: Int = 326,
    val mode: LightMode = LightMode.WHITE,
    val fadeEnabled: Boolean = true,
    val speed: Int = 5,
    val scheme: Int = 0,
    val wifiSsid: String? = null,
    val wifiRssi: Int? = null,
    val lastSyncedEpochMs: Long? = null
)

@Immutable
data class BulbStatePatch(
    val isPoweredOn: Boolean? = null,
    val dimmer: Int? = null,
    val rgbHex: String? = null,
    val ct: Int? = null,
    val mode: LightMode? = null,
    val fadeEnabled: Boolean? = null,
    val speed: Int? = null,
    val scheme: Int? = null,
    val wifiSsid: String? = null,
    val wifiRssi: Int? = null
)

@Immutable
data class HardwareTimer(
    val id: Int,
    val enable: Boolean = false,
    val mode: Int = 0,
    val time: String = "07:00",
    val window: Int = 0,
    val days: String = "1111111",
    val repeat: Int = 1,
    val output: Int = 1,
    val action: Int = 1 // 0 = Off, 1 = On, 2 = Toggle, 3 = Blink/Rule
) {
    val isConfigured: Boolean
        get() = enable || mode != 0 || time != "00:00" || days != "0000000"

    val isBlinkOrRuleAction: Boolean
        get() = action == ACTION_BLINK_OR_RULE

    val isAppManagedSunsetSlot: Boolean
        get() = id == 15 && mode == 2 && time == "00:00" && window == 0 &&
            days == "1111111" && repeat == 1 && output == 1 && action == ACTION_ON

    val isAppManagedSunriseSlot: Boolean
        get() = id == 16 && mode == 1 && time == "00:00" && window == 0 &&
            days == "1111111" && repeat == 1 && output == 1 && action == ACTION_OFF

    fun toTasmotaJson(): String {
        val enableInt = if (enable) 1 else 0
        val sanitizedDays = days.padEnd(7, '0').take(7).map { if (it == '1') '1' else '0' }.joinToString("")
        val sanitizedAction = action.coerceIn(ACTION_OFF, ACTION_BLINK_OR_RULE)
        val sanitizedWindow = window.coerceIn(0, 15)
        val sanitizedRepeat = if (repeat == 0) 0 else 1
        val sanitizedOutput = output.coerceIn(1, 16)
        return """{"Enable":$enableInt,"Mode":$mode,"Time":"$time","Window":$sanitizedWindow,"Days":"$sanitizedDays","Repeat":$sanitizedRepeat,"Output":$sanitizedOutput,"Action":$sanitizedAction}"""
    }

    companion object {
        const val ACTION_OFF = 0
        const val ACTION_ON = 1
        const val ACTION_TOGGLE = 2
        const val ACTION_BLINK_OR_RULE = 3
    }
}

@Immutable
data class TimersPayload(
    val globalEnabled: Boolean,
    val timers: List<HardwareTimer>
)

@Immutable
data class LightingScene(
    val id: String,
    val name: String,
    val subtitle: String,
    val backlogCommand: String,
    val accentHex: Long,
    val secondaryHex: Long,
    val previewMode: LightMode,
    val previewDimmer: Int,
    val previewRgbHex: String? = null,
    val previewCt: Int? = null,
    val targetScheme: Int = 0
)

@Immutable
data class DiscoveredBulb(
    val ip: String,
    val isPoweredOn: Boolean,
    val dimmer: Int,
    val rgbHex: String,
    val ct: Int,
    val wifiSsid: String?,
    val latencyMs: Long
)

@Immutable
data class ScanProgress(
    val subnetPrefix: String = "192.168.1",
    val scannedCount: Int = 0,
    val totalCount: Int = 254,
    val foundBulbs: List<DiscoveredBulb> = emptyList(),
    val isScanning: Boolean = false,
    val hasCompleted: Boolean = false,
    val errorMessage: String? = null
)

object TasmotaPresets {
    const val CT_MIN_COOL = 153
    const val CT_MAX_WARM = 500

    data class ColorSwatch(val name: String, val hex: String, val argb: Long)
    data class WhitePreset(val name: String, val kelvinLabel: String, val ct: Int, val argb: Long)

    val colorSwatches = listOf(
        ColorSwatch("Amber", "FF8C24", 0xFFFF8C24),
        ColorSwatch("Crimson", "FF2E4C", 0xFFFF2E4C),
        ColorSwatch("Sunset", "FF5E3A", 0xFFFF5E3A),
        ColorSwatch("Gold", "FFD43B", 0xFFFFD43B),
        ColorSwatch("Emerald", "1EE396", 0xFF1EE396),
        ColorSwatch("Cyan", "18D8F0", 0xFF18D8F0),
        ColorSwatch("Cobalt", "3B6BFF", 0xFF3B6BFF),
        ColorSwatch("Violet", "9D4DFF", 0xFF9D4DFF),
        ColorSwatch("Magenta", "FF38B8", 0xFFFF38B8)
    )

    val whitePresets = listOf(
        WhitePreset("Candle", "2000K", 500, 0xFFFFA54F),
        WhitePreset("Warm", "2700K", 400, 0xFFFFC57E),
        WhitePreset("Neutral", "3500K", 295, 0xFFFFE4C4),
        WhitePreset("Daylight", "6500K", 153, 0xFFE5F2FF)
    )

    val scenes = listOf(
        LightingScene(
            id = "dance_party",
            name = "Dance Party",
            subtitle = "Instant club vibes • 160ms",
            backlogCommand = "Backlog Power ON; Scheme 0; Fade 0; Speed 1",
            accentHex = 0xFF00F0FF,
            secondaryHex = 0xFF7A00B8,
            previewMode = LightMode.RGB,
            previewDimmer = 100,
            previewRgbHex = "FF0080",
            targetScheme = 0
        ),
        LightingScene(
            id = "movie_night",
            name = "Movie Night",
            subtitle = "Warm cinema glow • 25%",
            backlogCommand = "Backlog Scheme 0; Fade 1; Speed 5; Power ON; CT 480; Dimmer 25",
            accentHex = 0xFFFF9C4A,
            secondaryHex = 0xFF5C2C0C,
            previewMode = LightMode.WHITE,
            previewDimmer = 25,
            previewCt = 480,
            targetScheme = 0
        ),
        LightingScene(
            id = "reading",
            name = "Reading",
            subtitle = "Crisp bright white • 100%",
            backlogCommand = "Backlog Scheme 0; Fade 1; Speed 5; Power ON; CT 250; Dimmer 100",
            accentHex = 0xFFFFE7C2,
            secondaryHex = 0xFF8C6E42,
            previewMode = LightMode.WHITE,
            previewDimmer = 100,
            previewCt = 250,
            targetScheme = 0
        ),
        LightingScene(
            id = "party",
            name = "Party",
            subtitle = "Vivid magenta pulse • 100%",
            backlogCommand = "Backlog Scheme 0; Fade 1; Speed 5; Power ON; Color FF0080; Dimmer 100",
            accentHex = 0xFFFF0080,
            secondaryHex = 0xFF730E48,
            previewMode = LightMode.RGB,
            previewDimmer = 100,
            previewRgbHex = "FF0080",
            targetScheme = 0
        ),
        LightingScene(
            id = "relax",
            name = "Relax",
            subtitle = "Soft amber dusk • 45%",
            backlogCommand = "Backlog Scheme 0; Fade 1; Speed 5; Power ON; CT 450; Dimmer 45",
            accentHex = 0xFFFFA84D,
            secondaryHex = 0xFF703B14,
            previewMode = LightMode.WHITE,
            previewDimmer = 45,
            previewCt = 450,
            targetScheme = 0
        ),
        LightingScene(
            id = "focus",
            name = "Focus",
            subtitle = "Cool daylight • 95%",
            backlogCommand = "Backlog Scheme 0; Fade 1; Speed 5; Power ON; CT 175; Dimmer 95",
            accentHex = 0xFF9AD8FF,
            secondaryHex = 0xFF24577A,
            previewMode = LightMode.WHITE,
            previewDimmer = 95,
            previewCt = 175,
            targetScheme = 0
        ),
        LightingScene(
            id = "nightlight",
            name = "Nightlight",
            subtitle = "Ultra-dim ember • 8%",
            backlogCommand = "Backlog Scheme 0; Fade 1; Speed 5; Power ON; Color FF4500; Dimmer 8",
            accentHex = 0xFFFF5A1F,
            secondaryHex = 0xFF591A06,
            previewMode = LightMode.RGB,
            previewDimmer = 8,
            previewRgbHex = "FF4500",
            targetScheme = 0
        )
    )
}
