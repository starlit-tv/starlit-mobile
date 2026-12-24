package com.nuvio.app.features.p2p

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.nuvio.app.core.i18n.localizedP2pUnknownTorrentError
import com.nuvio.engine.NuvioEngine
import com.nuvio.engine.NuvioEngineConfig
import com.nuvio.engine.NuvioEngineException
import com.nuvio.engine.NuvioEngineStats
import com.nuvio.engine.NuvioEvent
import com.nuvio.engine.NuvioStorageMode
import com.nuvio.engine.NuvioStream
import com.nuvio.engine.NuvioStreamStats
import com.nuvio.engine.NuvioTorrentFile
import com.nuvio.engine.NuvioTorrentProfile
import com.nuvio.engine.NuvioUploadMode
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

private const val TAG = "P2pStreamingEngine"
private const val DIAGNOSTIC_TAG = "NuvioP2PDiag"
private const val MEMORY_ONLY_STORAGE_BYTES = 128L * 1024L * 1024L
private const val DISK_MEMORY_CACHE_BYTES = 64L * 1024L * 1024L
private const val HEALTH_PROBE_HASH = "0000000000000000000000000000000000000000"

private val DEFAULT_TRACKERS = listOf(
    "udp://zer0day.ch:1337/announce",
    "udp://tracker.publictracker.xyz:6969/announce",
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://open.demonii.com:1337/announce",
    "udp://open.stealth.si:80/announce",
    "http://tracker.renfei.net:8080/announce",
    "udp://udp.tracker.projectk.org:23333/announce",
    "udp://tracker.tryhackx.org:6969/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://tracker.theoks.net:6969/announce",
    "udp://tracker.startwork.cv:1337/announce",
    "udp://tracker.qu.ax:6969/announce",
    "udp://tracker.plx.im:6969/announce",
    "udp://tracker.nyaa.vc:6969/announce",
    "udp://tracker.iperson.xyz:6969/announce",
    "udp://tracker.gmi.gd:6969/announce",
    "udp://tracker.fnix.net:6969/announce",
    "udp://tracker.flatuslifir.is:6969/announce",
    "udp://tracker.ducks.party:1984/announce",
    "udp://tracker.bluefrog.pw:2710/announce",
)

/** The released Android AAR has no tracker-update API: only re-add a stopped swarm. */
internal fun shouldRefreshTorrentTrackers(
    applied: Set<String>,
    requested: Collection<String>,
    connectedPeers: Int,
): Boolean = connectedPeers == 0 && requested.any { it !in applied }

internal fun buildNuvioEngineConfig(
    stateDirectory: File,
    cacheDirectory: File,
    uploadEnabled: Boolean,
    torrentProfile: P2pTorrentProfile,
    diskCacheCapacityBytes: Long,
    metered: Boolean = false,
): NuvioEngineConfig {
    val useDiskCache = diskCacheCapacityBytes > 0L
    return NuvioEngineConfig(
        warmTorrentTimeoutMilliseconds = if (metered) 1_000 else 60_000,
        dataDirectory = stateDirectory,
        cacheDirectory = cacheDirectory,
        memoryCacheCapacityBytes = if (useDiskCache) DISK_MEMORY_CACHE_BYTES else 0L,
        diskCacheCapacityBytes = diskCacheCapacityBytes,
        storageMode = if (useDiskCache) NuvioStorageMode.Disk else NuvioStorageMode.Memory,
        memoryStorageCapacityBytes = MEMORY_ONLY_STORAGE_BYTES,
        torrentProfile = when (torrentProfile) {
            P2pTorrentProfile.SOFT -> NuvioTorrentProfile.Soft
            P2pTorrentProfile.BALANCED -> NuvioTorrentProfile.Balanced
            P2pTorrentProfile.FAST, P2pTorrentProfile.TURBO -> NuvioTorrentProfile.Fast
        },
        uploadMode = if (uploadEnabled && !metered) {
            NuvioUploadMode.Unlimited
        } else {
            NuvioUploadMode.Disabled
        },
        streamInactivityTimeoutMilliseconds = 0,
    )
}

/** Deletes what the engine saved about torrents, keeping its peer network state. */
internal fun deleteSavedTorrentMetadata(stateDirectory: File) {
    File(stateDirectory, "nuvio-engine-state/resume")
        .listFiles { file -> file.name.endsWith(".resume") }
        ?.forEach(File::delete)
}

internal fun unexpectedStreamStopError(
    requestId: Long,
    eventStreamId: String?,
    currentStreamId: String?,
    message: String?,
    fallbackMessage: String,
): P2pStreamingState.Error? {
    if (requestId != 0L || currentStreamId == null || eventStreamId != currentStreamId) {
        return null
    }
    return P2pStreamingState.Error(
        message?.trim()?.takeIf(String::isNotEmpty) ?: fallbackMessage,
    )
}

internal fun unexpectedTorrentError(
    requestId: Long,
    eventTorrentId: String?,
    currentTorrentId: String?,
    message: String?,
    fallbackMessage: String,
    eventStreamId: String? = null,
    currentStreamId: String? = null,
): P2pStreamingState.Error? {
    if (requestId != 0L ||
        eventTorrentId == null ||
        currentTorrentId == null ||
        eventTorrentId != currentTorrentId ||
        (eventStreamId != null && eventStreamId != currentStreamId)
    ) {
        return null
    }
    return P2pStreamingState.Error(
        message?.trim()?.takeIf(String::isNotEmpty) ?: fallbackMessage,
    )
}

private class RealAndroidP2pEngineHandle(
    private val delegate: NuvioEngine,
) : AndroidP2pEngineHandle {
    override val stats: StateFlow<NuvioEngineStats> get() = delegate.stats
    override val events: Flow<NuvioEvent> get() = delegate.events

    override suspend fun isHealthy(): Boolean = try {
        delegate.files(HEALTH_PROBE_HASH)
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: NuvioEngineException) {
        error.status == ANDROID_STATUS_NOT_FOUND || error.status == ANDROID_STATUS_METADATA_NOT_READY
    } catch (_: Exception) {
        false
    }

    override suspend fun currentStreamStats(streamId: String): NuvioStreamStats =
        delegate.currentStreamStats(streamId)

    override suspend fun addMagnet(magnetUri: String): String =
        delegate.addMagnet(magnetUri)

    override suspend fun files(torrentId: String): List<NuvioTorrentFile> =
        delegate.files(torrentId)

    override suspend fun prepareStream(
        torrentId: String,
        fileIndex: Int?,
        filenameHint: String?,
    ): NuvioStream = delegate.prepareStream(
        torrentId = torrentId,
        fileIndex = fileIndex,
        filenameHint = filenameHint,
    )

    override suspend fun stopStream(streamId: String) {
        delegate.stopStream(streamId)
    }

    override suspend fun removeTorrent(torrentId: String) {
        delegate.removeTorrent(torrentId)
    }

    override suspend fun reclaimDiskCache(targetBytes: Long) {
        delegate.reclaimDiskCache(targetBytes)
    }

    override suspend fun shutdown() {
        delegate.shutdown()
    }
}

actual object P2pStreamingEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var appContext: Context? = null

    private val diagnostics = object : AndroidP2pDiagnostics {
        override fun logDebug(message: () -> String) {
            if (Log.isLoggable(DIAGNOSTIC_TAG, Log.DEBUG)) Log.d(DIAGNOSTIC_TAG, message())
        }

        override fun logInfo(message: String) {
            Log.i(TAG, message)
        }

        override fun logWarn(message: String, error: Throwable?) {
            Log.w(TAG, message, error)
        }

        override fun logError(message: String, error: Throwable?) {
            Log.e(TAG, message, error)
        }

        override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
    }

    private val session = AndroidP2pSession(
        scope = scope,
        engineFactory = AndroidP2pEngineFactory { configKey -> createEngineHandle(configKey) },
        resolveEngineKey = { metered -> resolveConfigKey(metered) },
        defaultTrackers = DEFAULT_TRACKERS,
        unknownErrorFallback = ::localizedP2pUnknownTorrentError,
        isP2pEnabled = {
            P2pSettingsRepository.ensureLoaded()
            P2pSettingsRepository.uiState.value.p2pEnabled
        },
        clearSavedMetadata = {
            appContext?.let { deleteSavedTorrentMetadata(engineStateDirectory(it)) }
        },
        ioDispatcher = Dispatchers.IO,
        diagnostics = diagnostics,
    )

    actual val state: StateFlow<P2pStreamingState> = session.state
    actual val cacheState: StateFlow<P2pCacheUiState> = session.cacheState

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    actual suspend fun startStream(request: P2pStreamRequest, metered: Boolean): String =
        session.startStream(request, metered)

    actual suspend fun clearCache(): P2pCacheClearResult =
        session.clearCache()

    actual fun stopStream() {
        session.stopStream()
    }

    actual fun shutdown() {
        session.shutdown()
    }

    private fun resolveConfigKey(metered: Boolean): AndroidP2pEngineKey {
        P2pSettingsRepository.ensureLoaded()
        val settings = P2pSettingsRepository.uiState.value
        return AndroidP2pEngineKey(
            metered = metered,
            uploadEnabled = settings.enableUpload,
            torrentProfile = if (metered) P2pSettingsStorage.mobileProfile() else settings.torrentProfile,
            diskCacheCapacityBytes = settings.cacheSize.bytes,
        )
    }

    private fun engineStateDirectory(context: Context) =
        File(context.noBackupFilesDir, "nuvio-engine/state")

    private fun createEngineHandle(configKey: AndroidP2pEngineKey): AndroidP2pEngineHandle {
        val context = appContext ?: throw P2pStreamingException("P2P streaming engine is not initialized")
        val stateDirectory = engineStateDirectory(context)
        val cacheDirectory = File(context.cacheDir, "nuvio-engine/payload")
        check(stateDirectory.mkdirs() || stateDirectory.isDirectory) {
            "Could not create the Nuvio Engine state directory"
        }
        check(cacheDirectory.mkdirs() || cacheDirectory.isDirectory) {
            "Could not create the Nuvio Engine cache directory"
        }
        val engine = NuvioEngine.create(
            buildNuvioEngineConfig(
                stateDirectory = stateDirectory,
                cacheDirectory = cacheDirectory,
                metered = configKey.metered,
                uploadEnabled = configKey.uploadEnabled,
                torrentProfile = configKey.torrentProfile,
                diskCacheCapacityBytes = configKey.diskCacheCapacityBytes,
            )
        )
        Log.i(TAG, "Using Starlit Engine ${NuvioEngine.version} (${NuvioEngine.protocolBackendVersion})")
        return RealAndroidP2pEngineHandle(engine)
    }
}
