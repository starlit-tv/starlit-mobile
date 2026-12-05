package com.nuvio.app.features.player.skip

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.get
import kotlinx.cinterop.reinterpret
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import platform.Foundation.NSData

/** Registered by the iOS host before Compose starts. Only local file URLs are accepted. */
interface IosFingerprintReader {
    fun identity(uri: String): String?
    fun read(uri: String, tail: Boolean, sink: IosFingerprintSink): Boolean
}

object IosFingerprintReaderRegistry {
    private var reader: IosFingerprintReader? = null

    fun register(reader: IosFingerprintReader) {
        this.reader = reader
    }

    internal fun current(): IosFingerprintReader? = reader
}

/** Swift hands off bounded, timestamped PCM blocks; no raw audio is stored. */
class IosFingerprintSink internal constructor(private val active: () -> Boolean) {
    private var fingerprint: MobilePcmFingerprint? = null

    fun isActive(): Boolean = active()
    fun isComplete(): Boolean = fingerprint?.complete == true

    fun start(durationMs: Long, offsetMs: Long): Boolean {
        if (!isActive() || fingerprint != null || durationMs !in FINGERPRINT_MIN_DURATION_MS..86_400_000L ||
            offsetMs !in 0..(durationMs - FINGERPRINT_WINDOW_MS)
        ) return false
        fingerprint = MobilePcmFingerprint(durationMs, offsetMs)
        return true
    }

    @OptIn(ExperimentalForeignApi::class)
    fun append(data: NSData, timestampUs: Long, sampleRate: Int, channels: Int): Boolean {
        if (!isActive() || data.length == 0UL || data.length > 4_000_000UL || data.length % 2UL != 0UL) return false
        val bytes = data.bytes?.reinterpret<UByteVar>() ?: return false
        return fingerprint?.append(timestampUs, sampleRate, channels, data.length.toInt() / 2) { index ->
            val low = bytes[index * 2].toInt()
            val high = bytes[index * 2 + 1].toInt()
            (low or (high shl 8)).toShort().toInt()
        } == true
    }

    internal fun finish(): MobileFingerprintWindow? = fingerprint?.finish()
}

internal actual fun mobileFingerprintFileIdentity(uri: String): String? =
    IosFingerprintReaderRegistry.current()?.identity(uri)

internal actual suspend fun readMobileFingerprint(uri: String, tail: Boolean): MobileFingerprintWindow? {
    val context = currentCoroutineContext()
    val reader = IosFingerprintReaderRegistry.current() ?: return null
    val identity = reader.identity(uri) ?: return null
    val sink = IosFingerprintSink { context.isActive }
    if (!reader.read(uri, tail, sink) || !context.isActive || identity != reader.identity(uri)) return null
    return sink.finish()
}
