package com.example.ambilight

import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * Extracts the dominant vivid/saturated RGB color from downscaled screen capture frames,
 * ignoring near-black and near-white/washed-out pixels so Ambilight colors stay rich.
 */
object ScreenColorExtractor {

    private const val HUE_BINS = 24 // 15-degree hue buckets

    /**
     * Analyzes an RGBA_8888 buffer (such as an Android ImageReader plane) and returns
     * an uppercase 6-digit hex color (e.g. "FF3300"), or null if the frame has no vivid pixels.
     */
    fun extractDominantVividHex(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
        pixelStride: Int,
        rowStride: Int
    ): String? {
        if (width <= 0 || height <= 0 || pixelStride < 4) return null

        val binWeight = FloatArray(HUE_BINS)
        val binR = FloatArray(HUE_BINS)
        val binG = FloatArray(HUE_BINS)
        val binB = FloatArray(HUE_BINS)

        val capacity = rgbaBuffer.limit()

        for (y in 0 until height) {
            val rowOffset = y * rowStride
            for (x in 0 until width) {
                val offset = rowOffset + x * pixelStride
                if (offset + 2 >= capacity) continue

                val r = rgbaBuffer.get(offset).toInt() and 0xFF
                val g = rgbaBuffer.get(offset + 1).toInt() and 0xFF
                val b = rgbaBuffer.get(offset + 2).toInt() and 0xFF

                val maxC = maxOf(r, g, b)
                val minC = minOf(r, g, b)
                val delta = maxC - minC

                // Ignore near-black pixels
                if (maxC < 38) continue
                // Ignore near-white / gray / washed-out pixels
                if (minC > 228) continue
                val saturation = if (maxC == 0) 0f else delta.toFloat() / maxC.toFloat()
                if (saturation < 0.24f) continue

                val brightness = maxC / 255f
                val hue = computeHueDegrees(r, g, b, maxC, delta)
                val bin = ((hue / 360f) * HUE_BINS).toInt().coerceIn(0, HUE_BINS - 1)

                // Weight strongly by saturation^2 * brightness so vivid accents dominate
                val weight = saturation * saturation * brightness
                binWeight[bin] += weight
                binR[bin] += r * weight
                binG[bin] += g * weight
                binB[bin] += b * weight
            }
        }

        var bestBin = -1
        var bestWeight = 0f
        for (i in 0 until HUE_BINS) {
            if (binWeight[i] > bestWeight) {
                bestWeight = binWeight[i]
                bestBin = i
            }
        }

        if (bestBin < 0 || bestWeight <= 0f) return null

        val avgR = (binR[bestBin] / bestWeight).coerceIn(0f, 255f)
        val avgG = (binG[bestBin] / bestWeight).coerceIn(0f, 255f)
        val avgB = (binB[bestBin] / bestWeight).coerceIn(0f, 255f)

        // Normalize to vibrant full-value LED color while preserving exact dominant hue
        return boostForLedHex(avgR, avgG, avgB)
    }

    /**
     * Convenience overload for unit testing with packed RGB/RGBA int arrays (0xAARRGGBB).
     */
    fun extractDominantVividHexFromArgb(pixels: IntArray): String? {
        if (pixels.isEmpty()) return null
        val buf = ByteBuffer.allocate(pixels.size * 4)
        for (px in pixels) {
            buf.put(((px shr 16) and 0xFF).toByte())
            buf.put(((px shr 8) and 0xFF).toByte())
            buf.put((px and 0xFF).toByte())
            buf.put(0xFF.toByte())
        }
        buf.flip()
        return extractDominantVividHex(
            rgbaBuffer = buf,
            width = pixels.size,
            height = 1,
            pixelStride = 4,
            rowStride = pixels.size * 4
        )
    }

    private fun computeHueDegrees(r: Int, g: Int, b: Int, maxC: Int, delta: Int): Float {
        if (delta == 0) return 0f
        val d = delta.toFloat()
        val raw = when (maxC) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * (((b - r) / d) + 2f)
            else -> 60f * (((r - g) / d) + 4f)
        }
        return if (raw < 0f) raw + 360f else raw
    }

    private fun boostForLedHex(r: Float, g: Float, b: Float): String {
        val maxC = maxOf(r, g, b).coerceAtLeast(1f)
        val scale = 255f / maxC
        val nr = (r * scale).roundToInt().coerceIn(0, 255)
        val ng = (g * scale).roundToInt().coerceIn(0, 255)
        val nb = (b * scale).roundToInt().coerceIn(0, 255)
        return "%02X%02X%02X".format(nr, ng, nb)
    }
}
