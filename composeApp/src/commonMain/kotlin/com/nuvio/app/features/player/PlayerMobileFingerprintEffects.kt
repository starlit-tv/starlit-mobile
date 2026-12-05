package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.player.skip.AutoSkipSegmentType
import com.nuvio.app.features.player.skip.FINGERPRINT_MIN_DURATION_MS
import com.nuvio.app.features.player.skip.MobileDownloadedSkipRequest
import com.nuvio.app.features.player.skip.MobileFingerprintCache
import com.nuvio.app.features.player.skip.MobileFingerprintScope
import com.nuvio.app.features.player.skip.currentMobileFingerprintScope
import com.nuvio.app.features.player.skip.SkipInterval
import com.nuvio.app.features.player.skip.detectMobileDownloadedSkipIntervals
import com.nuvio.app.features.player.skip.isMobileFingerprint
import com.nuvio.app.features.player.skip.resolvePlaybackSkipIntervals
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal data class MobileFingerprintPlaybackBinding(
    val key: PlaybackKey,
    val scope: MobileFingerprintScope,
    val source: String,
    val audioId: String,
    val durationMs: Long,
)

internal data class MobileFingerprintPlaybackResult(
    val binding: MobileFingerprintPlaybackBinding,
    val intervals: List<SkipInterval>,
) {
    fun intervalsFor(current: MobileFingerprintPlaybackBinding?): List<SkipInterval> =
        intervals.takeIf { binding == current }.orEmpty()
}

private fun PlayerScreenRuntime.currentMobileFingerprintBinding(): MobileFingerprintPlaybackBinding? {
    val scope = currentMobileFingerprintScope(profileId) ?: return null
    val audio = audioTracks.singleOrNull()?.takeIf { it.index == selectedAudioIndex } ?: return null
    if (privatePlayback || !isSeries || !playerSettingsUiState.skipIntroEnabled ||
        !activeSourceUrl.startsWith("file:") || activeTorrentInfoHash != null ||
        !activeSourceAudioUrl.isNullOrBlank() || playerControllerSourceUrl != activeSourceUrl ||
        playbackSnapshotKey != activePlaybackKey || playbackSnapshot.durationMs < FINGERPRINT_MIN_DURATION_MS
    ) return null
    return MobileFingerprintPlaybackBinding(
        activePlaybackKey, scope, activeSourceUrl, audio.id, playbackSnapshot.durationMs,
    )
}

internal fun PlayerScreenRuntime.validMobileFingerprintIntervals(): List<SkipInterval> =
    mobileFingerprintResult?.intervalsFor(currentMobileFingerprintBinding()).orEmpty()

internal fun PlayerScreenRuntime.isCurrentSkipInterval(interval: SkipInterval): Boolean =
    !interval.isMobileFingerprint() || interval in validMobileFingerprintIntervals()

@Composable
internal fun PlayerScreenRuntime.BindMobileFingerprintEffects() {
    val account by AuthRepository.state.collectAsState()
    val server by ServerConfigurationRepository.active.collectAsState()
    val profile by ProfileRepository.state.collectAsState()
    val generation by DownloadsRepository.localMediaGeneration.collectAsState()
    val downloads by DownloadsRepository.uiState.collectAsState()
    val serverIdentity = server.backendUrl.trim().trimEnd('/')
    val cache = remember(serverIdentity, account, profileId, profile.activeProfile?.profileIndex,
        profile.activeProfile?.id, profile.activeProfile?.createdAt, generation, privatePlayback) {
        MobileFingerprintCache()
    }
    DisposableEffect(cache) { onDispose { cache.close() } }
    val eligibleDownloads = downloads.completedItems.filter {
        it.isPlayable && it.parentMetaType.equals("series", ignoreCase = true) &&
            it.parentMetaId == parentMetaId && it.seasonNumber == activeSeasonNumber
    }.map { Triple(it.id, it.localFileUri, it.updatedAtEpochMs) }
    LaunchedEffect(
        activePlaybackKey, activeSourceUrl, activeSourceAudioUrl, activeTorrentInfoHash, selectedAudioIndex,
        audioTracks.singleOrNull()?.id, serverIdentity, account, profile.activeProfile?.id, profile.activeProfile?.createdAt,
        profileId, generation, eligibleDownloads, privatePlayback, skipLookupComplete,
        playerSettingsUiState.skipIntroEnabled,
    ) {
        mobileFingerprintResult = null
        if (privatePlayback || !isSeries || !skipLookupComplete || !playerSettingsUiState.skipIntroEnabled ||
            !activeSourceUrl.startsWith("file:") || eligibleDownloads.size < 3
        ) return@LaunchedEffect
        val season = activeSeasonNumber ?: return@LaunchedEffect
        val episode = activeEpisodeNumber ?: return@LaunchedEffect
        val binding = withTimeoutOrNull(30_000) {
            snapshotFlow {
                currentMobileFingerprintBinding()?.takeIf { !playbackSnapshot.isLoading }
            }.first { it != null }
        } ?: return@LaunchedEffect
        val trusted = resolvePlaybackSkipIntervals(
            providerSkipIntervals, playerController?.getPlaybackChapters().orEmpty(), binding.durationMs, false,
        )
        val wanted = setOf(AutoSkipSegmentType.INTRO, AutoSkipSegmentType.OUTRO) -
            trusted.mapNotNull { AutoSkipSegmentType.fromSkipIntervalType(it.type) }.toSet()
        val detected = detectMobileDownloadedSkipIntervals(
            MobileDownloadedSkipRequest(
                binding.scope, parentMetaId, season, episode, binding.source, binding.durationMs, wanted,
            ), cache,
        )
        if (binding == currentMobileFingerprintBinding()) {
            mobileFingerprintResult = MobileFingerprintPlaybackResult(binding, detected)
        }
    }
}
