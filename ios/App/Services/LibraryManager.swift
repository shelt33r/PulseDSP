import Foundation
import AVFoundation
import UIKit

@MainActor
final class LibraryManager: ObservableObject {
    @Published private(set) var tracks: [Track] = []
    @Published private(set) var isScanning: Bool = false
    @Published var sortOrder: TrackSortOrder = .trackNumber {
        didSet {
            UserDefaults.standard.set(sortOrder.rawValue, forKey: Self.sortOrderKey)
            tracks = Self.sorted(tracks, by: sortOrder)
        }
    }
    @Published private(set) var favoriteIDs: Set<String> = []
    @Published private(set) var playCounts: [String: Int] = [:]

    private static let sortOrderKey = "PulseDSP.SortOrder.v1"
    private let supportedExtensions: Set<String> = ["mp3", "flac", "m4a", "aac", "wav", "aiff", "aif", "alac"]
    private let artworkMemCache = NSCache<NSString, UIImage>()

    private var cacheDir: URL {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        return caches.appendingPathComponent("PulseDSP", isDirectory: true)
    }

    private var indexURL: URL { cacheDir.appendingPathComponent("library_index.json") }
    private var favoritesURL: URL { cacheDir.appendingPathComponent("favorites.json") }
    private var playStatsURL: URL { cacheDir.appendingPathComponent("play_stats.json") }
    private var artworkDir: URL { cacheDir.appendingPathComponent("artwork", isDirectory: true) }

    init() {
        artworkMemCache.countLimit = 120
        if let rawSort = UserDefaults.standard.string(forKey: Self.sortOrderKey),
           let saved = TrackSortOrder(rawValue: rawSort) {
            self.sortOrder = saved
        }
        ensureDirectories()
        loadPersistedState()
    }

    private func ensureDirectories() {
        let fm = FileManager.default
        try? fm.createDirectory(at: cacheDir, withIntermediateDirectories: true)
        try? fm.createDirectory(at: artworkDir, withIntermediateDirectories: true)
    }

    private func loadPersistedState() {
        if let data = try? Data(contentsOf: indexURL),
           let cached = try? JSONDecoder().decode([Track].self, from: data) {
            self.tracks = Self.sorted(cached, by: sortOrder)
        }
        if let data = try? Data(contentsOf: favoritesURL),
           let favs = try? JSONDecoder().decode(Set<String>.self, from: data) {
            self.favoriteIDs = favs
        }
        if let data = try? Data(contentsOf: playStatsURL),
           let stats = try? JSONDecoder().decode([String: Int].self, from: data) {
            self.playCounts = stats
        }
    }

    func rescan() {
        guard !isScanning else { return }
        isScanning = true
        let existingById = Dictionary(uniqueKeysWithValues: tracks.map { ($0.id, $0) })
        let currentSort = sortOrder
        let exts = supportedExtensions
        let artDir = artworkDir
        let idxURL = indexURL

        Task.detached(priority: .utility) {
            let docsURL = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            let fm = FileManager.default
            var discovered: [Track] = []

            if let enumerator = fm.enumerator(
                at: docsURL,
                includingPropertiesForKeys: [.isRegularFileKey, .contentModificationDateKey, .creationDateKey, .fileSizeKey],
                options: [.skipsHiddenFiles]
            ) {
                let docsPath = docsURL.standardizedFileURL.path
                while let obj = enumerator.nextObject() as? URL {
                    let ext = obj.pathExtension.lowercased()
                    guard exts.contains(ext) else { continue }
                    guard let res = try? obj.resourceValues(forKeys: [.isRegularFileKey, .contentModificationDateKey, .creationDateKey, .fileSizeKey]),
                          res.isRegularFile == true else { continue }

                    let fullPath = obj.standardizedFileURL.path
                    let relId = fullPath.hasPrefix(docsPath + "/")
                        ? String(fullPath.dropFirst(docsPath.count + 1))
                        : obj.lastPathComponent
                    let modDate = res.contentModificationDate ?? Date.distantPast
                    let addDate = res.creationDate ?? modDate
                    let fileSize = Int64(res.fileSize ?? 0)

                    if let cached = existingById[relId],
                       abs(cached.modifiedDate.timeIntervalSince(modDate)) < 1.0,
                       cached.fileSize == fileSize {
                        discovered.append(cached)
                        continue
                    }

                    let parsed = await Self.extractTrackMetadata(
                        url: obj,
                        relId: relId,
                        fileSize: fileSize,
                        dateAdded: addDate,
                        modifiedDate: modDate,
                        artworkDir: artDir
                    )
                    discovered.append(parsed)
                }
            }

            let sorted = Self.sorted(discovered, by: currentSort)
            if let data = try? JSONEncoder().encode(sorted) {
                try? data.write(to: idxURL, options: .atomic)
            }

            await MainActor.run {
                self.tracks = sorted
                self.isScanning = false
            }
        }
    }

    func importFile(from url: URL) {
        let ext = url.pathExtension.lowercased()
        guard supportedExtensions.contains(ext) || ext == "lrc" else { return }

        let docsURL = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let accessed = url.startAccessingSecurityScopedResource()
        defer {
            if accessed { url.stopAccessingSecurityScopedResource() }
        }

        let destURL = docsURL.appendingPathComponent(url.lastPathComponent)
        let fm = FileManager.default
        do {
            if url.standardizedFileURL != destURL.standardizedFileURL {
                if fm.fileExists(atPath: destURL.path) {
                    try fm.removeItem(at: destURL)
                }
                try fm.copyItem(at: url, to: destURL)
            }
            if ext != "lrc" {
                rescan()
            }
        } catch {
            // Ignore duplicate/in-place errors silently
        }
    }

    func openInFilesApp() {
        let docsURL = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let path = docsURL.path
        if let sharedURL = URL(string: "shareddocuments://\(path)") {
            UIApplication.shared.open(sharedURL)
        }
    }

    func toggleFavorite(_ track: Track) {
        if favoriteIDs.contains(track.id) {
            favoriteIDs.remove(track.id)
        } else {
            favoriteIDs.insert(track.id)
        }
        if let data = try? JSONEncoder().encode(favoriteIDs) {
            try? data.write(to: favoritesURL, options: .atomic)
        }
    }

    func isFavorite(_ track: Track) -> Bool {
        favoriteIDs.contains(track.id)
    }

    func recordPlay(for track: Track) {
        playCounts[track.id, default: 0] += 1
        if let data = try? JSONEncoder().encode(playCounts) {
            try? data.write(to: playStatsURL, options: .atomic)
        }
    }

    func artworkImage(for track: Track?) -> UIImage? {
        guard let track = track, let name = track.artworkFileName else { return nil }
        let key = name as NSString
        if let cached = artworkMemCache.object(forKey: key) {
            return cached
        }
        let fileURL = artworkDir.appendingPathComponent(name)
        guard let img = UIImage(contentsOfFile: fileURL.path) else { return nil }
        artworkMemCache.setObject(img, forKey: key)
        return img
    }

    func clearArtworkCache() {
        artworkMemCache.removeAllObjects()
        try? FileManager.default.removeItem(at: artworkDir)
        try? FileManager.default.removeItem(at: indexURL)
        ensureDirectories()
        rescan()
    }

    // MARK: - Derived Collections for Home & Library

    var totalDuration: TimeInterval {
        tracks.reduce(0) { $0 + $1.duration }
    }

    var favoriteTracks: [Track] {
        tracks.filter { favoriteIDs.contains($0.id) }
    }

    var recentlyAddedTracks: [Track] {
        Array(tracks.sorted { $0.dateAdded > $1.dateAdded }.prefix(12))
    }

    var topArtistMix: (artist: String, tracks: [Track], totalPlays: Int)? {
        var artistPlays: [String: Int] = [:]
        for track in tracks {
            let artist = track.artist
            guard artist != "Неизвестный исполнитель" else { continue }
            artistPlays[artist, default: 0] += max(1, playCounts[track.id] ?? 0)
        }
        guard let top = artistPlays.max(by: { $0.value < $1.value }) else { return nil }
        let matching = tracks.filter { $0.artist == top.key }
        let plays = matching.reduce(0) { $0 + (playCounts[$1.id] ?? 0) }
        return (top.key, matching, plays)
    }

    var dailyMixTracks: [Track] {
        let sortedByPlays = tracks.sorted { (playCounts[$0.id] ?? 0) > (playCounts[$1.id] ?? 0) }
        return Array(sortedByPlays.prefix(25))
    }

    var totalPlayCount: Int {
        playCounts.values.reduce(0, +)
    }

    // MARK: - Sorting

    nonisolated static func sorted(_ list: [Track], by order: TrackSortOrder) -> [Track] {
        switch order {
        case .trackNumber:
            return list.sorted { lhs, rhs in
                if lhs.discNumber != rhs.discNumber {
                    return lhs.discNumber < rhs.discNumber
                }
                if lhs.trackNumber != rhs.trackNumber {
                    if lhs.trackNumber == 0 { return false }
                    if rhs.trackNumber == 0 { return true }
                    return lhs.trackNumber < rhs.trackNumber
                }
                return lhs.fileName.localizedStandardCompare(rhs.fileName) == .orderedAscending
            }
        case .dateAdded:
            return list.sorted { $0.dateAdded > $1.dateAdded }
        case .title:
            return list.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
        case .artist:
            return list.sorted {
                let cmp = $0.artist.localizedStandardCompare($1.artist)
                if cmp != .orderedSame { return cmp == .orderedAscending }
                return $0.title.localizedStandardCompare($1.title) == .orderedAscending
            }
        case .fileSize:
            return list.sorted { $0.fileSize > $1.fileSize }
        }
    }

    // MARK: - Metadata Extraction

    private nonisolated static func extractTrackMetadata(
        url: URL,
        relId: String,
        fileSize: Int64,
        dateAdded: Date,
        modifiedDate: Date,
        artworkDir: URL
    ) async -> Track {
        let asset = AVURLAsset(url: url)
        var title = url.deletingPathExtension().lastPathComponent
        var artist = "Неизвестный исполнитель"
        var album = "Неизвестный альбом"
        var discNumber = 1
        var trackNumber = 0
        var duration: TimeInterval = 0
        var sampleRateHz = 44100
        var artworkFileName: String?

        if let dur = try? await asset.load(.duration) {
            let sec = CMTimeGetSeconds(dur)
            if sec.isFinite && sec > 0 { duration = sec }
        }

        if let audioTracks = try? await asset.loadTracks(withMediaType: .audio),
           let first = audioTracks.first,
           let descs = try? await first.load(.formatDescriptions),
           let desc = descs.first,
           let asbd = CMAudioFormatDescriptionGetStreamBasicDescription(desc) {
            if asbd.pointee.mSampleRate > 0 {
                sampleRateHz = Int(asbd.pointee.mSampleRate)
            }
        }

        if let metadata = try? await asset.load(.commonMetadata) {
            for item in metadata {
                guard let key = item.commonKey else { continue }
                switch key {
                case .commonKeyTitle:
                    if let val = try? await item.load(.stringValue), !val.isEmpty { title = val }
                case .commonKeyArtist:
                    if let val = try? await item.load(.stringValue), !val.isEmpty { artist = val }
                case .commonKeyAlbumName:
                    if let val = try? await item.load(.stringValue), !val.isEmpty { album = val }
                case .commonKeyArtwork:
                    if artworkFileName == nil, let data = try? await item.load(.dataValue) {
                        artworkFileName = saveCompressedArtwork(data: data, relId: relId, artworkDir: artworkDir)
                    }
                default:
                    break
                }
            }
        }

        // Extract trackNumber & discNumber from format-specific metadata (ID3 / iTunes / QuickTime)
        if let formats = try? await asset.load(.availableMetadataFormats) {
            for fmt in formats {
                guard let items = try? await asset.loadMetadata(for: fmt) else { continue }
                for item in items {
                    let keyStr = (item.key as? String)?.lowercased() ?? ""
                    if keyStr.contains("trkn") || keyStr.contains("track") || keyStr == "trck" {
                        if let parsed = await parseTrackOrDiscNumber(from: item), trackNumber == 0 {
                            trackNumber = parsed
                        }
                    } else if keyStr.contains("disk") || keyStr.contains("disc") || keyStr == "tpos" {
                        if let parsed = await parseTrackOrDiscNumber(from: item), parsed > 0 {
                            discNumber = parsed
                        }
                    }
                }
            }
        }

        // FLAC Vorbis comment fallback for trackNumber / discNumber if still 0
        if url.pathExtension.lowercased() == "flac" && trackNumber == 0 {
            let flacInfo = parseFlacVorbisTags(url: url)
            if flacInfo.track > 0 { trackNumber = flacInfo.track }
            if flacInfo.disc > 0 { discNumber = flacInfo.disc }
        }

        let ext = url.pathExtension.uppercased()
        let fmtLabel = ext.isEmpty ? "PCM" : ext

        return Track(
            id: relId,
            fileName: url.lastPathComponent,
            title: title,
            artist: artist,
            album: album,
            discNumber: discNumber,
            trackNumber: trackNumber,
            duration: duration,
            formatLabel: fmtLabel,
            sampleRateHz: sampleRateHz,
            fileSize: fileSize,
            dateAdded: dateAdded,
            modifiedDate: modifiedDate,
            artworkFileName: artworkFileName
        )
    }

    private nonisolated static func parseTrackOrDiscNumber(from item: AVMetadataItem) async -> Int? {
        if let num = try? await item.load(.numberValue) {
            return num.intValue
        }
        if let str = try? await item.load(.stringValue) {
            let firstPart = str.split(separator: "/").first.map(String.init) ?? str
            return Int(firstPart.trimmingCharacters(in: .whitespaces))
        }
        if let data = try? await item.load(.dataValue), data.count >= 4 {
            // iTunes trkn/disk binary atom: bytes 2..3 big-endian UInt16
            let val = Int(data[2]) << 8 | Int(data[3])
            if val > 0 { return val }
        }
        return nil
    }

    private nonisolated static func parseFlacVorbisTags(url: URL) -> (track: Int, disc: Int) {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return (0, 0) }
        defer { try? handle.close() }
        guard let header = try? handle.read(upToCount: 65536), header.count > 8 else { return (0, 0) }
        guard String(data: header.prefix(4), encoding: .ascii) == "fLaC" else { return (0, 0) }

        var track = 0
        var disc = 0
        var offset = 4
        while offset + 4 <= header.count {
            let b0 = header[offset]
            let isLast = (b0 & 0x80) != 0
            let blockType = b0 & 0x7F
            let blockLen = (Int(header[offset + 1]) << 16) | (Int(header[offset + 2]) << 8) | Int(header[offset + 3])
            offset += 4
            if offset + blockLen > header.count { break }

            if blockType == 4 { // VORBIS_COMMENT
                let blockData = header.subdata(in: offset..<(offset + blockLen))
                if let text = String(data: blockData, encoding: .utf8) ?? String(data: blockData, encoding: .isoLatin1) {
                    for line in text.components(separatedBy: "\0") {
                        let upper = line.uppercased()
                        if upper.contains("TRACKNUMBER="), let eq = upper.range(of: "TRACKNUMBER=") {
                            let val = String(upper[eq.upperBound...]).split(separator: "/").first.map(String.init) ?? ""
                            if let n = Int(val.filter(\.isNumber)) { track = n }
                        } else if upper.contains("DISCNUMBER="), let eq = upper.range(of: "DISCNUMBER=") {
                            let val = String(upper[eq.upperBound...]).split(separator: "/").first.map(String.init) ?? ""
                            if let n = Int(val.filter(\.isNumber)) { disc = n }
                        }
                    }
                }
                break
            }
            offset += blockLen
            if isLast { break }
        }
        return (track, disc)
    }

    private nonisolated static func saveCompressedArtwork(data: Data, relId: String, artworkDir: URL) -> String? {
        guard let image = UIImage(data: data) else { return nil }
        let maxSide: CGFloat = 600
        let scale = min(1.0, maxSide / max(image.size.width, image.size.height))
        let targetSize = CGSize(width: floor(image.size.width * scale), height: floor(image.size.height * scale))

        UIGraphicsBeginImageContextWithOptions(targetSize, true, 1.0)
        image.draw(in: CGRect(origin: .zero, size: targetSize))
        let resized = UIGraphicsGetImageFromCurrentImageContext()
        UIGraphicsEndImageContext()

        guard let jpeg = (resized ?? image).jpegData(compressionQuality: 0.78) else { return nil }
        let hash = String(relId.hashValue, radix: 16).replacingOccurrences(of: "-", with: "n")
        let fileName = "art_\(hash).jpg"
        let outURL = artworkDir.appendingPathComponent(fileName)
        try? jpeg.write(to: outURL, options: .atomic)
        return fileName
    }
}
