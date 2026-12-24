package com.nuvio.app.features.p2p

import com.nuvio.engine.NuvioEngineException
import com.nuvio.engine.NuvioEngineStats
import com.nuvio.engine.NuvioEvent
import com.nuvio.engine.NuvioEventType
import com.nuvio.engine.NuvioStream
import com.nuvio.engine.NuvioStreamStats
import com.nuvio.engine.NuvioTorrentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val ANDROID_STATUS_NOT_FOUND = 8
internal const val ANDROID_STATUS_METADATA_NOT_READY = 9

internal data class AndroidP2pEngineKey(
    val metered: Boolean,
    val uploadEnabled: Boolean,
    val torrentProfile: P2pTorrentProfile,
    val diskCacheCapacityBytes: Long,
)

internal interface AndroidP2pEngineHandle {
    val stats: StateFlow<NuvioEngineStats>
    val events: Flow<NuvioEvent>
    suspend fun isHealthy(): Boolean
    suspend fun currentStreamStats(streamId: String): NuvioStreamStats
    suspend fun addMagnet(magnetUri: String): String
    suspend fun files(torrentId: String): List<NuvioTorrentFile>
    suspend fun prepareStream(
        torrentId: String,
        fileIndex: Int?,
        filenameHint: String?,
    ): NuvioStream
    suspend fun stopStream(streamId: String)
    suspend fun removeTorrent(torrentId: String)
    suspend fun reclaimDiskCache(targetBytes: Long)
    suspend fun shutdown()
}

internal fun interface AndroidP2pEngineFactory {
    fun create(configKey: AndroidP2pEngineKey): AndroidP2pEngineHandle
}

internal interface AndroidP2pDiagnostics {
    fun logDebug(message: () -> String) = Unit
    fun logInfo(message: String) = Unit
    fun logWarn(message: String, error: Throwable? = null) = Unit
    fun logError(message: String, error: Throwable? = null) = Unit
    fun elapsedRealtimeMs(): Long = System.nanoTime() / 1_000_000L
}

private class RecoverableNativeEngineException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Single-mutex session coordinator for Android's Starlit Engine.
 *
 * Keeps at most one active torrent/stream in native when switching movies,
 * bounds every native command with a timeout, and recreates the engine when
 * a route/torrent teardown hangs or the native handle becomes unhealthy.
 */
internal class AndroidP2pSession(
    private val scope: CoroutineScope,
    private val engineFactory: AndroidP2pEngineFactory,
    private val resolveEngineKey: (metered: Boolean) -> AndroidP2pEngineKey,
    private val defaultTrackers: List<String>,
    private val unknownErrorFallback: () -> String,
    private val isP2pEnabled: () -> Boolean = { true },
    private val clearSavedMetadata: () -> Unit = {},
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val diagnostics: AndroidP2pDiagnostics = object : AndroidP2pDiagnostics {},
    private val stopStreamTimeoutMs: Long = 5_000L,
    private val removeTorrentTimeoutMs: Long = 5_000L,
    private val shutdownTimeoutMs: Long = 5_000L,
    private val healthCheckTimeoutMs: Long = 3_000L,
    private val filesTimeoutMs: Long = 5_000L,
    private val addMagnetTimeoutMs: Long = 90_000L,
    private val prepareStreamTimeoutMs: Long = 30_000L,
    private val reclaimCacheTimeoutMs: Long = 30_000L,
    private val statsSampleTimeoutMs: Long = 3_000L,
    private val statsSampleIntervalMs: Long = 1_000L,
    private val warmTorrentRetentionMs: Long = 30_000L,
    private val meteredWarmRetentionMs: Long = 1_000L,
) {
    private val _state = MutableStateFlow<P2pStreamingState>(P2pStreamingState.Idle)
    val state: StateFlow<P2pStreamingState> = _state.asStateFlow()

    private val _cacheState = MutableStateFlow(P2pCacheUiState())
    val cacheState: StateFlow<P2pCacheUiState> = _cacheState.asStateFlow()

    // Fast synchronous state lock; never held across suspend or native calls.
    private val intentLock = Any()
    private val operationMutex = Mutex()

    private var intent = 0L
    private var startJob: Job? = null
    private var statsJob: Job? = null
    private var warmRetentionJob: Job? = null
    private var warmRetentionGeneration = 0L
    private var requestedHash: String? = null
    private var currentTorrentId: String? = null
    private var currentStreamId: String? = null
    private var inFlightPrepare = false
    private var diagnosticRequestSequence = 0L

    private val knownTorrentIds = mutableSetOf<String>()
    private val requestedTorrentTrackers = mutableMapOf<String, List<String>>()
    private val appliedTorrentTrackers = mutableMapOf<String, Set<String>>()

    // Owned exclusively by operationMutex.
    @Volatile
    private var engine: AndroidP2pEngineHandle? = null
    private var engineConfigKey: AndroidP2pEngineKey? = null
    private var engineEventsJob: Job? = null
    private var nativeStreamId: String? = null
    private var nativeTorrentId: String? = null

    suspend fun startStream(request: P2pStreamRequest, metered: Boolean = false): String = coroutineScope {
        val canonicalHash = canonicalP2pInfoHash(request.infoHash)
        val job = currentCoroutineContext().job
        val myIntent = claimStartIntent(job, canonicalHash, request)
        val requestSequence = nextRequestSequence()
        val startedAtMs = diagnostics.elapsedRealtimeMs()
        diagnostics.logDebug {
            "start request=$requestSequence phase=accepted hash=${shortId(canonicalHash)} " +
                "fileIndex=${request.fileIdx ?: -1} trackers=${request.trackers.size}"
        }
        try {
            withContext(ioDispatcher) {
                operationMutex.withLock {
                    ensureCurrentIntent(myIntent)
                    cancelWarmRetention()
                    teardownPreviousPlayback(keepHash = canonicalHash)
                    connectWithRetry(
                        request = request,
                        canonicalHash = canonicalHash,
                        metered = metered,
                        myIntent = myIntent,
                        requestSequence = requestSequence,
                        startedAtMs = startedAtMs,
                    )
                }
            }
        } finally {
            synchronized(intentLock) {
                if (startJob === job) startJob = null
            }
        }
    }

    fun stopStream(): Job = scheduleStop(shutdownEngine = false)

    fun shutdown(): Job = scheduleStop(shutdownEngine = true)

    suspend fun clearCache(): P2pCacheClearResult = withContext(ioDispatcher) {
        operationMutex.withLock {
            check(
                _state.value !is P2pStreamingState.Streaming &&
                    _state.value !is P2pStreamingState.Connecting,
            ) {
                "Torrent cache cannot be cleared during active playback"
            }
            cancelWarmRetention()
            _cacheState.value = _cacheState.value.copy(isClearing = true)
            try {
                val activeEngine = ensureHealthyEngine(resolveEngineKey(false), forceRecreate = false)
                removeTorrentsExcept(keepHash = null)
                // Torrents from earlier sessions are not loaded, so the engine cannot remove them.
                clearSavedMetadata()
                if (!_cacheState.value.hasMeasurement) {
                    delay(statsSampleIntervalMs + 100L)
                    val initial = activeEngine.stats.value
                    updateCacheState(initial.diskCacheUsedBytes, initial.diskCacheProtectedBytes)
                }
                val before = activeEngine.stats.value
                val reclaimed = withTimeoutOrNull(reclaimCacheTimeoutMs) {
                    activeEngine.reclaimDiskCache(0L)
                    true
                }
                if (reclaimed == null) {
                    closeEngineLocked()
                    throw P2pStreamingException("Timed out clearing torrent cache")
                }
                delay(statsSampleIntervalMs + 100L)
                val after = activeEngine.stats.value
                updateCacheState(after.diskCacheUsedBytes, after.diskCacheProtectedBytes)
                P2pCacheClearResult(
                    reclaimedBytes = (before.diskCacheUsedBytes - after.diskCacheUsedBytes).coerceAtLeast(0L),
                    remainingBytes = after.diskCacheUsedBytes,
                    protectedBytes = after.diskCacheProtectedBytes,
                )
            } finally {
                _cacheState.value = _cacheState.value.copy(isClearing = false)
            }
        }
    }

    private fun claimStartIntent(
        job: Job,
        canonicalHash: String,
        request: P2pStreamRequest,
    ): Long {
        val previousStart: Job?
        val previousStats: Job?
        val previousRetention: Job?
        val myIntent = synchronized(intentLock) {
            intent += 1
            previousStart = startJob
            previousStats = statsJob
            previousRetention = warmRetentionJob
            warmRetentionGeneration += 1
            startJob = job
            statsJob = null
            warmRetentionJob = null
            requestedHash = canonicalHash
            currentTorrentId = null
            currentStreamId = null
            _state.value = P2pStreamingState.Connecting(phase = "starting_engine", request = request)
            intent
        }
        previousStart?.cancel(CancellationException("A newer P2P request replaced this start"))
        previousStats?.cancel()
        previousRetention?.cancel()
        return myIntent
    }

    private suspend fun connectWithRetry(
        request: P2pStreamRequest,
        canonicalHash: String,
        metered: Boolean,
        myIntent: Long,
        requestSequence: Long,
        startedAtMs: Long,
    ): String {
        val configKey = resolveEngineKey(metered)
        repeat(2) { attempt ->
            ensureCurrentIntent(myIntent)
            var phase = "ensure_engine"
            var activeEngine: AndroidP2pEngineHandle? = null
            var inFlightAddHash: String? = null
            var preparedStream: NuvioStream? = null
            var startupStatsJob: Job? = null
            try {
                activeEngine = ensureHealthyEngine(configKey, forceRecreate = attempt > 0)
                val baseline = activeEngine.stats.value.totalPayloadDownloadBytes
                ensureCurrentIntent(myIntent)
                startupStatsJob = startStartupStatsPolling(
                    activeEngine = activeEngine,
                    expectedIntent = myIntent,
                    request = request,
                    phaseProvider = { phase },
                )

                phase = "add_magnet"
                val torrentId = ensureTorrentMetadata(
                    activeEngine = activeEngine,
                    configKey = configKey,
                    canonicalHash = canonicalHash,
                    requestTrackers = request.trackers,
                    expectedIntent = myIntent,
                    onAddStarted = { inFlightAddHash = it },
                )
                inFlightAddHash = null
                ensureCurrentIntent(myIntent)

                phase = "prepare_stream"
                preparedStream = prepareStreamSafely(activeEngine, torrentId, request)
                val stream = preparedStream
                phase = "attach_route"
                attachAndPublishRoute(
                    activeEngine = activeEngine,
                    stream = stream,
                    torrentId = torrentId,
                    configKey = configKey,
                    request = request,
                    expectedIntent = myIntent,
                    payloadBaseline = baseline,
                    requestSequence = requestSequence,
                    startedAtMs = startedAtMs,
                )
                return stream.url
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) {
                    cleanupCancelledAttempt(
                        canonicalHash = canonicalHash,
                        myIntent = myIntent,
                        inFlightAddHash = inFlightAddHash,
                        preparedStream = preparedStream,
                    )
                }
                throw cancelled
            } catch (recoverable: RecoverableNativeEngineException) {
                if (attempt == 0 && isCurrentIntent(myIntent)) {
                    diagnostics.logWarn("Recovering Android P2P engine after failure: ${recoverable.message}", recoverable)
                    withContext(NonCancellable) { closeEngineLocked() }
                } else {
                    val failure = P2pStreamingException(recoverable.message ?: unknownErrorFallback())
                    withContext(NonCancellable) {
                        handleTerminalStartError(canonicalHash, myIntent, preparedStream, failure)
                    }
                    throw failure
                }
            } catch (error: Exception) {
                withContext(NonCancellable) {
                    handleTerminalStartError(canonicalHash, myIntent, preparedStream, error)
                }
                throw error
            } finally {
                startupStatsJob?.cancel()
            }
        }
        error("Unreachable")
    }

    private suspend fun ensureTorrentMetadata(
        activeEngine: AndroidP2pEngineHandle,
        configKey: AndroidP2pEngineKey,
        canonicalHash: String,
        requestTrackers: List<String>,
        expectedIntent: Long,
        onAddStarted: (String) -> Unit,
    ): String {
        val incoming = (defaultTrackers + requestTrackers).filter(String::isNotBlank).distinct()
        val (trackerUrls, known, applied) = synchronized(intentLock) {
            val merged = (requestedTorrentTrackers[canonicalHash].orEmpty() + incoming).distinct()
            requestedTorrentTrackers[canonicalHash] = merged
            Triple(merged, canonicalHash in knownTorrentIds, appliedTorrentTrackers[canonicalHash].orEmpty())
        }
        val ready = known && hasReadyMetadata(activeEngine, canonicalHash)
        val refresh = ready && shouldRefreshTorrentTrackers(
            applied, trackerUrls, activeEngine.stats.value.connectedPeers,
        )
        if (ready && !refresh) {
            nativeTorrentId = canonicalHash
            return canonicalHash
        }
        if (known) {
            removeNativeTorrentOrReset(canonicalHash)
        }
        ensureCurrentIntent(expectedIntent)
        val currentEngine = ensureHealthyEngine(configKey, forceRecreate = false)
        val magnetUri = buildP2pMagnetUri(canonicalHash, trackerUrls)
        onAddStarted(canonicalHash)
        val added = try {
            withTimeoutOrNull(addMagnetTimeoutMs) {
                currentEngine.addMagnet(magnetUri)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: NuvioEngineException) {
            if (error.message?.contains("dropped", ignoreCase = true) == true) {
                throw RecoverableNativeEngineException(error.message ?: "Native event queue dropped events", error)
            }
            throw error
        } catch (error: IllegalStateException) {
            throw RecoverableNativeEngineException(error.message ?: "Engine closed during metadata fetch", error)
        }
        if (added == null) {
            removeNativeTorrentOrReset(canonicalHash)
            throw P2pStreamingException("Torrent metadata timed out. Check peers or choose another source.")
        }
        val canonicalAdded = added.trim().lowercase()
        synchronized(intentLock) {
            knownTorrentIds += canonicalAdded
            appliedTorrentTrackers[canonicalAdded] = trackerUrls.toSet()
        }
        nativeTorrentId = canonicalAdded
        return canonicalAdded
    }

    private suspend fun hasReadyMetadata(
        activeEngine: AndroidP2pEngineHandle,
        torrentId: String,
    ): Boolean {
        val files = try {
            withTimeoutOrNull(filesTimeoutMs) { activeEngine.files(torrentId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: NuvioEngineException) {
            if (error.status == ANDROID_STATUS_NOT_FOUND || error.status == ANDROID_STATUS_METADATA_NOT_READY) {
                evictTorrentRecord(torrentId)
                return false
            }
            throw RecoverableNativeEngineException("Metadata lookup failed", error)
        } catch (error: IllegalStateException) {
            throw RecoverableNativeEngineException("Native engine closed during metadata lookup", error)
        }
        if (files == null) {
            throw RecoverableNativeEngineException("Timed out checking torrent metadata")
        }
        if (files.isEmpty()) {
            evictTorrentRecord(torrentId)
            return false
        }
        return true
    }

    private suspend fun prepareStreamSafely(
        activeEngine: AndroidP2pEngineHandle,
        torrentId: String,
        request: P2pStreamRequest,
    ): NuvioStream {
        synchronized(intentLock) { inFlightPrepare = true }
        try {
            val stream = try {
                withTimeoutOrNull(prepareStreamTimeoutMs) {
                    activeEngine.prepareStream(
                        torrentId = torrentId,
                        fileIndex = request.fileIdx,
                        filenameHint = request.filename,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: NuvioEngineException) {
                if (error.status == ANDROID_STATUS_NOT_FOUND || error.status == ANDROID_STATUS_METADATA_NOT_READY) {
                    evictTorrentRecord(torrentId)
                }
                throw RecoverableNativeEngineException(error.message ?: "Stream preparation failed", error)
            } catch (error: IllegalStateException) {
                throw RecoverableNativeEngineException(error.message ?: "Engine closed during stream preparation", error)
            }
            return stream ?: throw RecoverableNativeEngineException("Timed out preparing torrent stream")
        } catch (error: Throwable) {
            synchronized(intentLock) { inFlightPrepare = false }
            throw error
        }
    }

    private fun attachAndPublishRoute(
        activeEngine: AndroidP2pEngineHandle,
        stream: NuvioStream,
        torrentId: String,
        configKey: AndroidP2pEngineKey,
        request: P2pStreamRequest,
        expectedIntent: Long,
        payloadBaseline: Long,
        requestSequence: Long,
        startedAtMs: Long,
    ) {
        val attached = synchronized(intentLock) {
            try {
                if (intent != expectedIntent) return@synchronized false
                currentTorrentId = torrentId
                currentStreamId = stream.id
                val aggregate = activeEngine.stats.value
                _state.value = P2pStreamingState.Streaming(
                    localUrl = stream.url,
                    quickStart = configKey.torrentProfile == P2pTorrentProfile.TURBO,
                    downloadSpeed = aggregate.downloadRateBytesPerSecond,
                    uploadSpeed = aggregate.uploadRateBytesPerSecond,
                    peers = aggregate.connectedPeers,
                    seeds = aggregate.connectedSeeds,
                    bufferProgress = 0f,
                    totalProgress = 0f,
                    downloadedBytes = (aggregate.totalPayloadDownloadBytes - payloadBaseline).coerceAtLeast(0L),
                    request = request,
                )
                true
            } finally {
                inFlightPrepare = false
            }
        }
        if (!attached) {
            throw CancellationException("P2P stream start was cancelled")
        }
        nativeStreamId = stream.id
        nativeTorrentId = torrentId
        startStatsPolling(activeEngine, stream, expectedIntent, payloadBaseline)
        diagnostics.logDebug {
            "start request=$requestSequence phase=route_ready elapsedMs=${elapsedSince(startedAtMs)} " +
                "stream=${shortId(stream.id)}"
        }
    }

    private suspend fun cleanupCancelledAttempt(
        canonicalHash: String,
        myIntent: Long,
        inFlightAddHash: String?,
        preparedStream: NuvioStream?,
    ) {
        val wasPreparing = synchronized(intentLock) {
            val active = inFlightPrepare
            inFlightPrepare = false
            active
        }
        val replacingSameHash = synchronized(intentLock) {
            requestedHash == canonicalHash && _state.value is P2pStreamingState.Connecting
        }
        if (preparedStream != null) {
            stopNativeStreamOrReset(preparedStream.id)
        } else if (wasPreparing) {
            if (replacingSameHash) {
                closeEngineLocked()
            } else {
                removeNativeTorrentOrReset(canonicalHash)
            }
        } else if (inFlightAddHash != null && !replacingSameHash) {
            removeNativeTorrentOrReset(inFlightAddHash)
        } else if (!replacingSameHash && nativeTorrentId == canonicalHash) {
            removeNativeTorrentOrReset(canonicalHash)
        }
        synchronized(intentLock) {
            if (intent == myIntent) {
                currentTorrentId = null
                currentStreamId = null
                if (requestedHash == canonicalHash) requestedHash = null
                _state.value = P2pStreamingState.Idle
            }
        }
    }

    private suspend fun handleTerminalStartError(
        canonicalHash: String,
        myIntent: Long,
        preparedStream: NuvioStream?,
        error: Exception,
    ) {
        diagnostics.logError("Android P2P start failed: ${error.message}", error)
        if (preparedStream != null) {
            stopNativeStreamOrReset(preparedStream.id)
        }
        if (nativeTorrentId == canonicalHash || canonicalHash in synchronized(intentLock) { knownTorrentIds.toSet() }) {
            removeNativeTorrentOrReset(canonicalHash)
        }
        synchronized(intentLock) {
            if (intent == myIntent) {
                currentTorrentId = null
                currentStreamId = null
                if (requestedHash == canonicalHash) requestedHash = null
                statsJob?.cancel()
                statsJob = null
                _state.value = P2pStreamingState.Error(error.message ?: unknownErrorFallback())
            }
        }
    }

    private fun scheduleStop(shutdownEngine: Boolean): Job {
        val previousStart: Job?
        val previousStats: Job?
        val previousRetention: Job?
        val stopIntent = synchronized(intentLock) {
            intent += 1
            previousStart = startJob
            previousStats = statsJob
            previousRetention = warmRetentionJob
            warmRetentionGeneration += 1
            startJob = null
            statsJob = null
            warmRetentionJob = null
            requestedHash = null
            currentTorrentId = null
            currentStreamId = null
            _state.value = P2pStreamingState.Idle
            intent
        }
        previousStart?.cancel(CancellationException("P2P stream stopped"))
        previousStats?.cancel()
        previousRetention?.cancel()

        return scope.launch {
            operationMutex.withLock {
                if (!isCurrentIntent(stopIntent)) return@withLock
                cancelWarmRetention()
                if (shutdownEngine || !isP2pEnabled()) {
                    nativeStreamId?.let { stopNativeStreamOrReset(it) }
                    closeEngineLocked()
                    return@withLock
                }
                nativeStreamId?.let { stopNativeStreamOrReset(it) }
                if (engine != null && hasRetainedTorrents()) {
                    scheduleWarmRetention()
                }
            }
        }
    }

    private suspend fun teardownPreviousPlayback(keepHash: String?) {
        nativeStreamId?.let { streamId ->
            stopNativeStreamOrReset(streamId)
        }
        removeTorrentsExcept(keepHash = keepHash)
    }

    private suspend fun removeTorrentsExcept(keepHash: String?) {
        val toRemove = buildSet {
            synchronized(intentLock) { addAll(knownTorrentIds) }
            nativeTorrentId?.let(::add)
        }.filter { it != keepHash }
        for (hash in toRemove) {
            if (engine == null) break
            removeNativeTorrentOrReset(hash)
        }
        if (keepHash == null) {
            nativeTorrentId = null
        } else if (nativeTorrentId != keepHash) {
            nativeTorrentId = null
        }
    }

    private suspend fun stopNativeStreamOrReset(streamId: String) {
        val activeEngine = engine
        val stopped = activeEngine != null && runBoundedTeardown(
            timeoutMs = stopStreamTimeoutMs,
            actionName = "stopping stream route",
        ) { activeEngine.stopStream(streamId) }
        if (nativeStreamId == streamId) nativeStreamId = null
        if (activeEngine != null && !stopped) {
            closeEngineLocked()
        }
    }

    private suspend fun removeNativeTorrentOrReset(torrentId: String) {
        val activeEngine = engine
        val removed = activeEngine != null && runBoundedTeardown(
            timeoutMs = removeTorrentTimeoutMs,
            actionName = "removing torrent",
        ) { activeEngine.removeTorrent(torrentId) }
        evictTorrentRecord(torrentId)
        if (nativeTorrentId == torrentId) nativeTorrentId = null
        if (activeEngine != null && !removed) {
            closeEngineLocked()
        }
    }

    private suspend fun runBoundedTeardown(
        timeoutMs: Long,
        actionName: String,
        action: suspend () -> Unit,
    ): Boolean = try {
        withTimeoutOrNull(timeoutMs) {
            action()
            true
        } ?: false
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: NuvioEngineException) {
        if (error.status == ANDROID_STATUS_NOT_FOUND) true else {
            diagnostics.logWarn("Error $actionName: ${error.message}", error)
            false
        }
    } catch (error: Exception) {
        diagnostics.logWarn("Error $actionName: ${error.message}", error)
        false
    }

    private suspend fun ensureHealthyEngine(
        configKey: AndroidP2pEngineKey,
        forceRecreate: Boolean,
    ): AndroidP2pEngineHandle {
        val existing = engine
        if (!forceRecreate && existing != null && engineConfigKey == configKey) {
            val healthy = try {
                withTimeoutOrNull(healthCheckTimeoutMs) { existing.isHealthy() } ?: false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (healthy) return existing
            diagnostics.logWarn("Existing Android P2P engine failed health check; recreating")
        }
        closeEngineLocked()
        currentCoroutineContext().ensureActive()
        return engineFactory.create(configKey).also { created ->
            engine = created
            engineConfigKey = configKey
            observeEngineEvents(created)
        }
    }

    private suspend fun closeEngineLocked() {
        val target = engine
        engineEventsJob?.cancel()
        engineEventsJob = null
        engine = null
        engineConfigKey = null
        nativeStreamId = null
        nativeTorrentId = null
        synchronized(intentLock) {
            knownTorrentIds.clear()
            requestedTorrentTrackers.clear()
            appliedTorrentTrackers.clear()
        }
        if (target == null) return
        withContext(NonCancellable) {
            try {
                withTimeoutOrNull(shutdownTimeoutMs) { target.shutdown() }
            } catch (error: Exception) {
                diagnostics.logWarn("Error shutting down Nuvio Engine", error)
            }
        }
    }

    private fun observeEngineEvents(activeEngine: AndroidP2pEngineHandle) {
        engineEventsJob?.cancel()
        engineEventsJob = scope.launch {
            activeEngine.events.collect { event ->
                if (engine !== activeEngine) return@collect
                when (event.type) {
                    NuvioEventType.TorrentError -> handleUnsolicitedTorrentError(activeEngine, event)
                    NuvioEventType.StreamStopped -> handleUnsolicitedStreamStopped(activeEngine, event)
                    NuvioEventType.TorrentRemoved -> event.torrentId?.let(::evictTorrentRecord)
                    NuvioEventType.StreamPrepared -> handlePotentialOrphanedStream(activeEngine, event)
                    else -> Unit
                }
            }
        }
    }

    private fun handleUnsolicitedTorrentError(
        activeEngine: AndroidP2pEngineHandle,
        event: NuvioEvent,
    ) {
        val fallback = unknownErrorFallback()
        val detached = synchronized(intentLock) {
            if (engine !== activeEngine) return
            val error = unexpectedTorrentError(
                requestId = event.requestId,
                eventTorrentId = event.torrentId,
                currentTorrentId = currentTorrentId,
                message = event.message,
                fallbackMessage = fallback,
                eventStreamId = event.streamId,
                currentStreamId = currentStreamId,
            ) ?: return
            detachTerminalRouteLocked(error)
        }
        scope.launch {
            operationMutex.withLock {
                if (engine !== activeEngine) return@withLock
                detached.first?.let { streamId ->
                    if (nativeStreamId == streamId) stopNativeStreamOrReset(streamId)
                }
                detached.second?.let { torrentId ->
                    if (nativeTorrentId == torrentId) removeNativeTorrentOrReset(torrentId)
                }
            }
        }
    }

    private fun handleUnsolicitedStreamStopped(
        activeEngine: AndroidP2pEngineHandle,
        event: NuvioEvent,
    ) {
        if (event.requestId != 0L) return
        val fallback = unknownErrorFallback()
        val detached = synchronized(intentLock) {
            if (engine !== activeEngine) return
            val error = unexpectedStreamStopError(
                requestId = event.requestId,
                eventStreamId = event.streamId,
                currentStreamId = currentStreamId,
                message = event.message,
                fallbackMessage = fallback,
            ) ?: return
            detachTerminalRouteLocked(error)
        }
        scope.launch {
            operationMutex.withLock {
                if (engine === activeEngine && nativeStreamId == detached.first) {
                    nativeStreamId = null
                }
            }
        }
    }

    private fun handlePotentialOrphanedStream(
        activeEngine: AndroidP2pEngineHandle,
        event: NuvioEvent,
    ) {
        val streamId = event.streamId ?: return
        val isOrphaned = synchronized(intentLock) {
            engine === activeEngine && !inFlightPrepare && streamId != currentStreamId
        }
        if (!isOrphaned) return
        scope.launch {
            operationMutex.withLock {
                val stillOrphaned = engine === activeEngine &&
                    streamId != nativeStreamId &&
                    synchronized(intentLock) { !inFlightPrepare && streamId != currentStreamId }
                if (stillOrphaned) {
                    stopNativeStreamOrReset(streamId)
                }
            }
        }
    }

    private fun detachTerminalRouteLocked(error: P2pStreamingState.Error): Pair<String?, String?> {
        val detachedStream = currentStreamId
        val detachedTorrent = currentTorrentId
        intent += 1
        requestedHash = null
        currentTorrentId = null
        currentStreamId = null
        statsJob?.cancel()
        statsJob = null
        _state.value = error
        return detachedStream to detachedTorrent
    }

    private fun scheduleWarmRetention() {
        val retentionMs = if (engineConfigKey?.metered == true) meteredWarmRetentionMs else warmTorrentRetentionMs
        val generation = synchronized(intentLock) {
            warmRetentionGeneration += 1
            warmRetentionGeneration
        }
        val job = scope.launch {
            delay(retentionMs)
            operationMutex.withLock {
                val shouldEvict = synchronized(intentLock) {
                    warmRetentionGeneration == generation && _state.value is P2pStreamingState.Idle
                }
                if (shouldEvict) {
                    // Closing saves the torrent, so playing it again skips the metadata
                    // lookup. Without a persistent cache, leave nothing behind.
                    if (engineConfigKey?.diskCacheCapacityBytes == 0L) {
                        removeTorrentsExcept(keepHash = null)
                    }
                    closeEngineLocked()
                }
            }
        }
        synchronized(intentLock) {
            if (warmRetentionGeneration == generation) {
                warmRetentionJob = job
            } else {
                job.cancel()
            }
        }
    }

    private fun cancelWarmRetention() {
        val job = synchronized(intentLock) {
            warmRetentionGeneration += 1
            warmRetentionJob.also { warmRetentionJob = null }
        }
        job?.cancel()
    }

    private fun startStartupStatsPolling(
        activeEngine: AndroidP2pEngineHandle,
        expectedIntent: Long,
        request: P2pStreamRequest,
        phaseProvider: () -> String,
    ): Job = scope.launch {
        while (isActive && isCurrentIntent(expectedIntent)) {
            val aggregate = activeEngine.stats.value
            synchronized(intentLock) {
                if (intent == expectedIntent && _state.value is P2pStreamingState.Connecting) {
                    _state.value = P2pStreamingState.Connecting(
                        phase = phaseProvider(),
                        downloadSpeed = aggregate.downloadRateBytesPerSecond,
                        uploadSpeed = aggregate.uploadRateBytesPerSecond,
                        peers = aggregate.connectedPeers,
                        seeds = aggregate.connectedSeeds,
                        request = request,
                    )
                }
            }
            delay(statsSampleIntervalMs)
        }
    }

    private fun startStatsPolling(
        activeEngine: AndroidP2pEngineHandle,
        stream: NuvioStream,
        expectedIntent: Long,
        payloadBaseline: Long,
    ) {
        val job = scope.launch {
            while (isActive && isCurrentIntent(expectedIntent)) {
                val route = try {
                    withTimeoutOrNull(statsSampleTimeoutMs) {
                        activeEngine.currentStreamStats(stream.id)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: IllegalStateException) {
                    diagnostics.logWarn("Stopping stream stats polling after engine close", error)
                    return@launch
                } catch (error: Exception) {
                    diagnostics.logWarn("Error sampling Nuvio Engine stream progress", error)
                    null
                }
                val aggregate = activeEngine.stats.value
                updateCacheState(aggregate.diskCacheUsedBytes, aggregate.diskCacheProtectedBytes)
                synchronized(intentLock) {
                    if (intent == expectedIntent) {
                        val current = _state.value as? P2pStreamingState.Streaming
                        if (current != null) {
                            _state.value = current.copy(
                                downloadSpeed = aggregate.downloadRateBytesPerSecond,
                                uploadSpeed = aggregate.uploadRateBytesPerSecond,
                                peers = aggregate.connectedPeers,
                                seeds = aggregate.connectedSeeds,
                                bufferProgress = route?.bufferProgress ?: current.bufferProgress,
                                totalProgress = route?.fileProgress ?: current.totalProgress,
                                downloadedBytes = (aggregate.totalPayloadDownloadBytes - payloadBaseline)
                                    .coerceAtLeast(0L),
                                verifiedBytes = route?.verifiedFileBytes ?: current.verifiedBytes,
                                deliveredBytes = route?.deliveredBytes ?: current.deliveredBytes,
                            )
                        }
                    }
                }
                delay(statsSampleIntervalMs)
            }
        }
        val previous = synchronized(intentLock) { statsJob.also { statsJob = job } }
        previous?.cancel()
    }

    private fun updateCacheState(usedBytes: Long, protectedBytes: Long) {
        _cacheState.value = _cacheState.value.copy(
            usedBytes = usedBytes,
            protectedBytes = protectedBytes,
            hasMeasurement = true,
        )
    }

    private fun evictTorrentRecord(torrentId: String) {
        val canonical = torrentId.trim().lowercase()
        synchronized(intentLock) {
            knownTorrentIds.remove(canonical)
            knownTorrentIds.remove(torrentId)
            appliedTorrentTrackers.remove(canonical)
            appliedTorrentTrackers.remove(torrentId)
        }
    }

    private fun hasRetainedTorrents(): Boolean = synchronized(intentLock) {
        knownTorrentIds.isNotEmpty() || nativeTorrentId != null
    }

    private fun isCurrentIntent(expectedIntent: Long): Boolean =
        synchronized(intentLock) { intent == expectedIntent }

    private fun ensureCurrentIntent(expectedIntent: Long) {
        if (!isCurrentIntent(expectedIntent)) {
            throw CancellationException("A newer P2P request replaced this start")
        }
    }

    private fun nextRequestSequence(): Long = synchronized(intentLock) {
        diagnosticRequestSequence += 1
        diagnosticRequestSequence
    }

    private fun elapsedSince(startedAtMs: Long): Long =
        (diagnostics.elapsedRealtimeMs() - startedAtMs).coerceAtLeast(0L)

    private fun shortId(value: String): String = value.take(12).ifBlank { "none" }
}
