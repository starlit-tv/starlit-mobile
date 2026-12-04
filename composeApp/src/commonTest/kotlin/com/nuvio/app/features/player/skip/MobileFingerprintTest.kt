package com.nuvio.app.features.player.skip

import com.nuvio.app.features.player.MobileFingerprintPlaybackBinding
import com.nuvio.app.features.player.MobileFingerprintPlaybackResult
import com.nuvio.app.features.player.PlaybackKey
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class MobileFingerprintTest {
    @Test
    fun shiftedPcmThemeMatchesTwoIndependentEpisodesAcrossSampleRates() = runTest {
        val current = pcmWindow(200, 8_000, 1.0, 3)
        val first = pcmWindow(50, 16_000, 0.7, 3)
        val second = pcmWindow(400, 8_000, 0.5, 3)
        val result = assertNotNull(MobileFingerprintMatcher.consensus(current, listOf(first, second), false))
        assertEquals(MOBILE_FINGERPRINT_PROVIDER, result.provider)
        assertTrue(result.startTime in 27.0..29.0, "start=${result.startTime}")
        assertTrue(result.endTime in 53.0..56.0, "end=${result.endTime}")
        assertFalse(result.shouldAutoSkip(setOf(AutoSkipSegmentType.INTRO)))
        assertNull(MobileFingerprintMatcher.consensus(current, listOf(first), false))
    }

    @Test
    fun rejectsUnrelatedSilenceAndWholeWindowMatches() = runTest {
        val random = Random(82)
        val current = IntArray(FINGERPRINT_MAX_POINTS) { random.nextInt().ushr(1) }
        val unrelated = IntArray(FINGERPRINT_MAX_POINTS) { random.nextInt().ushr(1) }
        assertNull(MobileFingerprintMatcher.match(current, unrelated, 120.0))
        assertNull(MobileFingerprintMatcher.match(current, current.copyOf(), 120.0))
        assertNull(MobileFingerprintMatcher.match(IntArray(1000) { -1 }, IntArray(1000) { -1 }, 120.0))
        val repeated = IntArray(1000) { 0x12345678 }
        assertNull(MobileFingerprintMatcher.match(repeated, repeated, 120.0))
    }

    @Test
    fun refusesIncompleteOrDiscontinuousPcm() {
        val builder = MobilePcmFingerprint(600_000, 0)
        assertTrue(builder.append(0, 8_000, 1, 1024) { 0 })
        assertNull(builder.finish())
        assertFalse(builder.append(1_000_000, 8_000, 1, 1024) { 0 })
        assertNull(builder.finish())
    }

    @Test
    fun inferredEndingCannotExtendSeekOrStartNextEpisode() {
        val learned = SkipInterval(1_020.0, 1_080.0, "outro", MOBILE_FINGERPRINT_PROVIDER)
        val postCredits = SkipInterval(1_100.0, 1_150.0, "post-credits", "chapters")
        val duration = 1_200_000L
        assertEquals(1_080_000L, assertNotNull(learned.internalSkipAction(listOf(learned, postCredits), duration)).targetMs)
        assertFalse(learned.shouldAutoSkip(setOf(AutoSkipSegmentType.OUTRO)))
        assertFalse(PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
            1_030_000, duration, listOf(learned), NextEpisodeThresholdMode.SMART, 90f, 2f,
        ))
        assertFalse(PlayerNextEpisodeRules.shouldAutomaticallyPlayNextEpisode(
            1_030_000, duration, listOf(learned), NextEpisodeThresholdMode.MINUTES_BEFORE_END, 90f, 2f,
        ))
        assertEquals(listOf(learned, postCredits), mergeMobileFingerprintIntervals(listOf(postCredits), listOf(learned), duration))
        val trusted = learned.copy(provider = "chapters", startTime = 1_022.0)
        assertEquals(listOf(trusted), mergeMobileFingerprintIntervals(listOf(trusted), listOf(learned), duration))
        assertNull(learned.copy(endTime = 1_200.0).internalSkipAction(emptyList(), duration))
    }

    @Test
    fun cacheIsBoundedAndClosingRejectsLateWrites() {
        val cache = MobileFingerprintCache()
        val window = MobileFingerprintWindow(600_000, 0, intArrayOf(123))
        repeat(13) { assertTrue(cache.put("file-$it", false, window)) }
        assertNull(cache.get("file-0", false))
        assertEquals(window, cache.get("file-12", false))
        cache.close()
        assertNull(cache.get("file-12", false))
        assertFalse(cache.put("late", false, window))
    }

    @Test
    fun lateResultsCannotCrossPlaybackOrProfileScopes() {
        val scope = MobileFingerprintScope("https://server.example", "account", 1, "profile", 3)
        val binding = MobileFingerprintPlaybackBinding(
            PlaybackKey("source", "episode", 1, 2), scope, "file:///episode.mp4", "audio-1", 1_200_000,
        )
        val interval = SkipInterval(20.0, 40.0, "intro", MOBILE_FINGERPRINT_PROVIDER)
        val result = MobileFingerprintPlaybackResult(binding, listOf(interval))
        assertEquals(listOf(interval), result.intervalsFor(binding))
        assertTrue(result.intervalsFor(null).isEmpty())
        val changed = listOf(
            binding.copy(key = binding.key.copy(episodeNumber = 3)),
            binding.copy(source = "file:///other.mp4"),
            binding.copy(audioId = "audio-2"),
            binding.copy(durationMs = 1_300_000),
            binding.copy(scope = scope.copy(server = "https://other.example")),
            binding.copy(scope = scope.copy(userId = "other")),
            binding.copy(scope = scope.copy(profileId = 2)),
            binding.copy(scope = scope.copy(profileIdentity = "new-profile")),
            binding.copy(scope = scope.copy(downloadGeneration = 4)),
        )
        assertTrue(changed.all { result.intervalsFor(it).isEmpty() })
    }

    // Generated audio only. A 30.72 second multi-tone phrase is shifted between
    // windows. Gains and sample rates differ; unrelated portions are silent.
    private fun pcmWindow(startFrame: Int, rate: Int, gain: Double, phraseSeed: Int): MobileFingerprintWindow {
        val builder = MobilePcmFingerprint(1_200_000, 0)
        val samplesPerFrame = (rate * FINGERPRINT_FRAME / FINGERPRINT_RATE)
        val frequencies = intArrayOf(5, 7, 10, 15, 20, 29, 40, 55, 75, 105, 140, 185, 240, 310, 400, 480)
        val waves = frequencies.map { frequency ->
            DoubleArray(samplesPerFrame) { sin(2 * PI * frequency * it / samplesPerFrame) }
        }
        val random = Random(phraseSeed)
        val samples = IntArray(samplesPerFrame)
        repeat(FINGERPRINT_MAX_POINTS) { frame ->
            if (frame in startFrame until startFrame + 240) {
                val amplitudes = DoubleArray(waves.size) { random.nextDouble(0.004, 0.06) }
                for (i in samples.indices) {
                    var value = 0.0
                    for (band in waves.indices) value += waves[band][i] * amplitudes[band]
                    samples[i] = (value * gain * 32767).toInt()
                }
            } else samples.fill(0)
            assertTrue(builder.append(frame * 128_000L, rate, 1, samples.size) { samples[it] })
        }
        return assertNotNull(builder.finish())
    }
}
