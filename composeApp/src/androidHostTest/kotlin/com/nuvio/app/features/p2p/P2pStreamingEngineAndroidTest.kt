package com.nuvio.app.features.p2p

import com.nuvio.engine.NuvioEngineException
import com.nuvio.engine.NuvioEngineStats
import com.nuvio.engine.NuvioEvent
import com.nuvio.engine.NuvioEventType
import com.nuvio.engine.NuvioStorageMode
import com.nuvio.engine.NuvioStream
import com.nuvio.engine.NuvioStreamStats
import com.nuvio.engine.NuvioTorrentFile
import com.nuvio.engine.NuvioTorrentProfile
import com.nuvio.engine.NuvioUploadMode
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class P2pStreamingEngineAndroidTest {
    private val hashA = "a".repeat(40)
    private val hashB = "b".repeat(40)
    private val hashC = "c".repeat(40)

    private class FakeAndroidEngineHandle(
        val id: Int,
        val onCreateLog: MutableList<String> = mutableListOf(),
    ) : AndroidP2pEngineHandle {
        override val stats = MutableStateFlow(NuvioEngineStats())
        override val events = MutableSharedFlow<NuvioEvent>(extraBufferCapacity = 32)

        var healthy = true
        var hangHealthCheck = false
        var hangStopStream = false
        var stopFailure: Exception? = null
        var hangRemoveTorrent = false
        var removeFailure: Exception? = null
        var hangAddMagnetForHash: String? = null
        var addMagnetStarted = CompletableDeferred<Unit>()
        var hangPrepareStreamForHash: String? = null
        var prepareStreamStarted = CompletableDeferred<Unit>()
        var filesErrorForHash: Map<String, Exception> = emptyMap()
        var reclaimFailure: Exception? = null

        val addedHashes = mutableListOf<String>()
        val preparedStreams = mutableListOf<String>()
        val stoppedStreams = mutableListOf<String>()
        val removedTorrents = mutableListOf<String>()
        var shutdownCalls = 0
        var reclaimCalls = 0
        val activeTorrents = mutableSetOf<String>()
        val activeStreams = mutableSetOf<String>()
        private var streamSeq = 0

        override suspend fun isHealthy(): Boolean {
            if (hangHealthCheck) awaitCancellation()
            return healthy
        }

        override suspend fun currentStreamStats(streamId: String): NuvioStreamStats =
            NuvioStreamStats(
                fileIndex = 0,
                fileSize = 1_000L,
                contiguousReadyBytes = 500L,
                verifiedFileBytes = 500L,
                deliveredBytes = 200L,
            )

        override suspend fun addMagnet(magnetUri: String): String {
            val hash = magnetUri.substringAfter("btih:").substringBefore('&').lowercase()
            onCreateLog += "engine$id:add:$hash"
            addedHashes += hash
            activeTorrents += hash
            if (hangAddMagnetForHash == hash) {
                addMagnetStarted.complete(Unit)
                awaitCancellation()
            }
            return hash
        }

        override suspend fun files(torrentId: String): List<NuvioTorrentFile> {
            filesErrorForHash[torrentId]?.let { throw it }
            if (torrentId !in activeTorrents) {
                throw NuvioEngineException(ANDROID_STATUS_NOT_FOUND, "missing torrent")
            }
            return listOf(NuvioTorrentFile(index = 0, offset = 0L, size = 1_000L, path = "movie.mkv", pathTruncated = false))
        }

        override suspend fun prepareStream(
            torrentId: String,
            fileIndex: Int?,
            filenameHint: String?,
        ): NuvioStream {
            onCreateLog += "engine$id:prepare:$torrentId:${fileIndex ?: -1}"
            if (hangPrepareStreamForHash == torrentId) {
                prepareStreamStarted.complete(Unit)
                awaitCancellation()
            }
            if (torrentId !in activeTorrents) {
                throw NuvioEngineException(ANDROID_STATUS_NOT_FOUND, "missing torrent")
            }
            val streamId = "${id}_${++streamSeq}".padEnd(64, '0')
            preparedStreams += streamId
            activeStreams += streamId
            return NuvioStream(
                id = streamId,
                url = "http://127.0.0.1:18080/stream/$streamId",
                torrentId = torrentId,
                fileIndex = fileIndex ?: 0,
                fileSize = 1_000L,
            )
        }

        override suspend fun stopStream(streamId: String) {
            onCreateLog += "engine$id:stop:$streamId"
            stoppedStreams += streamId
            if (hangStopStream) awaitCancellation()
            stopFailure?.let { throw it }
            activeStreams.remove(streamId)
        }

        override suspend fun removeTorrent(torrentId: String) {
            onCreateLog += "engine$id:remove:$torrentId"
            removedTorrents += torrentId
            if (hangRemoveTorrent) awaitCancellation()
            removeFailure?.let { throw it }
            activeTorrents.remove(torrentId)
        }

        override suspend fun reclaimDiskCache(targetBytes: Long) {
            reclaimCalls += 1
            reclaimFailure?.let { throw it }
            stats.value = stats.value.copy(diskCacheUsedBytes = 0L, diskCacheProtectedBytes = 0L)
        }

        override suspend fun shutdown() {
            onCreateLog += "engine$id:shutdown"
            shutdownCalls += 1
            activeStreams.clear()
            activeTorrents.clear()
        }
    }

    private class FakeEngineHarness {
        val log = mutableListOf<String>()
        val engines = mutableListOf<FakeAndroidEngineHandle>()
        var configureNextEngine: (FakeAndroidEngineHandle) -> Unit = {}
        var p2pEnabled = true
        var profile = P2pTorrentProfile.BALANCED
        var cacheSize = P2pCacheSize.GB_2
        var savedMetadataClears = 0

        val factory = AndroidP2pEngineFactory { _ ->
            val handle = FakeAndroidEngineHandle(engines.size + 1, log)
            configureNextEngine(handle)
            engines += handle
            handle
        }
    }

    private fun TestScope.createSession(
        harness: FakeEngineHarness,
        warmRetentionMs: Long = 30_000L,
        addMagnetTimeoutMs: Long = 90_000L,
        prepareTimeoutMs: Long = 30_000L,
    ): AndroidP2pSession {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return AndroidP2pSession(
            scope = backgroundScope,
            engineFactory = harness.factory,
            resolveEngineKey = { metered ->
                AndroidP2pEngineKey(
                    metered = metered,
                    uploadEnabled = true,
                    torrentProfile = harness.profile,
                    diskCacheCapacityBytes = harness.cacheSize.bytes,
                )
            },
            defaultTrackers = listOf("udp://tracker.example:1337/announce"),
            unknownErrorFallback = { "unknown" },
            isP2pEnabled = { harness.p2pEnabled },
            clearSavedMetadata = { harness.savedMetadataClears += 1 },
            ioDispatcher = dispatcher,
            stopStreamTimeoutMs = 5_000L,
            removeTorrentTimeoutMs = 5_000L,
            shutdownTimeoutMs = 5_000L,
            healthCheckTimeoutMs = 3_000L,
            filesTimeoutMs = 5_000L,
            addMagnetTimeoutMs = addMagnetTimeoutMs,
            prepareStreamTimeoutMs = prepareTimeoutMs,
            reclaimCacheTimeoutMs = 5_000L,
            statsSampleTimeoutMs = 1_000L,
            statsSampleIntervalMs = 1_000L,
            warmTorrentRetentionMs = warmRetentionMs,
            meteredWarmRetentionMs = 1_000L,
        )
    }

    @Test
    fun mobileTurboKeepsFastPeerDiscoveryWithUploadsDisabled() {
        val config = buildNuvioEngineConfig(
            File("state"), File("cache"), true, P2pTorrentProfile.TURBO,
            P2pCacheSize.GB_5.bytes, metered = true,
        )
        assertEquals(NuvioUploadMode.Disabled, config.uploadMode)
        assertEquals(NuvioTorrentProfile.Fast, config.torrentProfile)
        assertEquals(1_000, config.warmTorrentTimeoutMilliseconds)
    }

    @Test
    fun appOwnedRoutesDisableAutomaticInactivityExpiry() {
        val stateDirectory = File("state")
        val cacheDirectory = File("cache")

        val uploading = buildNuvioEngineConfig(
            stateDirectory = stateDirectory,
            cacheDirectory = cacheDirectory,
            uploadEnabled = true,
            torrentProfile = P2pTorrentProfile.FAST,
            diskCacheCapacityBytes = P2pCacheSize.GB_5.bytes,
        )
        val downloadOnly = buildNuvioEngineConfig(
            stateDirectory = stateDirectory,
            cacheDirectory = cacheDirectory,
            uploadEnabled = false,
            torrentProfile = P2pTorrentProfile.SOFT,
            diskCacheCapacityBytes = P2pCacheSize.NONE.bytes,
        )

        assertEquals(0, uploading.streamInactivityTimeoutMilliseconds)
        assertEquals(NuvioUploadMode.Unlimited, uploading.uploadMode)
        assertEquals(NuvioTorrentProfile.Fast, uploading.torrentProfile)
        assertEquals(NuvioStorageMode.Disk, uploading.storageMode)
        assertEquals(P2pCacheSize.GB_5.bytes, uploading.diskCacheCapacityBytes)
        assertEquals(0, downloadOnly.streamInactivityTimeoutMilliseconds)
        assertEquals(NuvioUploadMode.Disabled, downloadOnly.uploadMode)
        assertEquals(NuvioTorrentProfile.Soft, downloadOnly.torrentProfile)
        assertEquals(NuvioStorageMode.Memory, downloadOnly.storageMode)
        assertEquals(0L, downloadOnly.diskCacheCapacityBytes)
    }

    @Test
    fun matchingUnsolicitedStopBecomesTerminalError() {
        val error = unexpectedStreamStopError(
            requestId = 0L,
            eventStreamId = "stream",
            currentStreamId = "stream",
            message = "stream expired after inactivity",
            fallbackMessage = "unknown",
        )

        assertEquals(
            P2pStreamingState.Error("stream expired after inactivity"),
            error,
        )
    }

    @Test
    fun explicitAndStaleStopsAreIgnored() {
        assertNull(
            unexpectedStreamStopError(
                requestId = 7L,
                eventStreamId = "stream",
                currentStreamId = "stream",
                message = "stopped",
                fallbackMessage = "unknown",
            )
        )
        assertNull(
            unexpectedStreamStopError(
                requestId = 0L,
                eventStreamId = "old-stream",
                currentStreamId = "stream",
                message = "stopped",
                fallbackMessage = "unknown",
            )
        )
    }

    @Test
    fun blankStopMessageUsesFallback() {
        assertEquals(
            P2pStreamingState.Error("unknown"),
            unexpectedStreamStopError(
                requestId = 0L,
                eventStreamId = "stream",
                currentStreamId = "stream",
                message = "  ",
                fallbackMessage = "unknown",
            ),
        )
    }

    @Test
    fun globalCachePressureDoesNotBecomeTerminalError() {
        assertNull(
            unexpectedTorrentError(
                requestId = 0L,
                eventTorrentId = null,
                currentTorrentId = "torrent",
                message = "disk cache budget is exceeded by protected torrent data",
                fallbackMessage = "unknown",
            )
        )
    }

    @Test
    fun matchingUnsolicitedTorrentFailureBecomesTerminalError() {
        assertEquals(
            P2pStreamingState.Error("file write failed"),
            unexpectedTorrentError(
                requestId = 0L,
                eventTorrentId = "torrent",
                currentTorrentId = "torrent",
                message = "file write failed",
                fallbackMessage = "unknown",
            ),
        )
    }

    @Test
    fun commandAndStaleTorrentFailuresAreIgnored() {
        assertNull(
            unexpectedTorrentError(
                requestId = 9L,
                eventTorrentId = "torrent",
                currentTorrentId = "torrent",
                message = "failed",
                fallbackMessage = "unknown",
            )
        )
        assertNull(
            unexpectedTorrentError(
                requestId = 0L,
                eventTorrentId = "old-torrent",
                currentTorrentId = "torrent",
                message = "failed",
                fallbackMessage = "unknown",
            )
        )
    }

    @Test
    fun staleStreamFailureCannotTerminateAReplacementOnTheSameTorrent() {
        assertNull(unexpectedTorrentError(
            requestId = 0L,
            eventTorrentId = "same-hash",
            currentTorrentId = "same-hash",
            eventStreamId = "previous-route",
            currentStreamId = "replacement-route",
            message = "previous route failed",
            fallbackMessage = "unknown",
        ))
        assertEquals(P2pStreamingState.Error("current route failed"), unexpectedTorrentError(
            requestId = 0L,
            eventTorrentId = "same-hash",
            currentTorrentId = "same-hash",
            eventStreamId = "replacement-route",
            currentStreamId = "replacement-route",
            message = "current route failed",
            fallbackMessage = "unknown",
        ))
    }

    @Test
    fun newTrackersAreAppliedOnlyWhenNoHealthyPeerIsConnected() {
        val applied = setOf("udp://first.example:80/announce")
        val withNewSource = applied + "udp://second.example:80/announce"
        assertFalse(shouldRefreshTorrentTrackers(applied, applied, connectedPeers = 0))
        assertFalse(shouldRefreshTorrentTrackers(applied, withNewSource, connectedPeers = 3))
        assertTrue(shouldRefreshTorrentTrackers(applied, withNewSource, connectedPeers = 0))
    }

    @Test
    fun switchingMoviesStopsOldStreamRemovesOldTorrentAndReusesHealthyEngine() = runTest {
        val harness = FakeEngineHarness()
        val session = createSession(harness)
        val reqA = P2pStreamRequest(hashA, fileIdx = 0)
        val reqB = P2pStreamRequest(hashB, fileIdx = 0)

        val urlA = session.startStream(reqA)
        val engine = harness.engines.single()
        val streamA = engine.preparedStreams.single()

        session.stopStream().join()
        val urlB = session.startStream(reqB)

        assertEquals(1, harness.engines.size, "Healthy engine should be reused across movies")
        assertTrue(urlA != urlB)
        assertTrue(streamA in engine.stoppedStreams)
        assertTrue(hashA in engine.removedTorrents, "Previous movie torrent must be removed")
        assertEquals(setOf(hashB), engine.activeTorrents)
        val state = assertIs<P2pStreamingState.Streaming>(session.state.value)
        assertEquals(reqB, state.request)
        assertEquals(urlB, state.localUrl)
        session.shutdown().join()
    }

    @Test
    fun cancellingMovieAWhileStuckInAddMagnetRemovesTorrentAndStartsMovieB() = runTest {
        val harness = FakeEngineHarness().apply {
            configureNextEngine = { it.hangAddMagnetForHash = hashA }
        }
        val session = createSession(harness)
        val reqA = P2pStreamRequest(hashA, fileIdx = 0)
        val reqB = P2pStreamRequest(hashB, fileIdx = 0)

        val startA = async { session.startStream(reqA) }
        runCurrent()
        val engine = harness.engines.single()
        engine.addMagnetStarted.await()

        val startB = async { session.startStream(reqB) }
        val urlB = startB.await()
        startA.join()

        assertTrue(startA.isCancelled)
        assertTrue(hashA in engine.removedTorrents)
        assertEquals(setOf(hashB), engine.activeTorrents)
        assertEquals(urlB, assertIs<P2pStreamingState.Streaming>(session.state.value).localUrl)
        session.shutdown().join()
    }

    @Test
    fun cancellingMovieAWhileStuckInPrepareStreamCleansUpAndStartsMovieB() = runTest {
        val harness = FakeEngineHarness().apply {
            configureNextEngine = { it.hangPrepareStreamForHash = hashA }
        }
        val session = createSession(harness)
        val reqA = P2pStreamRequest(hashA, fileIdx = 0)
        val reqB = P2pStreamRequest(hashB, fileIdx = 0)

        val startA = async { session.startStream(reqA) }
        runCurrent()
        val engine = harness.engines.single()
        engine.prepareStreamStarted.await()

        val urlB = async { session.startStream(reqB) }.await()
        startA.join()

        assertTrue(startA.isCancelled)
        assertTrue(hashA in engine.removedTorrents)
        assertEquals(setOf(hashB), engine.activeTorrents)
        assertEquals(urlB, assertIs<P2pStreamingState.Streaming>(session.state.value).localUrl)
        session.shutdown().join()
    }

    @Test
    fun rapidMovieSwitchingSkipsIntermediateStartsAndLeavesOnlyLatestMovieActive() = runTest {
        val harness = FakeEngineHarness().apply {
            configureNextEngine = { it.hangAddMagnetForHash = hashA }
        }
        val session = createSession(harness)

        val startA = async { session.startStream(P2pStreamRequest(hashA, fileIdx = 0)) }
        runCurrent()
        harness.engines.single().addMagnetStarted.await()

        val startB = async { session.startStream(P2pStreamRequest(hashB, fileIdx = 0)) }
        val startC = async { session.startStream(P2pStreamRequest(hashC, fileIdx = 0)) }
        val urlC = startC.await()
        startA.join()
        startB.join()

        val engine = harness.engines.single()
        assertTrue(startA.isCancelled)
        assertTrue(startB.isCancelled)
        assertFalse(hashB in engine.addedHashes, "Superseded Movie B should never enter native addMagnet")
        assertEquals(setOf(hashC), engine.activeTorrents)
        assertEquals(urlC, assertIs<P2pStreamingState.Streaming>(session.state.value).localUrl)
        session.shutdown().join()
    }

    @Test
    fun delayedStopStreamDoesNotKillNewerMovieStart() = runTest {
        val harness = FakeEngineHarness()
        val session = createSession(harness)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        // Enqueue stopStream without joining before starting Movie B.
        val stopJob = session.stopStream()
        val urlB = session.startStream(P2pStreamRequest(hashB, fileIdx = 0))
        stopJob.join()

        val state = assertIs<P2pStreamingState.Streaming>(session.state.value)
        assertEquals(urlB, state.localUrl)
        assertEquals(setOf(hashB), harness.engines.single().activeTorrents)
        session.shutdown().join()
    }

    @Test
    fun hungStopStreamRecreatesEngineSoNextMovieSucceeds() = runTest {
        val harness = FakeEngineHarness().apply {
            configureNextEngine = { engine ->
                if (engine.id == 1) engine.hangStopStream = true
            }
        }
        val session = createSession(harness)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        val urlB = session.startStream(P2pStreamRequest(hashB, fileIdx = 0))

        assertEquals(2, harness.engines.size)
        assertEquals(1, harness.engines[0].shutdownCalls)
        assertEquals(urlB, assertIs<P2pStreamingState.Streaming>(session.state.value).localUrl)
        session.shutdown().join()
    }

    @Test
    fun hungRemoveTorrentRecreatesEngineSoNextMovieSucceeds() = runTest {
        val harness = FakeEngineHarness().apply {
            configureNextEngine = { engine ->
                if (engine.id == 1) engine.hangRemoveTorrent = true
            }
        }
        val session = createSession(harness)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        val urlB = session.startStream(P2pStreamRequest(hashB, fileIdx = 0))

        assertEquals(2, harness.engines.size)
        assertEquals(1, harness.engines[0].shutdownCalls)
        assertEquals(urlB, assertIs<P2pStreamingState.Streaming>(session.state.value).localUrl)
        session.shutdown().join()
    }

    @Test
    fun unhealthyEngineIsClosedAndRecreatedOnNextMovieStart() = runTest {
        val harness = FakeEngineHarness()
        val session = createSession(harness)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        session.stopStream().join()
        harness.engines.single().healthy = false

        val urlB = session.startStream(P2pStreamRequest(hashB, fileIdx = 0))
        assertEquals(2, harness.engines.size)
        assertEquals(1, harness.engines[0].shutdownCalls)
        assertEquals(urlB, assertIs<P2pStreamingState.Streaming>(session.state.value).localUrl)
        session.shutdown().join()
    }

    @Test
    fun sameHashEpisodeSwitchVerifiesFilesAndSkipsAddMagnet() = runTest {
        val harness = FakeEngineHarness()
        val session = createSession(harness)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        session.startStream(P2pStreamRequest(hashA, fileIdx = 1))

        val engine = harness.engines.single()
        assertEquals(listOf(hashA), engine.addedHashes)
        assertEquals(2, engine.preparedStreams.size)
        assertEquals(1, engine.stoppedStreams.size)
        session.shutdown().join()
    }

    @Test
    fun staleKnownTorrentEvictsEntryAndReAddsMagnet() = runTest {
        val harness = FakeEngineHarness()
        val session = createSession(harness)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        session.stopStream().join()
        // Simulate native engine dropping the torrent silently while idle.
        harness.engines.single().activeTorrents.clear()

        session.startStream(P2pStreamRequest(hashA, fileIdx = 1))

        assertEquals(listOf(hashA, hashA), harness.engines.single().addedHashes)
        assertIs<P2pStreamingState.Streaming>(session.state.value)
        session.shutdown().join()
    }

    @Test
    fun idleWarmRetentionClosesEngineAndKeepsSavedMetadata() = runTest {
        val harness = FakeEngineHarness()
        val session = createSession(harness, warmRetentionMs = 5_000L)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        session.stopStream().join()
        advanceTimeBy(5_001L)
        runCurrent()

        // Removing the torrent would delete the metadata the engine saves on close.
        val firstEngine = harness.engines.single()
        assertEquals(emptyList(), firstEngine.removedTorrents)
        assertEquals(1, firstEngine.shutdownCalls)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        assertEquals(listOf(hashA), harness.engines[1].addedHashes)
        session.shutdown().join()
    }

    @Test
    fun idleWarmRetentionWithoutPersistentCacheEvictsRetainedTorrentAndClosesEngine() = runTest {
        val harness = FakeEngineHarness().apply { cacheSize = P2pCacheSize.NONE }
        val session = createSession(harness, warmRetentionMs = 5_000L)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        session.stopStream().join()
        val firstEngine = harness.engines.single()
        assertEquals(0, firstEngine.shutdownCalls)

        advanceTimeBy(5_001L)
        runCurrent()

        assertTrue(hashA in firstEngine.removedTorrents)
        assertEquals(1, firstEngine.shutdownCalls)

        session.startStream(P2pStreamRequest(hashB, fileIdx = 0))
        assertEquals(2, harness.engines.size)
        session.shutdown().join()
    }

    @Test
    fun orphanedStreamPreparedEventIsStoppedAutomatically() = runTest {
        val harness = FakeEngineHarness()
        val session = createSession(harness)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        val engine = harness.engines.single()
        val orphanId = "f".repeat(64)
        engine.activeStreams += orphanId
        engine.events.emit(
            NuvioEvent(
                type = NuvioEventType.StreamPrepared,
                sequence = 99L,
                requestId = 7L,
                droppedEvents = 0L,
                torrentId = hashA,
                message = null,
                fileIndex = 0,
                fileSize = 1_000L,
                streamId = orphanId,
                streamUrl = "http://127.0.0.1:18080/stream/$orphanId",
            )
        )
        runCurrent()

        assertTrue(orphanId in engine.stoppedStreams)
        assertFalse(orphanId in engine.activeStreams)
        session.shutdown().join()
    }

    @Test
    fun shutdownFollowedByStartStreamWorksForMeteredApprovalFlow() = runTest {
        val harness = FakeEngineHarness()
        val session = createSession(harness)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        session.shutdown().join()
        assertEquals(1, harness.engines[0].shutdownCalls)

        val urlB = session.startStream(P2pStreamRequest(hashB, fileIdx = 0), metered = true)
        assertEquals(2, harness.engines.size)
        assertEquals(urlB, assertIs<P2pStreamingState.Streaming>(session.state.value).localUrl)
        session.shutdown().join()
    }

    @Test
    fun clearCacheRemovesRetainedTorrentsBeforeReclaimingAndRejectsActivePlayback() = runTest {
        val harness = FakeEngineHarness()
        val session = createSession(harness)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        assertFailsWith<IllegalStateException> {
            session.clearCache()
        }

        session.stopStream().join()
        val engine = harness.engines.single()
        engine.stats.value = NuvioEngineStats(diskCacheUsedBytes = 500L, diskCacheProtectedBytes = 200L)

        val result = session.clearCache()
        assertTrue(hashA in engine.removedTorrents)
        assertEquals(1, engine.reclaimCalls)
        assertEquals(1, harness.savedMetadataClears)
        assertEquals(500L, result.reclaimedBytes)
        assertEquals(0L, result.remainingBytes)
        session.shutdown().join()
    }

    @Test
    fun deletingSavedMetadataKeepsPeerNetworkState() {
        val state = createTempDirectory("starlit-p2p-state").toFile()
        try {
            val engineState = File(state, "nuvio-engine-state")
            val resume = File(engineState, "resume").apply { mkdirs() }
            File(resume, "$hashA.resume").writeText("saved")
            File(resume, "$hashB.pieces.resume").writeText("saved")
            val dht = File(engineState, "session.dht").apply { writeText("dht") }

            deleteSavedTorrentMetadata(state)

            assertEquals(emptyList(), resume.list().orEmpty().toList())
            assertTrue(dht.isFile)
            deleteSavedTorrentMetadata(File(state, "missing"))
        } finally {
            state.deleteRecursively()
        }
    }

    @Test
    fun turboProfilePublishesQuickStartStreamingState() = runTest {
        val harness = FakeEngineHarness().apply {
            profile = P2pTorrentProfile.TURBO
        }
        val session = createSession(harness)

        session.startStream(P2pStreamRequest(hashA, fileIdx = 0))
        val state = assertIs<P2pStreamingState.Streaming>(session.state.value)
        assertTrue(state.quickStart)
        session.shutdown().join()
    }
}
