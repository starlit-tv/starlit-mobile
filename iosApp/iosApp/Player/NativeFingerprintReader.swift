import AVFoundation
import ComposeApp
import Foundation

/// A separate local-only reader. It never uses the player's network source or credentials.
final class NativeFingerprintReader: NSObject, IosFingerprintReader {
    private let windowMs: Int64 = 180_000
    private let minimumDurationMs: Int64 = 600_000

    func identity(uri: String) -> String? {
        guard let url = localURL(uri),
              let values = try? url.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey, .contentModificationDateKey]),
              values.isRegularFile == true, let size = values.fileSize, size > 0,
              let modified = values.contentModificationDate else { return nil }
        return "\(url.path)|\(size)|\(modified.timeIntervalSince1970)"
    }

    func read(uri: String, tail: Bool, sink: IosFingerprintSink) -> Bool {
        guard let url = localURL(uri), sink.isActive() else { return false }
        let deadline = ProcessInfo.processInfo.systemUptime + 11
        let asset = AVURLAsset(url: url, options: [
            AVURLAssetReferenceRestrictionsKey: NSNumber(value: AVAssetReferenceRestrictions.forbidAll.rawValue)
        ])
        let tracks = asset.tracks(withMediaType: .audio)
        // MPV and AVFoundation need not agree on the order of multiple tracks.
        guard sink.isActive(), ProcessInfo.processInfo.systemUptime < deadline,
              tracks.count == 1, let track = tracks.first,
              !asset.hasProtectedContent, asset.duration.seconds.isFinite,
              asset.duration.seconds >= Double(minimumDurationMs) / 1000,
              asset.duration.seconds <= 86_400 else { return false }
        let duration = Int64((asset.duration.seconds * 1000).rounded())
        let offset = tail ? duration - windowMs : 0
        guard sink.start(durationMs: duration, offsetMs: offset),
              let reader = try? AVAssetReader(asset: asset) else { return false }
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVLinearPCMBitDepthKey: 16,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false
        ])
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { return false }
        reader.add(output)
        reader.timeRange = CMTimeRange(
            start: CMTime(value: offset, timescale: 1000),
            duration: CMTime(value: windowMs, timescale: 1000)
        )
        guard sink.isActive(), ProcessInfo.processInfo.systemUptime < deadline,
              reader.startReading() else { return false }
        defer { reader.cancelReading() }
        return consume(reader: reader, output: output, sink: sink, deadline: deadline)
    }

    private func localURL(_ uri: String) -> URL? {
        guard let url = URL(string: uri), url.isFileURL,
              url.host == nil || url.host == "",
              url.query == nil, url.fragment == nil else { return nil }
        let file = url.standardizedFileURL.resolvingSymlinksInPath()
        guard ["mp4", "m4v", "mov"].contains(file.pathExtension.lowercased()) else { return nil }
        return file
    }

    private func consume(
        reader: AVAssetReader, output: AVAssetReaderTrackOutput,
        sink: IosFingerprintSink, deadline: TimeInterval
    ) -> Bool {
        var bytesRead = 0
        while reader.status == .reading && !sink.isComplete() {
            guard sink.isActive(), ProcessInfo.processInfo.systemUptime < deadline else { return false }
            let accepted: Bool = autoreleasepool {
                guard let sample = output.copyNextSampleBuffer() else {
                    return reader.status == .completed
                }
                return append(sample: sample, sink: sink, bytesRead: &bytesRead)
            }
            if !accepted { return false }
        }
        return sink.isActive() && (sink.isComplete() || reader.status == .completed)
    }

    private func append(sample: CMSampleBuffer, sink: IosFingerprintSink, bytesRead: inout Int) -> Bool {
        guard let description = CMSampleBufferGetFormatDescription(sample),
              let format = CMAudioFormatDescriptionGetStreamBasicDescription(description)?.pointee,
              format.mFormatID == kAudioFormatLinearPCM,
              format.mBitsPerChannel == 16,
              format.mFormatFlags & (kAudioFormatFlagIsFloat | kAudioFormatFlagIsBigEndian |
                                    kAudioFormatFlagIsNonInterleaved) == 0,
              format.mSampleRate.isFinite, (8_000...192_000).contains(format.mSampleRate),
              (1...8).contains(format.mChannelsPerFrame),
              format.mBytesPerFrame == format.mChannelsPerFrame * 2,
              let block = CMSampleBufferGetDataBuffer(sample) else { return false }
        let length = CMBlockBufferGetDataLength(block)
        let timestamp = CMSampleBufferGetPresentationTimeStamp(sample).seconds
        guard length > 0, length <= 4_000_000, bytesRead + length <= 256 * 1024 * 1024,
              timestamp.isFinite, abs(timestamp) < 86_401 else { return false }
        bytesRead += length
        var data = Data(count: length)
        let status = data.withUnsafeMutableBytes { bytes -> OSStatus in
            guard let destination = bytes.baseAddress else { return -1 }
            return CMBlockBufferCopyDataBytes(block, atOffset: 0, dataLength: length, destination: destination)
        }
        guard status == noErr else { return false }
        return sink.append(
            data: data, timestampUs: Int64((timestamp * 1_000_000).rounded()),
            sampleRate: Int32(format.mSampleRate.rounded()), channels: Int32(format.mChannelsPerFrame)
        )
    }
}
