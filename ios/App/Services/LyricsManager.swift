import Foundation
import AVFoundation

@MainActor
final class LyricsManager: ObservableObject {
    @Published private(set) var state: LyricsState = .idle
    @Published private(set) var currentTrackID: String?
    @Published private(set) var lyricsOffsets: [String: Int] = [:]

    private var notFoundTrackIDs: Set<String> = []
    private var activeTask: Task<Void, Never>?
    private var isForeground: Bool = true
    private var deferredNetworkTrack: Track? = nil
    private let offsetsSaveQueue = DispatchQueue(label: "dev.shelt33r.PulseDSP.lyricsOffsets", qos: .utility)

    private nonisolated static var offsetsFileURL: URL {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let dir = appSupport.appendingPathComponent("PulseDSP", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("lyrics_offsets.json")
    }

    init() {
        loadOffsetsFromDisk()
    }

    func offsetMs(for trackId: String?) -> Int {
        guard let id = trackId else { return 0 }
        return lyricsOffsets[id] ?? 0
    }

    func adjustOffset(for trackId: String, deltaMs: Int) {
        let next = max(-30_000, min(30_000, (lyricsOffsets[trackId] ?? 0) + deltaMs))
        if next == 0 {
            lyricsOffsets.removeValue(forKey: trackId)
        } else {
            lyricsOffsets[trackId] = next
        }
        saveOffsetsToDisk()
    }

    func resetOffset(for trackId: String) {
        guard lyricsOffsets.removeValue(forKey: trackId) != nil else { return }
        saveOffsetsToDisk()
    }

    func replaceAllOffsets(_ map: [String: Int]) {
        lyricsOffsets = map.filter { $0.value != 0 }
        saveOffsetsToDisk()
    }

    private func loadOffsetsFromDisk() {
        let url = Self.offsetsFileURL
        guard let data = try? Data(contentsOf: url),
              let decoded = try? JSONDecoder().decode([String: Int].self, from: data) else {
            return
        }
        lyricsOffsets = decoded.filter { $0.value != 0 }
    }

    private func saveOffsetsToDisk() {
        let snapshot = lyricsOffsets
        let url = Self.offsetsFileURL
        offsetsSaveQueue.async {
            if let data = try? JSONEncoder().encode(snapshot) {
                try? data.write(to: url, options: .atomic)
            }
        }
    }

    private nonisolated static var isLrclibEnabled: Bool {
        UserDefaults.standard.bool(forKey: PulseSettingsKeys.lyricsOnlineLrclibEnabled)
    }

    private nonisolated static var isNeteaseEnabled: Bool {
        UserDefaults.standard.bool(forKey: PulseSettingsKeys.lyricsOnlineNeteaseEnabled)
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
        let neteaseOn = Self.isNeteaseEnabled
        let anyOnlineEnabled = lrclibOn || neteaseOn
        let allowNetwork = anyOnlineEnabled && (isForeground || forceNetworkRetry)
        let skipNetwork = !allowNetwork || (!forceNetworkRetry && notFoundTrackIDs.contains(track.id))
        if !skipNetwork {
            state = .loading
        }

        activeTask = Task {
            let resolved = await Self.resolveLyrics(
                for: track,
                skipNetwork: skipNetwork,
                useLrclib: lrclibOn,
                useNetease: neteaseOn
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

    private static func serializeLrcLines(_ lines: [LyricLine]) -> String {
        lines.map { line -> String in
            let prefix = (line.timeMs ?? -1) >= 0 ? line.formattedTimestamp : ""
            if let words = line.words, !words.isEmpty {
                let body = words.map { w -> String in
                    let mins = w.timeMs / 60_000
                    let secs = (w.timeMs % 60_000) / 1_000
                    let centis = (w.timeMs % 1_000) / 10
                    return String(format: "<%02d:%02d.%02d>%@", mins, secs, centis, w.text)
                }.joined()
                return "\(prefix)\(body)"
            }
            return "\(prefix)\(line.text)"
        }.joined(separator: "\n")
    }

    func saveCurrentLyricsToFile(for track: Track) -> Bool {
        switch state {
        case .synced(let lines):
            guard !lines.isEmpty else { return false }
            let serialized = Self.serializeLrcLines(lines)
            Self.saveLyricsText(serialized, for: track, ext: "lrc")
            return true
        case .plain(let text):
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { return false }
            Self.saveLyricsText(text, for: track, ext: "txt")
            return true
        default:
            return false
        }
    }

    func saveLrc(lines: [LyricLine], for track: Track) {
        let serialized = Self.serializeLrcLines(lines)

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

    func deleteLyrics(for track: Track) {
        let fm = FileManager.default
        let candidates = [
            track.lrcURL,
            track.txtLyricsURL,
            Self.cachedLyricsURL(for: track, ext: "lrc"),
            Self.cachedLyricsURL(for: track, ext: "txt")
        ]
        for url in candidates where fm.fileExists(atPath: url.path) {
            try? fm.removeItem(at: url)
        }
        resetOffset(for: track.id)
        notFoundTrackIDs.insert(track.id)
        if currentTrackID == track.id {
            state = .notFound
        }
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
                let rawText = cLine.text != nil ? String(cString: cLine.text) : ""
                let ms: Int? = cLine.time_ms >= 0 ? Int(cLine.time_ms) : nil
                if rawText.contains("<"), let enhanced = Self.parseEnhancedWords(from: rawText) {
                    result.append(LyricLine(timeMs: ms, text: enhanced.cleanText, words: enhanced.words))
                } else {
                    result.append(LyricLine(timeMs: ms, text: rawText))
                }
            }
        }
        return result
    }

    private nonisolated static let enhancedWordRegex = try? NSRegularExpression(
        pattern: #"<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>([^<]*)"#,
        options: []
    )

    private nonisolated static func parseEnhancedWords(from raw: String) -> (cleanText: String, words: [LyricWord])? {
        guard let regex = enhancedWordRegex else { return nil }
        let ns = raw as NSString
        let matches = regex.matches(in: raw, options: [], range: NSRange(location: 0, length: ns.length))
        guard !matches.isEmpty else { return nil }

        var words: [LyricWord] = []
        words.reserveCapacity(matches.count)
        var clean = ""

        // Preserve any text before the first <mm:ss.xx> tag
        let firstLoc = matches[0].range.location
        if firstLoc > 0 {
            let prefix = ns.substring(with: NSRange(location: 0, length: firstLoc))
            clean += prefix
        }

        for m in matches {
            guard m.numberOfRanges >= 5 else { continue }
            let mins = Int(ns.substring(with: m.range(at: 1))) ?? 0
            let secs = Int(ns.substring(with: m.range(at: 2))) ?? 0
            var fracMs = 0
            let fracRange = m.range(at: 3)
            if fracRange.location != NSNotFound {
                let fracStr = ns.substring(with: fracRange)
                let val = Int(fracStr) ?? 0
                if fracStr.count == 1 { fracMs = val * 100 }
                else if fracStr.count == 2 { fracMs = val * 10 }
                else { fracMs = val }
            }
            let wordTimeMs = mins * 60_000 + secs * 1_000 + fracMs
            let segment = ns.substring(with: m.range(at: 4))
            clean += segment
            if !segment.isEmpty {
                words.append(LyricWord(timeMs: wordTimeMs, text: segment))
            }
        }

        let trimmed = clean.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !words.isEmpty else { return nil }
        return (trimmed.isEmpty ? clean : trimmed, words)
    }

    // MARK: - Background Resolution (Local -> Embedded -> Optional LRCLIB -> Optional NetEase)

    private nonisolated static func resolveLyrics(
        for track: Track,
        skipNetwork: Bool,
        useLrclib: Bool,
        useNetease: Bool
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

        // Step 3: NetEase fallback (opt-in)
        if useNetease, let neteaseRaw = await fetchFromNetEase(track: track), !neteaseRaw.isEmpty {
            let parsed = parseLrcWithCoreDSP(neteaseRaw)
            if parsed.contains(where: { $0.timeMs != nil }) {
                saveLyricsText(neteaseRaw, for: track, ext: "lrc")
                return .synced(parsed)
            }
            saveLyricsText(neteaseRaw, for: track, ext: "txt")
            return .plain(neteaseRaw)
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
        let trackName: String?
        let name: String?
        let artistName: String?
        let duration: Double?
        let syncedLyrics: String?
        let plainLyrics: String?
    }

    private nonisolated static func isAcceptableLyricsScript(_ text: String, track: Track) -> Bool {
        let artistQuery = isUnknownArtist(track.artist) ? "" : track.artist
        if !containsCJK(track.title) && !containsCJK(artistQuery) && cjkLetterRatio(text) > 0.25 {
            return false
        }
        return true
    }

    private nonisolated static func matchesLRCLIBSearchCandidate(_ item: LRCLIBResponse, track: Track) -> Bool {
        let candTitle = item.trackName ?? item.name ?? ""
        guard titlesMatchStrictly(trackTitle: track.title, candidateTitle: candTitle) else {
            return false
        }
        if track.duration > 1.0, let dur = item.duration, dur > 0 {
            guard abs(dur - track.duration) <= 10.0 else {
                return false
            }
        }
        return true
    }

    private nonisolated static func isUnknownArtist(_ artist: String) -> Bool {
        let trimmed = artist.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty
            || trimmed == "Неизвестный исполнитель"
            || trimmed.caseInsensitiveCompare("Unknown Artist") == .orderedSame
            || trimmed.caseInsensitiveCompare("<unknown>") == .orderedSame
    }

    private nonisolated static func cleanedSearchTitle(_ raw: String) -> String {
        var s = raw
            .replacingOccurrences(of: "^\\d{1,3}[.\\s-]+", with: "", options: .regularExpression)
            .replacingOccurrences(of: "\\([^)]*(feat|ft\\.|prod|remix|slowed|reverb|speed|official)[^)]*\\)", with: "", options: [.regularExpression, .caseInsensitive])
            .replacingOccurrences(of: "\\[[^\\]]*\\]", with: "", options: .regularExpression)
            .replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if s.isEmpty { s = raw.trimmingCharacters(in: .whitespacesAndNewlines) }
        return s
    }

    private nonisolated static func fetchFromLRCLIB(track: Track) async -> (synced: String?, plain: String?)? {
        let artistQuery = isUnknownArtist(track.artist) ? "" : track.artist
        var comps = URLComponents(string: "https://lrclib.net/api/get")
        comps?.queryItems = [
            URLQueryItem(name: "track_name", value: track.title),
            URLQueryItem(name: "artist_name", value: artistQuery),
            URLQueryItem(name: "duration", value: String(Int(track.duration.rounded())))
        ]

        if let url = comps?.url, let hit = await requestLRCLIB(url: url, track: track) {
            return hit
        }

        // Fallback to /api/search
        let q = artistQuery.isEmpty ? track.title : "\(artistQuery) \(track.title)"
        if let hit = await searchLRCLIB(query: q, track: track) {
            return hit
        }

        let cleanTitle = cleanedSearchTitle(track.title)
        let cleanQuery = artistQuery.isEmpty ? cleanTitle : "\(artistQuery) \(cleanTitle)"
        if cleanQuery != q {
            return await searchLRCLIB(query: cleanQuery, track: track)
        }
        return nil
    }

    private nonisolated static func searchLRCLIB(query: String, track: Track) async -> (synced: String?, plain: String?)? {
        var searchComps = URLComponents(string: "https://lrclib.net/api/search")
        searchComps?.queryItems = [URLQueryItem(name: "q", value: query)]
        guard let searchURL = searchComps?.url else { return nil }

        var req = URLRequest(url: searchURL, timeoutInterval: 8.0)
        req.allowsConstrainedNetworkAccess = true
        req.setValue("PulseDSP/1.0 (https://github.com/shelt33r/PulseDSP)", forHTTPHeaderField: "User-Agent")
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              let http = resp as? HTTPURLResponse, http.statusCode == 200,
              let list = try? JSONDecoder().decode([LRCLIBResponse].self, from: data) else {
            return nil
        }

        let matching = list.filter { matchesLRCLIBSearchCandidate($0, track: track) }
        for item in matching {
            if let synced = item.syncedLyrics, !synced.isEmpty, isAcceptableLyricsScript(synced, track: track) {
                let validPlain = item.plainLyrics.flatMap { (!$0.isEmpty && isAcceptableLyricsScript($0, track: track)) ? $0 : nil }
                return (synced, validPlain)
            }
        }
        for item in matching {
            if let plain = item.plainLyrics, !plain.isEmpty, isAcceptableLyricsScript(plain, track: track) {
                return (nil, plain)
            }
        }
        return nil
    }

    private nonisolated static func requestLRCLIB(url: URL, track: Track) async -> (synced: String?, plain: String?)? {
        var req = URLRequest(url: url, timeoutInterval: 8.0)
        req.allowsConstrainedNetworkAccess = true
        req.setValue("PulseDSP/1.0 (https://github.com/shelt33r/PulseDSP)", forHTTPHeaderField: "User-Agent")
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              let http = resp as? HTTPURLResponse, http.statusCode == 200,
              let decoded = try? JSONDecoder().decode(LRCLIBResponse.self, from: data) else {
            return nil
        }
        let validSynced = decoded.syncedLyrics.flatMap { (!$0.isEmpty && isAcceptableLyricsScript($0, track: track)) ? $0 : nil }
        let validPlain = decoded.plainLyrics.flatMap { (!$0.isEmpty && isAcceptableLyricsScript($0, track: track)) ? $0 : nil }
        if validSynced != nil || validPlain != nil {
            return (validSynced, validPlain)
        }
        return nil
    }

    // MARK: - NetEase Cloud Music Public Fallback

    private struct NetEaseSearchResponse: Decodable {
        struct Result: Decodable {
            struct Song: Decodable {
                struct Artist: Decodable {
                    let name: String?
                }
                let id: Int64
                let name: String?
                let artists: [Artist]?
                let duration: Int64?
            }
            let songs: [Song]?
        }
        let result: Result?
    }

    private struct NetEaseLyricResponse: Decodable {
        struct LrcBlock: Decodable {
            let lyric: String?
        }
        let lrc: LrcBlock?
    }

    private nonisolated static func normalizeForLyricsMatch(_ raw: String) -> String {
        let lower = cleanedSearchTitle(raw).lowercased()
        let stripped = lower.unicodeScalars.map { scalar -> Character in
            if CharacterSet.alphanumerics.contains(scalar) {
                return Character(scalar)
            }
            return " "
        }
        return String(stripped)
            .split(whereSeparator: { $0.isWhitespace })
            .joined(separator: " ")
    }

    private nonisolated static func containsCJK(_ text: String) -> Bool {
        text.unicodeScalars.contains { scalar in
            let v = scalar.value
            return (0x4E00...0x9FFF).contains(v) || // CJK Unified Ideographs
                   (0x3400...0x4DBF).contains(v) || // CJK Extension A
                   (0x3040...0x30FF).contains(v) || // Hiragana & Katakana
                   (0xAC00...0xD7AF).contains(v)    // Hangul
        }
    }

    private nonisolated static func cjkLetterRatio(_ text: String) -> Double {
        var cjk = 0
        var letters = 0
        for scalar in text.unicodeScalars {
            let v = scalar.value
            let isCJK = (0x4E00...0x9FFF).contains(v) ||
                        (0x3400...0x4DBF).contains(v) ||
                        (0x3040...0x30FF).contains(v) ||
                        (0xAC00...0xD7AF).contains(v)
            if isCJK {
                cjk += 1
                letters += 1
            } else if CharacterSet.letters.contains(scalar) {
                letters += 1
            }
        }
        return letters > 0 ? Double(cjk) / Double(letters) : 0.0
    }

    private nonisolated static func titlesMatchStrictly(trackTitle: String, candidateTitle: String) -> Bool {
        let a = normalizeForLyricsMatch(trackTitle)
        let b = normalizeForLyricsMatch(candidateTitle)
        guard !a.isEmpty, !b.isEmpty else { return false }
        if a == b { return true }
        let shorter = a.count <= b.count ? a : b
        let longer = a.count <= b.count ? b : a
        if shorter.count >= 4 && longer.contains(shorter) {
            return true
        }
        let tokensA = Set(a.split(separator: " "))
        let tokensB = Set(b.split(separator: " "))
        let overlap = tokensA.intersection(tokensB).count
        let minCount = min(tokensA.count, tokensB.count)
        return minCount >= 2 && Double(overlap) / Double(minCount) >= 0.85
    }

    private nonisolated static func artistsMatchStrictly(trackArtist: String, candidateArtists: [String]) -> Bool {
        let trackTokens = trackArtist
            .replacingOccurrences(of: #"\s+(?:feat\.?|ft\.?|featuring)\s+"#, with: ",", options: [.regularExpression, .caseInsensitive])
            .components(separatedBy: CharacterSet(charactersIn: ",;/"))
            .map { normalizeForLyricsMatch($0) }
            .filter { !$0.isEmpty }
        guard !trackTokens.isEmpty else { return true }
        let candTokens = candidateArtists
            .map { normalizeForLyricsMatch($0) }
            .filter { !$0.isEmpty }
        guard !candTokens.isEmpty else { return false }

        for t in trackTokens {
            for c in candTokens {
                if t == c { return true }
                if t.count >= 3 && c.contains(t) { return true }
                if c.count >= 3 && t.contains(c) { return true }
            }
        }
        return false
    }

    private nonisolated static func fetchFromNetEase(track: Track) async -> String? {
        let artistQuery = isUnknownArtist(track.artist) ? "" : track.artist.trimmingCharacters(in: .whitespacesAndNewlines)
        let titleQuery = cleanedSearchTitle(track.title)
        let keyword = artistQuery.isEmpty ? titleQuery : "\(artistQuery) \(titleQuery)"
        guard !keyword.isEmpty else { return nil }

        var searchComps = URLComponents(string: "https://music.163.com/api/search/get")
        searchComps?.queryItems = [
            URLQueryItem(name: "s", value: keyword),
            URLQueryItem(name: "type", value: "1"),
            URLQueryItem(name: "limit", value: "8")
        ]
        guard let searchURL = searchComps?.url else { return nil }

        var searchReq = URLRequest(url: searchURL, timeoutInterval: 8.0)
        searchReq.allowsConstrainedNetworkAccess = true
        searchReq.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)", forHTTPHeaderField: "User-Agent")
        searchReq.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")

        guard let (searchData, searchResp) = try? await URLSession.shared.data(for: searchReq),
              let searchHttp = searchResp as? HTTPURLResponse, searchHttp.statusCode == 200,
              let decoded = try? JSONDecoder().decode(NetEaseSearchResponse.self, from: searchData),
              let songs = decoded.result?.songs, !songs.isEmpty else {
            return nil
        }

        let targetMs = Int64((track.duration * 1000.0).rounded())
        guard let chosen = songs.first(where: { song in
            guard let candTitle = song.name,
                  titlesMatchStrictly(trackTitle: track.title, candidateTitle: candTitle) else {
                return false
            }
            if !artistQuery.isEmpty {
                let candArtists = song.artists?.compactMap(\.name) ?? []
                guard artistsMatchStrictly(trackArtist: artistQuery, candidateArtists: candArtists) else {
                    return false
                }
            }
            if targetMs > 1000, let dur = song.duration, dur > 0 {
                guard abs(dur - targetMs) <= 4_000 else {
                    return false
                }
            }
            return true
        }) else {
            return nil
        }

        var lyrComps = URLComponents(string: "https://music.163.com/api/song/lyric")
        lyrComps?.queryItems = [
            URLQueryItem(name: "os", value: "pc"),
            URLQueryItem(name: "id", value: String(chosen.id)),
            URLQueryItem(name: "lv", value: "-1"),
            URLQueryItem(name: "kv", value: "-1"),
            URLQueryItem(name: "tv", value: "-1")
        ]
        guard let lyrURL = lyrComps?.url else { return nil }

        var lyrReq = URLRequest(url: lyrURL, timeoutInterval: 8.0)
        lyrReq.allowsConstrainedNetworkAccess = true
        lyrReq.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)", forHTTPHeaderField: "User-Agent")
        lyrReq.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")

        guard let (lyrData, lyrResp) = try? await URLSession.shared.data(for: lyrReq),
              let lyrHttp = lyrResp as? HTTPURLResponse, lyrHttp.statusCode == 200,
              let lyrDecoded = try? JSONDecoder().decode(NetEaseLyricResponse.self, from: lyrData),
              let raw = lyrDecoded.lrc?.lyric else {
            return nil
        }

        let normalized = raw
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if normalized.isEmpty || normalized.contains("纯音乐，请欣赏") {
            return nil
        }
        // Reject mostly-CJK lyrics when the track metadata itself has no CJK characters.
        if !containsCJK(track.title) && !containsCJK(artistQuery) && cjkLetterRatio(normalized) > 0.25 {
            return nil
        }
        return normalized
    }
}
