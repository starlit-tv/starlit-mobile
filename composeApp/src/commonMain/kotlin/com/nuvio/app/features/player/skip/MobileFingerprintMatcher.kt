// SPDX-FileCopyrightText: 2022 ConfusedPolarBear
// SPDX-FileCopyrightText: 2024-2026 rlauuzo
// SPDX-FileCopyrightText: 2024-2026 AbandonedCart
// SPDX-FileCopyrightText: 2024-2026 Kilian von Pflugk
// SPDX-FileCopyrightText: 2026 mani
// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.player.skip

import kotlin.math.abs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Relative-offset and dense-run matching adapted from Intro Skipper's GPL-3.0
 * ChromaprintAnalyzer, as used by Starlit's desktop detector.
 * https://github.com/intro-skipper/intro-skipper/blob/a6e8fbadae11bb873f00dfca5c467195186b1942/IntroSkipper/Analyzers/ChromaprintAnalyzer.cs
 * Mobile uses its own PCM spectral points, not Chromaprint's format.
 */
internal object MobileFingerprintMatcher {
    private const val MIN_SECONDS = 15.0
    private const val EDGE_GUARD = 2.0
    private const val MAX_DIFFERENCES = 4
    private const val MAX_GAP = 5
    private const val MIN_DENSITY = 0.9

    internal data class Match(val start: Double, val end: Double)
    private data class Run(val start: Int, val last: Int, val matches: Int, val shift: Int) {
        val length: Int get() = last - start + 1
        val seconds: Double get() = length * FINGERPRINT_POINT_SECONDS
    }

    suspend fun match(left: IntArray, right: IntArray, maximumSeconds: Double): Match? {
        if (left.size !in 1..FINGERPRINT_MAX_POINTS || right.size !in 1..FINGERPRINT_MAX_POINTS) return null
        val candidates = mutableListOf<Run>()
        for (shift in -left.lastIndex..right.lastIndex) {
            if (shift % 32 == 0) currentCoroutineContext().ensureActive()
            bestRun(left, right, shift)?.let(candidates::add)
        }
        val best = candidates.maxByOrNull { it.length } ?: return null
        if (best.seconds !in MIN_SECONDS..maximumSeconds) return null
        // Refuse equally plausible positions or an effectively identical episode.
        if (candidates.any {
                it.length >= best.length * 0.9 && (
                    abs(it.start - best.start) * FINGERPRINT_POINT_SECONDS > 4.0 ||
                        abs(it.shift - best.shift) * FINGERPRINT_POINT_SECONDS > 4.0
                    )
            }) return null
        return Match(best.start * FINGERPRINT_POINT_SECONDS, (best.last + 1) * FINGERPRINT_POINT_SECONDS)
    }

    private fun bestRun(left: IntArray, right: IntArray, shift: Int): Run? {
        var best: Run? = null
        var start = -1
        var last = -1
        var count = 0
        fun consider() {
            if (start < 0) return
            val run = Run(start, last, count, shift)
            if (run.seconds < MIN_SECONDS || run.matches.toDouble() / run.length < MIN_DENSITY ||
                run.length <= (best?.length ?: 0)
            ) return
            val distinct = (start..last).mapTo(HashSet()) { left[it] }
            distinct.remove(INVALID_FINGERPRINT_POINT)
            if (distinct.size < minOf(64, run.length / 4)) return
            best = run
        }
        for (i in maxOf(0, -shift) until minOf(left.size, right.size - shift)) {
            val a = left[i]
            val b = right[i + shift]
            if (a == INVALID_FINGERPRINT_POINT || b == INVALID_FINGERPRINT_POINT ||
                (a xor b).countOneBits() > MAX_DIFFERENCES
            ) continue
            if (start == -1 || i - last > MAX_GAP) {
                consider()
                start = i
                count = 0
            }
            last = i
            count++
        }
        consider()
        return best
    }

    /** Two distinct neighbor episodes must agree; learned markers remain manual-only. */
    suspend fun consensus(
        current: MobileFingerprintWindow,
        references: List<MobileFingerprintWindow>,
        tail: Boolean,
    ): SkipInterval? {
        if (references.size != 2) return null
        val maximum = if (tail) 150.0 else 120.0
        val matches = references.map { match(current.points, it.points, maximum) ?: return null }
        val (first, second) = matches
        if (abs(first.start - second.start) > 3.0 || abs(first.end - second.end) > 3.0) return null
        val offset = current.offsetMs / 1000.0
        val start = offset + matches.maxOf { it.start } + EDGE_GUARD
        val end = offset + matches.minOf { it.end } - EDGE_GUARD
        if (end - start < MIN_SECONDS || start < offset || end >= current.durationMs / 1000.0) return null
        return SkipInterval(start, end, if (tail) "outro" else "intro", MOBILE_FINGERPRINT_PROVIDER)
    }
}
