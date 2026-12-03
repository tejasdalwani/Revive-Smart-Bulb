package com.example.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class BeatAnalysisFrame(
    val normalizedLevel: Float,
    val beatDetected: Boolean,
    val shouldDispatch: Boolean,
    val colorHex: String?,
    val dimmer: Int?
)

/**
 * 2nd-order Butterworth IIR Biquad filter (Direct Form II Transposed).
 */
private class BiquadFilter(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun process(input: Double): Double {
        val output = b0 * input + z1
        z1 = b1 * input - a1 * output + z2
        z2 = b2 * input - a2 * output
        return output
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    companion object {
        private const val BUTTERWORTH_Q = 0.7071067811865476 // 1 / sqrt(2)

        fun butterworthLowPass(sampleRateHz: Int, cutoffHz: Double): BiquadFilter {
            val w0 = 2.0 * PI * cutoffHz / sampleRateHz.toDouble()
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * BUTTERWORTH_Q)
            val a0 = 1.0 + alpha
            return BiquadFilter(
                b0 = ((1.0 - cosW0) / 2.0) / a0,
                b1 = (1.0 - cosW0) / a0,
                b2 = ((1.0 - cosW0) / 2.0) / a0,
                a1 = (-2.0 * cosW0) / a0,
                a2 = (1.0 - alpha) / a0
            )
        }

        fun butterworthHighPass(sampleRateHz: Int, cutoffHz: Double): BiquadFilter {
            val w0 = 2.0 * PI * cutoffHz / sampleRateHz.toDouble()
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * BUTTERWORTH_Q)
            val a0 = 1.0 + alpha
            return BiquadFilter(
                b0 = ((1.0 + cosW0) / 2.0) / a0,
                b1 = -(1.0 + cosW0) / a0,
                b2 = ((1.0 + cosW0) / 2.0) / a0,
                a1 = (-2.0 * cosW0) / a0,
                a2 = (1.0 - alpha) / a0
            )
        }
    }
}

/**
 * Bass-only real-time beat detector modeled after Avee Player:
 * - Isolates strictly 40 Hz – 150 Hz kick/bass frequencies via cascaded 2nd-order Butterworth filters,
 *   heavily rejecting vocals/lyrics (300 Hz – 3,000 Hz).
 * - Uses an adaptive 1-second rolling energy ring buffer so beats trigger sharply on drops
 *   and stay steady during quiet vocals.
 * - Throttles HTTP dispatches to max 1 request per 190ms (180–200ms) and maps Dimmer to 40–100.
 */
class BeatDetector(
    sampleRateHz: Int = 44_100,
    private val minIntervalMs: Long = MIN_COMMAND_INTERVAL_MS
) {
    // 40 Hz 2nd-order Butterworth HPF + cascaded 150 Hz 2nd-order Butterworth LPFs (24 dB/oct rolloff)
    private val hpf40 = BiquadFilter.butterworthHighPass(sampleRateHz, 40.0)
    private val lpf150Stage1 = BiquadFilter.butterworthLowPass(sampleRateHz, 150.0)
    private val lpf150Stage2 = BiquadFilter.butterworthLowPass(sampleRateHz, 150.0)

    // ~1.0 second moving average window (43 frames * 23.2ms @ 1024 samples / 44.1kHz)
    private val historyWindow = FloatArray(HISTORY_FRAMES)
    private var historyIndex = 0
    private var historyFilled = 0
    private var historySum = 0f

    private var lastDispatchMs: Long = 0L
    private var colorCursor: Int = -1

    fun reset() {
        hpf40.reset()
        lpf150Stage1.reset()
        lpf150Stage2.reset()
        historyWindow.fill(0f)
        historyIndex = 0
        historyFilled = 0
        historySum = 0f
        lastDispatchMs = 0L
        colorCursor = -1
    }

    /**
     * Analyzes a 16-bit PCM mono buffer isolating strictly 40 Hz – 150 Hz bass energy.
     */
    fun analyze(
        samples: ShortArray,
        sampleCount: Int,
        sensitivity: Float,
        nowMs: Long
    ): BeatAnalysisFrame {
        if (sampleCount <= 0) {
            return BeatAnalysisFrame(
                normalizedLevel = 0f,
                beatDetected = false,
                shouldDispatch = false,
                colorHex = null,
                dimmer = null
            )
        }

        val count = sampleCount.coerceAtMost(samples.size)
        var bassEnergySumSq = 0.0

        for (i in 0 until count) {
            val raw = samples[i] / 32768.0
            val hp = hpf40.process(raw)
            val lp1 = lpf150Stage1.process(hp)
            val bassOnly = lpf150Stage2.process(lp1)
            bassEnergySumSq += bassOnly * bassOnly
        }

        // Instantaneous 40–150 Hz bass RMS energy
        val bassRms = sqrt(bassEnergySumSq / count).toFloat()
        val visualLevel = (bassRms * 4.2f).coerceIn(0f, 1f)

        // Compare current bass energy against the recent 1-second rolling average BEFORE pushing current frame
        val avgEnergy1s = if (historyFilled > 0) (historySum / historyFilled) else 0.015f

        val clampedSens = sensitivity.coerceIn(0f, 1f)
        // Higher sensitivity => lower multiplier (1.28x) & lower floor (0.015f)
        // Lower sensitivity  => higher multiplier (2.20x) & higher floor (0.065f)
        val adaptiveMultiplier = 2.20f - (clampedSens * 0.92f)
        val noiseFloor = 0.065f - (clampedSens * 0.050f)
        val threshold = maxOf(noiseFloor, avgEnergy1s * adaptiveMultiplier)

        val isBeat = bassRms >= threshold

        // Push current bass energy into the 1-second circular buffer
        if (historyFilled < HISTORY_FRAMES) {
            historyWindow[historyIndex] = bassRms
            historySum += bassRms
            historyFilled++
        } else {
            historySum -= historyWindow[historyIndex]
            historyWindow[historyIndex] = bassRms
            historySum += bassRms
        }
        historyIndex = (historyIndex + 1) % HISTORY_FRAMES

        val throttleClear = (nowMs - lastDispatchMs) >= minIntervalMs
        if (isBeat && throttleClear) {
            lastDispatchMs = nowMs
            val colorHex = nextVibrantColor()
            val spikeRatio = ((bassRms - threshold) / (threshold + 0.04f)).coerceIn(0f, 1f)
            val amplitudeFactor = (bassRms * 3.0f).coerceIn(0f, 1f)
            val intensity = ((spikeRatio * 0.55f) + (amplitudeFactor * 0.45f)).coerceIn(0f, 1f)
            val dimmer = (40 + (intensity * 60f)).roundToInt().coerceIn(40, 100)

            return BeatAnalysisFrame(
                normalizedLevel = visualLevel,
                beatDetected = true,
                shouldDispatch = true,
                colorHex = colorHex,
                dimmer = dimmer
            )
        }

        return BeatAnalysisFrame(
            normalizedLevel = visualLevel,
            beatDetected = isBeat,
            shouldDispatch = false,
            colorHex = null,
            dimmer = null
        )
    }

    private fun nextVibrantColor(): String {
        colorCursor = (colorCursor + 1) % PARTY_PALETTE.size
        return PARTY_PALETTE[colorCursor]
    }

    companion object {
        const val MIN_COMMAND_INTERVAL_MS = 190L
        private const val HISTORY_FRAMES = 43

        val PARTY_PALETTE = listOf(
            "FF0055", // Electric Magenta
            "00F0FF", // Laser Cyan
            "FF6A00", // Solar Orange
            "8A00FF", // Ultraviolet
            "00FF66", // Neon Mint
            "FF00CC", // Hot Pink
            "FFE600", // Acid Yellow
            "0066FF", // Hyper Cobalt
            "FF1A1A", // Strobe Red
            "4DFF00"  // Volt Lime
        )
    }
}
