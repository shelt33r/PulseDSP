import Foundation
import AVFoundation

struct ReplayGainRecord: Codable, Equatable, Sendable {
    let trackId: String
    let fileSize: Int64
    let modifiedTime: TimeInterval
    var trackLufs: Float?
    var trackPeak: Float?
    var trackGainTagDb: Float?
    var albumGainTagDb: Float?
    var albumKey: String?
    var albumLufs: Float?
    var albumPeak: Float?
}

struct ReplayGainScanProgress: Equatable, Sendable {
    let processedCount: Int
    let totalCount: Int
    let currentFileName: String
}

@MainActor
final class ReplayGainManager: ObservableObject {
    @Published private(set) var records: [String: ReplayGainRecord] = [:]
    @Published private(set) var isScanning: Bool = false
    @Published private(set) var scanProgress: ReplayGainScanProgress? = nil

    private var scanTask: Task<Void, Never>? = nil

    private nonisolated static var storeURL: URL {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let dir = appSupport.appendingPathComponent("PulseDSP", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("replaygain_v1.json")
    }

    init() {
        loadRecords()
    }

    func computeGainDb(for track: Track?, settings: DSPSettings) -> Float {
        guard let track = track,
              !settings.globalBypass,
              settings.replayGainMode != .off,
              let rec = records[track.id],
              rec.fileSize == track.fileSize,
              abs(rec.modifiedTime - track.modifiedDate.timeIntervalSince1970) < 1.0 else {
            return 0.0
        }

        let preamp = settings.replayGainPreampDb
        switch settings.replayGainMode {
        case .off:
            return 0.0
        case .track:
            if let tag = rec.trackGainTagDb {
                return min(24.0, max(-24.0, tag + preamp))
            }
            if let lufs = rec.trackLufs {
                return pulse_loudness_compute_gain_db(lufs, rec.trackPeak ?? 0.0, -18.0, preamp)
            }
            return 0.0
        case .album:
            if let tag = rec.albumGainTagDb {
                return min(24.0, max(-24.0, tag + preamp))
            }
            if let lufs = rec.albumLufs {
                return pulse_loudness_compute_gain_db(lufs, rec.albumPeak ?? rec.trackPeak ?? 0.0, -18.0, preamp)
            }
            if let tag = rec.trackGainTagDb {
                return min(24.0, max(-24.0, tag + preamp))
            }
            if let lufs = rec.trackLufs {
                return pulse_loudness_compute_gain_db(lufs, rec.trackPeak ?? 0.0, -18.0, preamp)
            }
            return 0.0
        }
    }

    func startScan(tracks: [Track]) {
        guard !isScanning, !tracks.isEmpty else { return }
        scanTask?.cancel()
        isScanning = true

        let existingSnapshot = records
        scanTask = Task.detached(priority: .utility) { [weak self] in
            guard let self else { return }
            var working = existingSnapshot

            let pending = tracks.filter { track in
                guard let rec = working[track.id] else { return true }
                return rec.fileSize != track.fileSize
                    || abs(rec.modifiedTime - track.modifiedDate.timeIntervalSince1970) >= 1.0
            }

            let total = pending.count
            for (idx, track) in pending.enumerated() {
                if Task.isCancelled { break }
                let progress = ReplayGainScanProgress(
                    processedCount: idx + 1,
                    totalCount: total,
                    currentFileName: track.fileName
                )
                await MainActor.run {
                    self.scanProgress = progress
                }

                let url = track.fileURL
                let albumKey = LibraryManager.normalizedAlbumKey(for: track.album)
                let tags = await Self.readReplayGainTags(from: url)

                let record: ReplayGainRecord
                if tags.trackGainDb != nil || tags.albumGainDb != nil {
                    record = ReplayGainRecord(
                        trackId: track.id,
                        fileSize: track.fileSize,
                        modifiedTime: track.modifiedDate.timeIntervalSince1970,
                        trackLufs: nil,
                        trackPeak: tags.trackPeak,
                        trackGainTagDb: tags.trackGainDb,
                        albumGainTagDb: tags.albumGainDb,
                        albumKey: albumKey
                    )
                } else if let measured = await Self.measureLoudness(url: url) {
                    record = ReplayGainRecord(
                        trackId: track.id,
                        fileSize: track.fileSize,
                        modifiedTime: track.modifiedDate.timeIntervalSince1970,
                        trackLufs: measured.lufs,
                        trackPeak: measured.peak,
                        albumKey: albumKey
                    )
                } else {
                    record = ReplayGainRecord(
                        trackId: track.id,
                        fileSize: track.fileSize,
                        modifiedTime: track.modifiedDate.timeIntervalSince1970,
                        albumKey: albumKey
                    )
                }

                working[track.id] = record
                let snapshot = working
                await MainActor.run {
                    self.records = snapshot
                }
                if (idx + 1) % 12 == 0 || idx + 1 == total {
                    Self.saveRecordsToDisk(snapshot)
                }
            }

            // Recompute energy-averaged album loudness for albums with >= 2 measured tracks
            var byAlbum: [String: [ReplayGainRecord]] = [:]
            for rec in working.values {
                guard let key = rec.albumKey, !key.isEmpty,
                      let lufs = rec.trackLufs, lufs > -99.0 else { continue }
                byAlbum[key, default: []].append(rec)
            }
            for (_, group) in byAlbum where group.count >= 2 {
                var energySum = 0.0
                var maxPeak: Float = 0.0
                for entry in group {
                    guard let lufs = entry.trackLufs else { continue }
                    energySum += pow(10.0, (Double(lufs) + 0.691) / 10.0)
                    maxPeak = max(maxPeak, entry.trackPeak ?? 0.0)
                }
                let avgEnergy = energySum / Double(group.count)
                guard avgEnergy > 0.0 else { continue }
                let albumLufs = Float(-0.691 + 10.0 * log10(avgEnergy))
                for var entry in group {
                    entry.albumLufs = albumLufs
                    entry.albumPeak = maxPeak
                    working[entry.trackId] = entry
                }
            }

            let finalSnapshot = working
            Self.saveRecordsToDisk(finalSnapshot)
            await MainActor.run {
                self.records = finalSnapshot
                self.isScanning = false
                self.scanProgress = nil
            }
        }
    }

    func cancelScan() {
        scanTask?.cancel()
        scanTask = nil
        isScanning = false
        scanProgress = nil
    }

    /// Clears only LoudnessMeter-measured entries, keeping values read from embedded file tags.
    func clearMeasured() {
        guard !isScanning else { return }
        let kept = records.filter { _, rec in
            rec.trackGainTagDb != nil || rec.albumGainTagDb != nil
        }
        records = kept
        Self.saveRecordsToDisk(kept)
    }

    private func loadRecords() {
        let url = Self.storeURL
        guard let data = try? Data(contentsOf: url),
              let decoded = try? JSONDecoder().decode([String: ReplayGainRecord].self, from: data) else {
            return
        }
        records = decoded
    }

    nonisolated private static func saveRecordsToDisk(_ map: [String: ReplayGainRecord]) {
        guard let data = try? JSONEncoder().encode(map) else { return }
        try? data.write(to: storeURL, options: .atomic)
    }

    // MARK: - Tag Reading

    private struct TagResult {
        var trackGainDb: Float?
        var albumGainDb: Float?
        var trackPeak: Float?
    }

    nonisolated private static func parseGainDb(_ raw: String) -> Float? {
        let cleaned = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .replacingOccurrences(of: "db", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard let v = Float(cleaned), v.isFinite else { return nil }
        return min(24.0, max(-24.0, v))
    }

    nonisolated private static func readReplayGainTags(from url: URL) async -> TagResult {
        var out = TagResult()
        let asset = AVURLAsset(url: url)
        guard let formats = try? await asset.load(.availableMetadataFormats) else {
            return out
        }
        for fmt in formats {
            guard let items = try? await asset.loadMetadata(for: fmt) else { continue }
            for item in items {
                let rawKey = (item.key as? String)?.uppercased() ?? ""
                let extraName = ((try? await item.load(.extraAttributes))?[.info] as? String)?.uppercased() ?? ""
                let identifier = item.identifier?.rawValue.uppercased() ?? ""
                let combined = "\(rawKey) \(extraName) \(identifier)"
                if combined.contains("REPLAYGAIN_TRACK_GAIN") {
                    if let str = try? await item.load(.stringValue) {
                        out.trackGainDb = parseGainDb(str)
                    }
                } else if combined.contains("REPLAYGAIN_ALBUM_GAIN") {
                    if let str = try? await item.load(.stringValue) {
                        out.albumGainDb = parseGainDb(str)
                    }
                } else if combined.contains("REPLAYGAIN_TRACK_PEAK") {
                    if let str = try? await item.load(.stringValue),
                       let p = Float(str.trimmingCharacters(in: .whitespacesAndNewlines)),
                       p.isFinite, p >= 0.0 {
                        out.trackPeak = min(4.0, p)
                    }
                } else if combined.contains("R128_TRACK_GAIN"), out.trackGainDb == nil {
                    if let str = try? await item.load(.stringValue),
                       let q = Int(str.trimmingCharacters(in: .whitespacesAndNewlines)) {
                        out.trackGainDb = min(24.0, max(-24.0, Float(q) / 256.0 + 5.0))
                    }
                }
            }
        }
        return out
    }

    // MARK: - Offline Loudness Analysis (AVAssetReader -> CoreDSP LoudnessMeter)

    nonisolated private static func measureLoudness(url: URL) async -> (lufs: Float, peak: Float)? {
        let asset = AVURLAsset(url: url)
        guard let audioTrack = (try? await asset.loadTracks(withMediaType: .audio))?.first,
              let reader = try? AVAssetReader(asset: asset) else {
            return nil
        }

        var sampleRate: Double = 48000.0
        if let descs = try? await audioTrack.load(.formatDescriptions),
           let first = descs.first,
           let asbd = CMAudioFormatDescriptionGetStreamBasicDescription(first),
           asbd.pointee.mSampleRate >= 8000.0 {
            sampleRate = asbd.pointee.mSampleRate
        }

        let outputSettings: [String: Any] = [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVLinearPCMBitDepthKey: 32,
            AVLinearPCMIsFloatKey: true,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false,
            AVNumberOfChannelsKey: 2,
            AVSampleRateKey: sampleRate
        ]
        let output = AVAssetReaderTrackOutput(track: audioTrack, outputSettings: outputSettings)
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { return nil }
        reader.add(output)
        guard reader.startReading() else { return nil }

        guard let meter = pulse_loudness_create(sampleRate) else {
            reader.cancelReading()
            return nil
        }
        defer { pulse_loudness_destroy(meter) }

        while reader.status == .reading {
            if Task.isCancelled {
                reader.cancelReading()
                return nil
            }
            guard let sampleBuffer = output.copyNextSampleBuffer() else { break }
            if let blockBuffer = CMSampleBufferGetDataBuffer(sampleBuffer) {
                let length = CMBlockBufferGetDataLength(blockBuffer)
                let frames = length / (MemoryLayout<Float>.size * 2)
                if frames > 0 {
                    var dataPtr: UnsafeMutablePointer<Int8>?
                    var lengthAtOffset: Int = 0
                    if CMBlockBufferGetDataPointer(
                        blockBuffer,
                        atOffset: 0,
                        lengthAtOffsetOut: &lengthAtOffset,
                        totalLengthOut: nil,
                        dataPointerOut: &dataPtr
                    ) == kCMBlockBufferNoErr,
                       let ptr = dataPtr,
                       lengthAtOffset >= frames * MemoryLayout<Float>.size * 2 {
                        ptr.withMemoryRebound(to: Float.self, capacity: frames * 2) { floatPtr in
                            pulse_loudness_process(meter, floatPtr, frames)
                        }
                    } else {
                        var copy = [Float](repeating: 0, count: frames * 2)
                        copy.withUnsafeMutableBytes { rawBuf in
                            if let base = rawBuf.baseAddress {
                                CMBlockBufferCopyDataBytes(blockBuffer, atOffset: 0, dataLength: frames * MemoryLayout<Float>.size * 2, destination: base)
                            }
                        }
                        copy.withUnsafeBufferPointer { floatBuf in
                            if let base = floatBuf.baseAddress {
                                pulse_loudness_process(meter, base, frames)
                            }
                        }
                    }
                }
            }
            CMSampleBufferInvalidate(sampleBuffer)
        }

        let lufs = pulse_loudness_get_integrated_lufs(meter)
        let peak = pulse_loudness_get_sample_peak(meter)
        return lufs > -99.0 ? (lufs, peak) : nil
    }
}
