import Foundation
import AVFoundation

@MainActor
final class LyricsManager: ObservableObject {
    @Published private(set) var state: LyricsState = .idle
    @Published private(set) var currentTrackID: String?

    private var notFoundTrackIDs: Set<String> = []
    private var activeTask: Task<Void, Never>?
    private var isForeground: Bool = true
    private var deferredNetworkTrack: Track? = nil

    private nonisolated static var isLrclibEnabled: Bool {
        UserDefaults.standard.bool(forKey: PulseSettingsKeys.lyricsOnlineLrclibEnabled)
    }

    private nonisolated static var isLyricsOvhEnabled: Bool {
        UserDefaults.standard.bool(forKey: PulseSettingsKeys.lyricsOnlineOvhEnabled)
    }

    func setForeground(_ foreground: Bool) {
        isForeground = foreground
        guard foreground,
              let pending = deferredNetworkTrack,
              pending.id == currentTrackID else { return }
        deferredNetworkTrack = nil
        loadLyrics(for: pending, forceNetworkRetry: false)
    }

    func clearNotFoundCacheAndReload(for track: Track?) {
        notFoundTrackIDs.removeAll()
        deferredNetworkTrack = nil
        if let track, currentTrackID == track.id, case .notFound = state {
            loadLyrics(for: track, forceNetworkRetry: true)
        }
    }

    private nonisolated static var lyricsCacheDir: URL {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let dir = caches.appendingPathComponent("PulseDSP/lyrics_cache", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private nonisolated static func cachedLyricsURL(for track: Track, ext: String) -> URL {
        let hash = String(track.id.hashValue, radix: 16).replacingOccurrences(of: "-", with: "n")
        return lyricsCacheDir.appendingPathComponent("lyr_\(hash).\(ext)")
    }

    func loadLyrics(for track: Track?, forceNetworkRetry: Bool = false) {
        activeTask?.cancel()

        guard let track = track else {
            currentTrackID = nil
            state = .idle
            return
        }

        currentTrackID = track.id
        if deferredNetworkTrack?.id != track.id {
            deferredNetworkTrack = nil
        }
        let lrclibOn = Self.isLrclibEnabled
        let ovhOn = Self.isLyricsOvhEnabled
        let anyOnlineEnabled = lrclibOn || ovhOn
        let allowNetwork = anyOnlineEnabled && (isForeground || forceNetworkRetry)
        let skipNetwork = !allowNetwork || (!forceNetworkRetry && notFoundTrackIDs.contains(track.id))

        activeTask = Task {
            let resolved = await Self.resolveLyrics(
                for: track,
                skipNetwork: skipNetwork,
                useLrclib: lrclibOn,
                useLyricsOvh: ovhOn
            )
            guard !Task.isCancelled, self.currentTrackID == track.id else { return }
            if case .notFound = resolved {
                if allowNetwork {
                    self.notFoundTrackIDs.insert(track.id)
                    self.deferredNetworkTrack = nil
                } else if anyOnlineEnabled {
                    self.deferredNetworkTrack = track
                } else {
                    self.deferredNetworkTrack = nil
                }
            } else {
                self.deferredNetworkTrack = nil
            }
            self.state = resolved
        }
    }

    func saveLrc(lines: [LyricLine], for track: Track) {
        let serialized = lines.map { line in
            if let ms = line.timeMs, ms >= 0 {
                return "\(line.formattedTimestamp)\(line.text)"
            }
            return line.text
        }.joined(separator: "\n")

        Self.saveLyricsText(serialized, for: track, ext: "lrc")
        notFoundTrackIDs.remove(track.id)

        let parsed = Self.parseLrcWithCoreDSP(serialized)
        if parsed.contains(where: { $0.timeMs != nil }) {
            state = .synced(parsed)
        } else if !serialized.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            state = .plain(serialized)
        } else {
            state = .notFound
        }
    }

    func currentLinesForEditing() -> [LyricLine] {
        switch state {
        case .synced(let lines):
            return lines
        case .plain(let text):
            return text.components(separatedBy: .newlines).map { LyricLine(timeMs: nil, text: $0) }
        default:
            return [LyricLine(timeMs: nil, text: "")]
        }
    }

    func parseLrcWithCoreDSP(_ content: String) -> [LyricLine] {
        Self.parseLrcWithCoreDSP(content)
    }

    func applyImportedLrc(
        from lrcURL: URL,
        originalBaseName: String,
        allTracks: [Track],
        activeTrack: Track?
    ) async -> Int {
        let content: String? = await Task.detached(priority: .userInitiated) {
            (try? String(contentsOf: lrcURL, encoding: .utf8))
                ?? (try? String(contentsOf: lrcURL, encoding: .isoLatin1))
        }.value

        guard let raw = content,
              !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return 0
        }

        let cleanBase = originalBaseName.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let matches = allTracks.filter {
            $0.baseFileNameWithoutExtension.lowercased() == cleanBase
        }

        guard !matches.isEmpty else { return 0 }

        let lrcResolved = lrcURL.standardizedFileURL.resolvingSymlinksInPath()
        for track in matches {
            notFoundTrackIDs.remove(track.id)
            let siblingResolved = track.lrcURL.standardizedFileURL.resolvingSymlinksInPath()
            if siblingResolved.path != lrcResolved.path {
                Self.saveLyricsText(raw, for: track, ext: "lrc")
            }
        }

        let currentId = activeTrack?.id ?? currentTrackID
        if let currentId, matches.contains(where: { $0.id == currentId }) {
            let parsed = Self.parseLrcWithCoreDSP(raw)
            if parsed.contains(where: { $0.timeMs != nil }) {
                state = .synced(parsed)
            } else {
                state = .plain(raw)
            }
        }

        return matches.count
    }

    nonisolated static func parseLrcWithCoreDSP(_ content: String) -> [LyricLine] {
        let doc = content.withCString { cStr in
            pulse_lrc_parse(cStr)
        }
        defer { pulse_lrc_free(doc) }

        var result: [LyricLine] = []
        if doc.line_count > 0, let ptr = doc.lines {
            result.reserveCapacity(doc.line_count)
            for i in 0..<doc.line_count {
                let cLine = ptr[i]
                let text = cLine.text != nil ? String(cString: cLine.text) : ""
                let ms: Int? = cLine.time_ms >= 0 ? Int(cLine.time_ms) : nil
                result.append(LyricLine(timeMs: ms, text: text))
            }
        }
        return result
    }

    // MARK: - Background Resolution (Local -> Embedded -> Optional LRCLIB -> Optional Lyrics.ovh)

    private nonisolated static func resolveLyrics(
        for track: Track,
        skipNetwork: Bool,
        useLrclib: Bool,
        useLyricsOvh: Bool
    ) async -> LyricsState {
        // Step 1: Local sibling .lrc -> .txt -> cache -> embedded tags
        if let localLrc = try? String(contentsOf: track.lrcURL, encoding: .utf8),
           !localLrc.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let parsed = parseLrcWithCoreDSP(localLrc)
            if !parsed.isEmpty {
                return parsed.contains(where: { $0.timeMs != nil }) ? .synced(parsed) : .plain(localLrc)
            }
        }

        if let localTxt = try? String(contentsOf: track.txtLyricsURL, encoding: .utf8),
           !localTxt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return .plain(localTxt)
        }

        if let cachedLrc = try? String(contentsOf: cachedLyricsURL(for: track, ext: "lrc"), encoding: .utf8),
           !cachedLrc.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let parsed = parseLrcWithCoreDSP(cachedLrc)
            if !parsed.isEmpty {
                return parsed.contains(where: { $0.timeMs != nil }) ? .synced(parsed) : .plain(cachedLrc)
            }
        }

        if let cachedTxt = try? String(contentsOf: cachedLyricsURL(for: track, ext: "txt"), encoding: .utf8),
           !cachedTxt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return .plain(cachedTxt)
        }

        if let embedded = await extractEmbeddedLyrics(from: track.fileURL), !embedded.isEmpty {
            let parsed = parseLrcWithCoreDSP(embedded)
            if parsed.contains(where: { $0.timeMs != nil }) {
                return .synced(parsed)
            }
            return .plain(embedded)
        }

        if skipNetwork {
            return .notFound
        }

        // Step 2: LRCLIB (opt-in)
        if useLrclib, let lrclibResult = await fetchFromLRCLIB(track: track) {
            if let synced = lrclibResult.synced, !synced.isEmpty {
                saveLyricsText(synced, for: track, ext: "lrc")
                let parsed = parseLrcWithCoreDSP(synced)
                return parsed.contains(where: { $0.timeMs != nil }) ? .synced(parsed) : .plain(synced)
            } else if let plain = lrclibResult.plain, !plain.isEmpty {
                saveLyricsText(plain, for: track, ext: "txt")
                return .plain(plain)
            }
        }

        // Step 3: Lyrics.ovh fallback (opt-in)
        if useLyricsOvh, let ovhPlain = await fetchFromLyricsOvh(track: track), !ovhPlain.isEmpty {
            saveLyricsText(ovhPlain, for: track, ext: "txt")
            return .plain(ovhPlain)
        }

        return .notFound
    }

    private nonisolated static func saveLyricsText(_ content: String, for track: Track, ext: String) {
        let primaryURL = (ext == "lrc") ? track.lrcURL : track.txtLyricsURL
        do {
            try content.write(to: primaryURL, atomically: true, encoding: .utf8)
        } catch {
            try? content.write(to: cachedLyricsURL(for: track, ext: ext), atomically: true, encoding: .utf8)
        }
    }

    // MARK: - Embedded Metadata Lyrics

    private nonisolated static func extractEmbeddedLyrics(from url: URL) async -> String? {
        let asset = AVURLAsset(url: url)
        if let formats = try? await asset.load(.availableMetadataFormats) {
            for fmt in formats {
                guard let items = try? await asset.loadMetadata(for: fmt) else { continue }
                for item in items {
                    let keyStr = (item.key as? String)?.lowercased() ?? ""
                    if keyStr.contains("lyr") || keyStr == "uslt" || keyStr == "ult" {
                        if let val = try? await item.load(.stringValue),
                           !val.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            return val
                        }
                    }
                }
            }
        }

        if url.pathExtension.lowercased() == "flac",
           let flacLyrics = extractFlacVorbisLyrics(url: url) {
            return flacLyrics
        }
        return nil
    }

    private nonisolated static func extractFlacVorbisLyrics(url: URL) -> String? {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? handle.close() }
        guard let magic = try? handle.read(upToCount: 4),
              String(data: magic, encoding: .ascii) == "fLaC" else { return nil }

        while true {
            guard let hdr = try? handle.read(upToCount: 4), hdr.count == 4 else { break }
            let isLast = (hdr[0] & 0x80) != 0
            let blockType = hdr[0] & 0x7F
            let blockLen = (Int(hdr[1]) << 16) | (Int(hdr[2]) << 8) | Int(hdr[3])
            if blockLen <= 0 || blockLen > 2_000_000 { break }

            if blockType == 4 {
                guard let blockData = try? handle.read(upToCount: blockLen), blockData.count == blockLen else { break }
                if let text = String(data: blockData, encoding: .utf8) ?? String(data: blockData, encoding: .isoLatin1) {
                    for line in text.components(separatedBy: "\0") {
                        let upper = line.uppercased()
                        if upper.hasPrefix("LYRICS="), line.count > 7 {
                            let val = String(line.dropFirst(7)).trimmingCharacters(in: .whitespacesAndNewlines)
                            if !val.isEmpty { return val }
                        } else if upper.hasPrefix("UNSYNCEDLYRICS="), line.count > 15 {
                            let val = String(line.dropFirst(15)).trimmingCharacters(in: .whitespacesAndNewlines)
                            if !val.isEmpty { return val }
                        }
                    }
                }
                break
            } else {
                let pos = handle.offsetInFile
                try? handle.seek(toOffset: pos + UInt64(blockLen))
            }
            if isLast { break }
        }
        return nil
    }

    // MARK: - LRCLIB API

    private struct LRCLIBResponse: Decodable {
        let syncedLyrics: String?
        let plainLyrics: String?
    }

    private nonisolated static func isUnknownArtist(_ artist: String) -> Bool {
        let trimmed = artist.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty
            || trimmed == "Неизвестный исполнитель"
            || trimmed.caseInsensitiveCompare("Unknown Artist") == .orderedSame
            || trimmed.caseInsensitiveCompare("<unknown>") == .orderedSame
    }

    private nonisolated static func fetchFromLRCLIB(track: Track) async -> (synced: String?, plain: String?)? {
        let artistQuery = isUnknownArtist(track.artist) ? "" : track.artist
        var comps = URLComponents(string: "https://lrclib.net/api/get")
        comps?.queryItems = [
            URLQueryItem(name: "track_name", value: track.title),
            URLQueryItem(name: "artist_name", value: artistQuery),
            URLQueryItem(name: "duration", value: String(Int(track.duration.rounded())))
        ]

        if let url = comps?.url, let hit = await requestLRCLIB(url: url) {
            return hit
        }

        // Fallback to /api/search
        var searchComps = URLComponents(string: "https://lrclib.net/api/search")
        let q = artistQuery.isEmpty ? track.title : "\(artistQuery) \(track.title)"
        searchComps?.queryItems = [URLQueryItem(name: "q", value: q)]
        guard let searchURL = searchComps?.url else { return nil }

        var req = URLRequest(url: searchURL, timeoutInterval: 8.0)
        req.setValue("PulseDSP/1.0 (https://github.com/shelt33r/PulseDSP)", forHTTPHeaderField: "User-Agent")
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              let http = resp as? HTTPURLResponse, http.statusCode == 200,
              let list = try? JSONDecoder().decode([LRCLIBResponse].self, from: data) else {
            return nil
        }

        if let syncedFirst = list.first(where: { !($0.syncedLyrics ?? "").isEmpty }) {
            return (syncedFirst.syncedLyrics, syncedFirst.plainLyrics)
        }
        if let plainFirst = list.first(where: { !($0.plainLyrics ?? "").isEmpty }) {
            return (nil, plainFirst.plainLyrics)
        }
        return nil
    }

    private nonisolated static func requestLRCLIB(url: URL) async -> (synced: String?, plain: String?)? {
        var req = URLRequest(url: url, timeoutInterval: 8.0)
        req.setValue("PulseDSP/1.0 (https://github.com/shelt33r/PulseDSP)", forHTTPHeaderField: "User-Agent")
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              let http = resp as? HTTPURLResponse, http.statusCode == 200,
              let decoded = try? JSONDecoder().decode(LRCLIBResponse.self, from: data) else {
            return nil
        }
        if !(decoded.syncedLyrics ?? "").isEmpty || !(decoded.plainLyrics ?? "").isEmpty {
            return (decoded.syncedLyrics, decoded.plainLyrics)
        }
        return nil
    }

    // MARK: - Lyrics.ovh Public Fallback

    private struct LyricsOvhResponse: Decodable {
        let lyrics: String?
    }

    private nonisolated static func encodePathSegment(_ value: String) -> String? {
        var allowed = CharacterSet.urlPathAllowed
        allowed.remove(charactersIn: "/?#")
        return value.addingPercentEncoding(withAllowedCharacters: allowed)
    }

    private nonisolated static func fetchFromLyricsOvh(track: Track) async -> String? {
        guard !isUnknownArtist(track.artist) else { return nil }
        let cleanArtist = track.artist.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanTitle = track.title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanTitle.isEmpty,
              let encArtist = encodePathSegment(cleanArtist),
              let encTitle = encodePathSegment(cleanTitle),
              let url = URL(string: "https://api.lyrics.ovh/v1/\(encArtist)/\(encTitle)") else {
            return nil
        }

        var req = URLRequest(url: url, timeoutInterval: 8.0)
        req.setValue("PulseDSP/1.0 (https://github.com/shelt33r/PulseDSP)", forHTTPHeaderField: "User-Agent")
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              let http = resp as? HTTPURLResponse, http.statusCode == 200,
              let decoded = try? JSONDecoder().decode(LyricsOvhResponse.self, from: data),
              let raw = decoded.lyrics else {
            return nil
        }

        let normalized = raw
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return normalized.isEmpty ? nil : normalized
    }
}
