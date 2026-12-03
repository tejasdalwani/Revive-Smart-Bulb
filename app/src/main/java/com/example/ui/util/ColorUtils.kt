package com.example.ui.util

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.example.data.model.TasmotaPresets
import kotlin.math.roundToInt

object ColorUtils {

    private val WarmCandleColor = Color(0xFFFF9A3C)
    private val WarmWhiteColor = Color(0xFFFFC987)
    private val NeutralWhiteColor = Color(0xFFFFEBD6)
    private val CoolDaylightColor = Color(0xFFD6EEFF)

    /**
     * Converts Tasmota Mired Color Temperature (500 warmest .. 153 coolest) into a representative preview Color.
     */
    fun ctToColor(ct: Int): Color {
        val clamped = ct.coerceIn(TasmotaPresets.CT_MIN_COOL, TasmotaPresets.CT_MAX_WARM)
        val t = (TasmotaPresets.CT_MAX_WARM - clamped).toFloat() /
            (TasmotaPresets.CT_MAX_WARM - TasmotaPresets.CT_MIN_COOL).toFloat()
        return when {
            t < 0.33f -> lerp(WarmCandleColor, WarmWhiteColor, t / 0.33f)
            t < 0.68f -> lerp(WarmWhiteColor, NeutralWhiteColor, (t - 0.33f) / 0.35f)
            else -> lerp(NeutralWhiteColor, CoolDaylightColor, (t - 0.68f) / 0.32f)
        }
    }

    /**
     * Converts Tasmota Mired CT (153..500) to approximate Kelvin (6500K..2000K).
     */
    fun ctToKelvin(ct: Int): Int {
        val clamped = ct.coerceIn(TasmotaPresets.CT_MIN_COOL, TasmotaPresets.CT_MAX_WARM)
        return (1_000_000.0 / clamped).roundToInt()
    }

    /**
     * Maps slider position [0f (Warmest) .. 1f (Coolest)] to Tasmota CT [500 .. 153].
     */
    fun sliderFractionToCt(fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        val span = TasmotaPresets.CT_MAX_WARM - TasmotaPresets.CT_MIN_COOL
        return (TasmotaPresets.CT_MAX_WARM - (f * span)).roundToInt()
            .coerceIn(TasmotaPresets.CT_MIN_COOL, TasmotaPresets.CT_MAX_WARM)
    }

    /**
     * Maps Tasmota CT [500 .. 153] to slider position [0f (Warmest) .. 1f (Coolest)].
     */
    fun ctToSliderFraction(ct: Int): Float {
        val clamped = ct.coerceIn(TasmotaPresets.CT_MIN_COOL, TasmotaPresets.CT_MAX_WARM)
        val span = (TasmotaPresets.CT_MAX_WARM - TasmotaPresets.CT_MIN_COOL).toFloat()
        return ((TasmotaPresets.CT_MAX_WARM - clamped) / span).coerceIn(0f, 1f)
    }

    /**
     * Parses a 6-character RGB hex string (with or without leading '#') into a Compose Color.
     */
    fun hexToColor(hex: String, fallback: Color = WarmCandleColor): Color {
        val clean = hex.trim().removePrefix("#").take(6)
        if (clean.length != 6) return fallback
        return try {
            val rgb = clean.toLong(16)
            Color(0xFF000000L or rgb)
        } catch (_: NumberFormatException) {
            fallback
        }
    }

    /**
     * Converts HSV (hue 0..360, sat 0..1, val 0..1) into an uppercase 6-digit RGB hex string.
     */
    fun hsvToHex(hue: Float, saturation: Float, value: Float = 1f): String {
        val h = ((hue % 360f) + 360f) % 360f
        val s = saturation.coerceIn(0f, 1f)
        val v = value.coerceIn(0f, 1f)

        val c = v * s
        val x = c * (1f - kotlin.math.abs((h / 60f) % 2f - 1f))
        val m = v - c

        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }

        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return "%02X%02X%02X".format(r, g, b)
    }

    /**
     * Converts a 6-character RGB hex string to Pair(hue 0..360, saturation 0..1).
     */
    fun hexToHueSaturation(hex: String): Pair<Float, Float> {
        val clean = hex.trim().removePrefix("#").take(6)
        if (clean.length != 6) return 32f to 0.75f
        val rgb = clean.toIntOrNull(16) ?: return 32f to 0.75f
        val r = ((rgb shr 16) and 0xFF) / 255f
        val g = ((rgb shr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f

        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min

        val hue = when {
            delta == 0f -> 0f
            max == r -> 60f * (((g - b) / delta) % 6f)
            max == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val sat = if (max == 0f) 0f else delta / max
        return hue to sat.coerceIn(0f, 1f)
    }
}
