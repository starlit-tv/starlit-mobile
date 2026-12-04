package com.nuvio.app.features.player.skip

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin

internal const val FINGERPRINT_WINDOW_MS = 180_000L
internal const val FINGERPRINT_MIN_DURATION_MS = 600_000L
internal const val FINGERPRINT_RATE = 8_000
internal const val FINGERPRINT_FRAME = 1_024
internal const val FINGERPRINT_POINT_SECONDS = FINGERPRINT_FRAME.toDouble() / FINGERPRINT_RATE
internal const val FINGERPRINT_MAX_POINTS = (FINGERPRINT_WINDOW_MS * FINGERPRINT_RATE / 1000 / FINGERPRINT_FRAME).toInt()
internal const val INVALID_FINGERPRINT_POINT = -1

internal data class MobileFingerprintWindow(
    val durationMs: Long,
    val offsetMs: Long,
    val points: IntArray,
)

/** Only the current PCM frame is retained. The fingerprint is not a recording. */
internal class MobilePcmFingerprint(private val durationMs: Long, private val offsetMs: Long) {
    private val spectrum = FingerprintSpectrum()
    private val frame = DoubleArray(FINGERPRINT_FRAME)
    private val points = IntArray(FINGERPRINT_MAX_POINTS)
    private val targetSamples = FINGERPRINT_WINDOW_MS * FINGERPRINT_RATE / 1000
    private var cursor = 0L
    private var used = 0
    private var count = 0
    private var valid = true

    val complete: Boolean get() = cursor >= targetSamples

    /** Timestamped interleaved signed 16-bit PCM, from a single decoded track. */
    fun append(
        timestampUs: Long, sampleRate: Int, channels: Int, sampleCount: Int, sampleAt: (Int) -> Int,
    ): Boolean {
        if (!valid || sampleRate !in 8_000..192_000 || channels !in 1..8 ||
            timestampUs !in -2_000_000L..86_401_000_000L ||
            sampleCount <= 0 || sampleCount % channels != 0 || sampleCount > 2_000_000
        ) return invalidate()
        val inputFrames = sampleCount / channels
        val base = ((timestampUs - offsetMs * 1_000) * FINGERPRINT_RATE / 1_000_000.0).roundToLong()
        val end = base + (inputFrames.toLong() * FINGERPRINT_RATE / sampleRate)
        if (end <= cursor || complete) return true
        // Discontinuous timestamps are unsafe: do not infer a shifted boundary.
        if (base > cursor + FINGERPRINT_RATE / 10) return invalidate()
        while (cursor < minOf(base, targetSamples)) put(0.0)
        while (cursor < minOf(end, targetSamples)) {
            val first = ((cursor - base) * sampleRate / FINGERPRINT_RATE).toInt()
            val last = (((cursor - base + 1) * sampleRate / FINGERPRINT_RATE).toInt())
                .coerceIn(first + 1, inputFrames)
            var sum = 0.0
            for (i in first * channels until last * channels) sum += sampleAt(i)
            put(sum / ((last - first) * channels * 32768.0))
        }
        return true
    }

    private fun invalidate(): Boolean {
        valid = false
        return false
    }

    private fun put(value: Double) {
        frame[used++] = value
        cursor++
        if (used == FINGERPRINT_FRAME) {
            points[count++] = spectrum.point(frame)
            used = 0
        }
    }

    fun finish(): MobileFingerprintWindow? {
        // Allow decoder padding, but never accept a partially fetched window.
        if (!valid || cursor < targetSamples - 2 * FINGERPRINT_RATE ||
            count !in (FINGERPRINT_MAX_POINTS - 16)..FINGERPRINT_MAX_POINTS
        ) return null
        return MobileFingerprintWindow(durationMs, offsetMs, points.copyOf(count))
    }
}

/** Fixed 128 ms time bins; spectral rank comparisons tolerate gain changes. */
private class FingerprintSpectrum {
    private val real = DoubleArray(FINGERPRINT_FRAME)
    private val imag = DoubleArray(FINGERPRINT_FRAME)
    private val window = DoubleArray(FINGERPRINT_FRAME) {
        0.5 - 0.5 * cos(2 * PI * it / (FINGERPRINT_FRAME - 1))
    }
    private val reverse = IntArray(FINGERPRINT_FRAME) { index ->
        var bits = index
        var result = 0
        repeat(10) { result = (result shl 1) or (bits and 1); bits = bits shr 1 }
        result
    }
    private val cosines = DoubleArray(FINGERPRINT_FRAME / 2) { cos(2 * PI * it / FINGERPRINT_FRAME) }
    private val sines = DoubleArray(FINGERPRINT_FRAME / 2) { -sin(2 * PI * it / FINGERPRINT_FRAME) }
    private val edges = intArrayOf(4, 6, 9, 13, 18, 25, 35, 48, 66, 90, 120, 160, 210, 270, 350, 450, 512)
    private val energies = DoubleArray(edges.size - 1)

    fun point(frame: DoubleArray): Int {
        if (frame.sumOf { it * it } / frame.size < 0.000001) return INVALID_FINGERPRINT_POINT
        for (i in frame.indices) {
            real[reverse[i]] = frame[i] * window[i]
            imag[reverse[i]] = 0.0
        }
        transform()
        for (i in energies.indices) {
            var energy = 0.0
            for (j in edges[i] until edges[i + 1]) energy += real[j] * real[j] + imag[j] * imag[j]
            energies[i] = energy / (edges[i + 1] - edges[i])
        }
        var result = 0
        for (step in 1..2) {
            for (i in 0 until energies.size - step) {
                result = (result shl 1) or if (energies[i] > energies[i + step]) 1 else 0
            }
        }
        for (i in 0..1) result = (result shl 1) or if (energies[i * 4] > energies[12 + i]) 1 else 0
        return result
    }

    private fun transform() {
        var length = 2
        while (length <= FINGERPRINT_FRAME) {
            val half = length / 2
            val stride = FINGERPRINT_FRAME / length
            for (start in 0 until FINGERPRINT_FRAME step length) {
                for (j in 0 until half) {
                    val a = start + j
                    val b = a + half
                    val wr = cosines[j * stride]
                    val wi = sines[j * stride]
                    val tr = real[b] * wr - imag[b] * wi
                    val ti = real[b] * wi + imag[b] * wr
                    real[b] = real[a] - tr
                    imag[b] = imag[a] - ti
                    real[a] += tr
                    imag[a] += ti
                }
            }
            length *= 2
        }
    }
}
