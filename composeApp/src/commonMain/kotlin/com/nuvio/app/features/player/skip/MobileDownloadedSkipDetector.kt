package com.nuvio.app.features.player.skip

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.profiles.ProfileRepository
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val MOBILE_FINGERPRINT_PROVIDER = "local-mobile-spectral-v1"
internal fun SkipInterval.isMobileFingerprint(): Boolean = provider == MOBILE_FINGERPRINT_PROVIDER

internal expect fun mobileFingerprintFileIdentity(uri: String): String?
internal expect suspend fun readMobileFingerprint(uri: String, tail: Boolean): MobileFingerprintWindow?

internal data class MobileDownloadedSkipRequest(
    val scope: MobileFingerprintScope,
    val parentId: String,
    val season: Int,
    val episode: Int,
    val sourceUri: String,
    val durationMs: Long,
    val wanted: Set<AutoSkipSegmentType>,
)

internal data class MobileFingerprintScope(
    val server: String,
    val userId: String,
    val profileId: Int,
    val profileIdentity: String,
    val downloadGeneration: Long,
)

internal fun currentMobileFingerprintScope(profileId: Int): MobileFingerprintScope? {
    val account = AuthRepository.state.value as? AuthState.Authenticated ?: return null
    val profile = ProfileRepository.state.value.activeProfile ?: return null
    if (profile.profileIndex != profileId || ProfileRepository.activeProfileId != profileId ||
        DownloadsRepository.uiState.value.profileId != profileId
    ) return null
    return MobileFingerprintScope(
        ServerConfigurationRepository.active.value.backendUrl.trim().trimEnd('/'), account.userId,
        profileId, "${profile.id}:${profile.createdAt}", DownloadsRepository.localMediaGeneration.value,
    )
}

/** Only one scan runs, with a bounded in-memory cache owned by the active player/profile. */
private val scanLock = Mutex()

internal suspend fun detectMobileDownloadedSkipIntervals(
    request: MobileDownloadedSkipRequest, cache: MobileFingerprintCache,
): List<SkipInterval> =
    withContext(Dispatchers.Default) {
        scanLock.withLock { detectLocal(request, cache) }
    }

private data class LocalEpisode(val item: DownloadItem, val uri: String, val identity: String)

private fun currentProfile(request: MobileDownloadedSkipRequest): Boolean =
    currentMobileFingerprintScope(request.scope.profileId) == request.scope

private fun verifiedEpisode(item: DownloadItem): LocalEpisode? {
    val uri = DownloadsRepository.playableLocalFileUri(item) ?: return null
    return LocalEpisode(item, uri, mobileFingerprintFileIdentity(uri) ?: return null)
}

private fun LocalEpisode.stillAvailable(): Boolean =
    DownloadsRepository.playableLocalFileUri(item) == uri && mobileFingerprintFileIdentity(uri) == identity

private suspend fun detectLocal(request: MobileDownloadedSkipRequest, cache: MobileFingerprintCache): List<SkipInterval> {
    if (request.durationMs < FINGERPRINT_MIN_DURATION_MS || request.wanted.isEmpty()) return emptyList()
    DownloadsRepository.ensureLoaded()
    if (!currentProfile(request)) return emptyList()
    val eligible = DownloadsRepository.uiState.value.completedItems.filter {
        it.isPlayable && it.parentMetaType.equals("series", ignoreCase = true) &&
            it.parentMetaId == request.parentId && it.seasonNumber == request.season &&
            it.episodeNumber != null
    }
    val sourceIdentity = mobileFingerprintFileIdentity(request.sourceUri) ?: return emptyList()
    val current = eligible.filter { it.episodeNumber == request.episode }
        .mapNotNull(::verifiedEpisode).singleOrNull { it.identity == sourceIdentity } ?: return emptyList()
    val references = eligible.asSequence()
        .filter { it.episodeNumber != request.episode && abs(it.episodeNumber!! - request.episode) <= 3 }
        .sortedBy { abs(it.episodeNumber!! - request.episode) }.distinctBy { it.episodeNumber }
        .mapNotNull(::verifiedEpisode).filter { it.identity != current.identity }
        .distinctBy { it.identity }.take(2).toList()
    if (references.size != 2) return emptyList()
    val result = mutableListOf<SkipInterval>()
    for (tail in listOf(false, true)) {
        currentCoroutineContext().ensureActive()
        val type = if (tail) AutoSkipSegmentType.OUTRO else AutoSkipSegmentType.INTRO
        if (type !in request.wanted) continue
        if (!currentProfile(request) || !current.stillAvailable() || references.any { !it.stillAvailable() }) break
        withTimeoutOrNull(35_000) {
            val window = obtainWindow(current, tail, cache, request) ?: return@withTimeoutOrNull
            if (abs(window.durationMs - request.durationMs) > 2_000) return@withTimeoutOrNull
            val others = references.map { obtainWindow(it, tail, cache, request) ?: return@withTimeoutOrNull }
            MobileFingerprintMatcher.consensus(window, others, tail)?.let(result::add)
        }
    }
    return result.takeIf {
        currentProfile(request) && current.stillAvailable() && references.all { it.stillAvailable() }
    }.orEmpty()
}

private suspend fun obtainWindow(
    episode: LocalEpisode, tail: Boolean, cache: MobileFingerprintCache, request: MobileDownloadedSkipRequest,
): MobileFingerprintWindow? {
    if (!currentProfile(request) || !episode.stillAvailable()) return null
    cache.get(episode.identity, tail)?.let { return it }
    val window = readMobileFingerprint(episode.uri, tail) ?: return null
    currentCoroutineContext().ensureActive()
    if (!currentProfile(request) || !episode.stillAvailable() || !cache.put(episode.identity, tail, window)) return null
    return window
}

/** Chapter/provider boundaries always win; inferred intervals cannot overlap any trusted segment. */
internal fun mergeMobileFingerprintIntervals(
    trusted: List<SkipInterval>, learned: List<SkipInterval>, durationMs: Long,
): List<SkipInterval> {
    val fallback = learned.filter { interval ->
        interval.isMobileFingerprint() && interval.hasValidSeekTimes() &&
            interval.endTime * 1000 < durationMs &&
            trusted.none {
                skipCategory(it) == skipCategory(interval) ||
                    it.startTime < interval.endTime && interval.startTime < it.endTime
            }
    }
    return (trusted + fallback).sortedBy { it.startTime }
}
