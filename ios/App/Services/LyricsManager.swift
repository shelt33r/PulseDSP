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

    func setForeground(_ foreground: Bool) {
        isForeground = foreground
        guard foreground,
              let pending = deferredNetworkTrack,
              pending.id == currentTrackID else { return }
        deferredNetworkTrack = nil
        loadLyrics(for: pending, forceNetworkRetry: false)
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
        let allowNetwork = isForeground || forceNetworkRetry
        let skipNetwork = !allowNetwork || (!forceNetworkRetry && notFoundTrackIDs.contains(track.id))

        activeTask = Task {
            let resolved = await Self.resolveLyrics(for: track, skipNetwork: skipNetwork)
            guard !Task.isCancelled, self.currentTrackID == track.id else { return }
            if case .notFound = resolved {
                if allowNetwork {
                    self.notFoundTrackIDs.insert(track.id)
                    self.deferredNetworkTrack = nil
                } else {
                    self.deferredNetworkTrack = track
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

    // MARK: - Background Resolution (Local -> Embedded -> LRCLIB -> Genius)

    private nonisolated static func resolveLyrics(for track: Track, skipNetwork: Bool) async -> LyricsState {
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

        // Step 2: LRCLIB
        if let lrclibResult = await fetchFromLRCLIB(track: track) {
            if let synced = lrclibResult.synced, !synced.isEmpty {
                saveLyricsText(synced, for: track, ext: "lrc")
                let parsed = parseLrcWithCoreDSP(synced)
                return parsed.contains(where: { $0.timeMs != nil }) ? .synced(parsed) : .plain(synced)
            } else if let plain = lrclibResult.plain, !plain.isEmpty {
                saveLyricsText(plain, for: track, ext: "txt")
                return .plain(plain)
            }
        }

        // Step 3: Genius fallback
        if let geniusPlain = await fetchFromGenius(track: track), !geniusPlain.isEmpty {
            saveLyricsText(geniusPlain, for: track, ext: "txt")
            return .plain(geniusPlain)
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

    private nonisolated static func fetchFromLRCLIB(track: Track) async -> (synced: String?, plain: String?)? {
        let artistQuery = track.artist == "Неизвестный исполнитель" ? "" : track.artist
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

    // MARK: - Genius Public Fallback

    private nonisolated static func fetchFromGenius(track: Track) async -> String? {
        let artist = track.artist == "Неизвестный исполнитель" ? "" : track.artist
        let query = artist.isEmpty ? track.title : "\(artist) \(track.title)"
        var comps = URLComponents(string: "https://genius.com/api/search/multi")
        comps?.queryItems = [URLQueryItem(name: "q", value: query)]
        guard let searchURL = comps?.url else { return nil }

        var req = URLRequest(url: searchURL, timeoutInterval: 8.0)
        req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X)", forHTTPHeaderField: "User-Agent")

        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              let http = resp as? HTTPURLResponse, http.statusCode == 200,
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let response = json["response"] as? [String: Any],
              let sections = response["sections"] as? [[String: Any]] else {
            return nil
        }

        var songURLString: String?
        for section in sections {
            if let hits = section["hits"] as? [[String: Any]] {
                for hit in hits {
                    if (hit["type"] as? String) == "song",
                       let result = hit["result"] as? [String: Any],
                       let urlStr = result["url"] as? String {
                        songURLString = urlStr
                        break
                    }
                }
            }
            if songURLString != nil { break }
        }

        guard let songURLStr = songURLString, let pageURL = URL(string: songURLStr) else {
            return nil
        }

        var pageReq = URLRequest(url: pageURL, timeoutInterval: 10.0)
        pageReq.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X)", forHTTPHeaderField: "User-Agent")
        guard let (htmlData, pageResp) = try? await URLSession.shared.data(for: pageReq),
              let pageHttp = pageResp as? HTTPURLResponse, pageHttp.statusCode == 200,
              let html = String(data: htmlData, encoding: .utf8) else {
            return nil
        }

        return extractLyricsFromGeniusHTML(html)
    }

    private nonisolated static func extractLyricsFromGeniusHTML(_ html: String) -> String? {
        let marker = "data-lyrics-container=\"true\""
        var chunks: [String] = []
        var searchStart = html.startIndex

        while let markerRange = html.range(of: marker, range: searchStart..<html.endIndex),
              let openTagEnd = html.range(of: ">", range: markerRange.upperBound..<html.endIndex) {
            var depth = 1
            var cursor = openTagEnd.upperBound
            var endIdx = html.endIndex

            while cursor < html.endIndex && depth > 0 {
                if let nextOpen = html.range(of: "<div", range: cursor..<html.endIndex),
                   let nextClose = html.range(of: "</div>", range: cursor..<html.endIndex) {
                    if nextOpen.lowerBound < nextClose.lowerBound {
                        depth += 1
                        cursor = nextOpen.upperBound
                    } else {
                        depth -= 1
                        endIdx = nextClose.lowerBound
                        cursor = nextClose.upperBound
                    }
                } else if let nextClose = html.range(of: "</div>", range: cursor..<html.endIndex) {
                    depth -= 1
                    endIdx = nextClose.lowerBound
                    cursor = nextClose.upperBound
                } else {
                    break
                }
            }

            let rawChunk = String(html[openTagEnd.upperBound..<endIdx])
            let cleaned = rawChunk
                .replacingOccurrences(of: "<br\\s*/?>", with: "\n", options: .regularExpression)
                .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
                .replacingOccurrences(of: "&amp;", with: "&")
                .replacingOccurrences(of: "&quot;", with: "\"")
                .replacingOccurrences(of: "&#x27;", with: "'")
                .replacingOccurrences(of: "&#39;", with: "'")
                .replacingOccurrences(of: "&lt;", with: "<")
                .replacingOccurrences(of: "&gt;", with: ">")
            chunks.append(cleaned.trimmingCharacters(in: .whitespacesAndNewlines))
            searchStart = cursor
        }

        let joined = chunks.joined(separator: "\n\n").trimmingCharacters(in: .whitespacesAndNewlines)
        return joined.isEmpty ? nil : joined
    }
}
