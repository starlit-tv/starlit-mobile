package com.nuvio.app.features.player.skip

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import java.io.File
import java.net.URI
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private fun localMediaFile(uri: String): File? = try {
    val parsed = URI(uri)
    if (parsed.scheme != "file" || parsed.authority != null) null
    else File(parsed).canonicalFile.takeIf { it.isFile && it.length() > 0 }
} catch (_: Exception) {
    null
}

internal actual fun mobileFingerprintFileIdentity(uri: String): String? =
    localMediaFile(uri)?.let { "${it.path}|${it.length()}|${it.lastModified()}" }

internal actual suspend fun readMobileFingerprint(uri: String, tail: Boolean): MobileFingerprintWindow? =
    withContext(Dispatchers.IO) {
        val file = localMediaFile(uri) ?: return@withContext null
        val identity = mobileFingerprintFileIdentity(uri) ?: return@withContext null
        val extractor = MediaExtractor()
        try {
            file.inputStream().use { extractor.setDataSource(it.fd) }
            val result = extractWindow(extractor, tail)
            result?.takeIf { mobileFingerprintFileIdentity(uri) == identity }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Unsupported formats, inaccessible files and codec failures are ordinary misses.
            null
        } finally {
            extractor.release()
        }
    }

private suspend fun extractWindow(extractor: MediaExtractor, tail: Boolean): MobileFingerprintWindow? {
    val tracks = (0 until extractor.trackCount).filter {
        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
    }
    // A player's track list can be reordered by the platform. Refuse ambiguous files.
    val track = tracks.singleOrNull() ?: return null
    val format = extractor.getTrackFormat(track)
    val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
    if (!format.containsKey(MediaFormat.KEY_DURATION)) return null
    val durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000
    if (durationMs !in FINGERPRINT_MIN_DURATION_MS..86_400_000L) return null
    val offsetMs = if (tail) durationMs - FINGERPRINT_WINDOW_MS else 0
    val fingerprint = MobilePcmFingerprint(durationMs, offsetMs)
    extractor.selectTrack(track)
    extractor.seekTo(offsetMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    val decoder = MediaCodec.createDecoderByType(mime)
    try {
        decoder.configure(format, null, null, 0)
        decoder.start()
        return CodecWindow(extractor, decoder, fingerprint, offsetMs).read()
    } finally {
        decoder.release()
    }
}

/** Limits apply even if the decoder stalls or a malformed file has misleading timestamps. */
private class CodecWindow(
    private val extractor: MediaExtractor,
    private val decoder: MediaCodec,
    private val fingerprint: MobilePcmFingerprint,
    private val offsetMs: Long,
) {
    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var outputDone = false
    private var inputBytes = 0L
    private var sampleRate = 0
    private var channels = 0

    suspend fun read(): MobileFingerprintWindow? {
        val deadline = SystemClock.elapsedRealtime() + 11_000L
        while (!outputDone && !fingerprint.complete) {
            currentCoroutineContext().ensureActive()
            if (SystemClock.elapsedRealtime() >= deadline || inputBytes > 48L * 1024 * 1024) return null
            if (!inputDone && !feed()) return null
            if (!drain()) return null
        }
        return fingerprint.finish()
    }

    private fun feed(): Boolean {
        val index = decoder.dequeueInputBuffer(5_000)
        if (index < 0) return true
        val buffer = decoder.getInputBuffer(index) ?: return false
        buffer.clear()
        val timestamp = extractor.sampleTime
        val endUs = (offsetMs + FINGERPRINT_WINDOW_MS + 2_000) * 1000
        val size = if (timestamp < 0 || timestamp > endUs) -1 else extractor.readSampleData(buffer, 0)
        if (size < 0) {
            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputDone = true
        } else {
            if (size > buffer.capacity() || inputBytes + size > 48L * 1024 * 1024) return false
            inputBytes += size
            decoder.queueInputBuffer(index, 0, size, timestamp, 0)
            extractor.advance()
        }
        return true
    }

    private fun drain(): Boolean {
        val index = decoder.dequeueOutputBuffer(info, 5_000)
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val format = decoder.outputFormat
            val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else AudioFormat.ENCODING_PCM_16BIT
            if (encoding != AudioFormat.ENCODING_PCM_16BIT) return false
            sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            return true
        }
        if (index < 0) return true
        try {
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val buffer = decoder.getOutputBuffer(index)?.order(ByteOrder.nativeOrder()) ?: return false
                if (info.offset < 0 || info.size % 2 != 0 ||
                    info.offset.toLong() + info.size > buffer.limit()
                ) return false
                if (!fingerprint.append(info.presentationTimeUs, sampleRate, channels, info.size / 2) {
                        buffer.getShort(info.offset + it * 2).toInt()
                    }) return false
            }
            outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            return true
        } finally {
            decoder.releaseOutputBuffer(index, false)
        }
    }
}
