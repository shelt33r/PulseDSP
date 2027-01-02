import Foundation
import AVFoundation
import ImageIO
import UIKit

struct ArtistMix: Identifiable, Hashable, Sendable {
    var id: String { artist }
    let artist: String
    let tracks: [Track]
    let totalPlays: Int
    let avatarTrack: Track?
}

struct FolderGroup: Identifiable, Hashable, Sendable {
    let id: String
    let displayName: String
    let tracks: [Track]
    let isImportedBucket: Bool
}

struct AlbumGroup: Identifiable, Hashable, Sendable {
    let id: String              // Normalized lowercase album key
    let title: String           // Preserved readable original album title
    let artistDisplay: String?  // Single shared artist name, nil if multiple artists (show Various Artists) or none
    let tracks: [Track]         // Sorted by discNumber -> trackNumber (0 last) -> title -> fileName (natural)
    let coverTrack: Track?      // First track with artworkFileName, else first track
}

struct LibraryScanProgress: Equatable, Sendable {
    let processedCount: Int
    let totalCount: Int
    let currentFileName: String
}

@MainActor
final class LibraryManager: ObservableObject {
    @Published private(set) var tracks: [Track] = [] {
        didSet {
            tracksRevision &+= 1
            rebuildDerivedCollections()
        }
    }
    @Published private(set) var isScanning: Bool = false
    @Published private(set) var isImporting: Bool = false
    @Published private(set) var scanProgress: LibraryScanProgress? = nil
    @Published private(set) var importProgress: LibraryScanProgress? = nil
    @Published private(set) var importBannerMessage: String? = nil
    private var importBannerTask: Task<Void, Never>?
    @Published var sortOrder: TrackSortOrder = .trackNumber {
        didSet {
            UserDefaults.standard.set(sortOrder.rawValue, forKey: Self.sortOrderKey)
            tracks = Self.sorted(tracks, by: sortOrder)
        }
    }
    @Published private(set) var favoriteIDs: Set<String> = [] {
        didSet { rebuildFavoriteCollection() }
    }
    @Published private(set) var playCounts: [String: Int] = [:] {
        didSet { rebuildPlayDerivedCollections() }
    }

    private static let sortOrderKey = "PulseDSP.SortOrder.v1"
    private static let bookmarkedFoldersKey = "PulseDSP.BookmarkedFolders.v1"
    private let supportedExtensions: Set<String> = ["mp3", "flac", "m4a", "aac", "wav", "aiff", "aif", "alac", "ogg", "opus"]
    private let artworkMemCache = NSCache<NSString, UIImage>()
    private let thumbnailMemCache = NSCache<NSString, UIImage>()
    private var pendingRescan: Bool = false
    private var isCheckingChanges: Bool = false
    private var lastRescanCheckAt: TimeInterval = 0
    private var tracksRevision: Int = 0
    private var cachedFavoriteTracks: [Track] = []
    private var cachedRecentlyAddedTracks: [Track] = []
    private var cachedDailyMixTracks: [Track] = []
    private var cachedTopArtists: [ArtistMix] = []
    private var cachedTopArtistMix: ArtistMix? = nil
    @Published private(set) var cachedFreshMixTracks: [Track] = []
    @Published private(set) var cachedForgottenMixTracks: [Track] = []
    @Published private(set) var cachedQuickStartTracks: [Track] = []
    private var hasGeneratedSessionMixes: Bool = false
    private var cachedTotalPlayCount: Int = 0
    private var cachedFolderGroups: (revision: Int, isEnglish: Bool, groups: [FolderGroup])? = nil
    private var cachedAlbumGroups: (revision: Int, groups: [AlbumGroup], byKey: [String: AlbumGroup])? = nil
    let playlistManager = PlaylistManager()

    /// App's own `Documents/` directory (shown in iOS Files app as "На iPhone → PulseDSP").
    nonisolated static var documentsURL: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSHomeDirectory()).appendingPathComponent("Documents", isDirectory: true)
    }

    nonisolated static var importsDirectoryURL: URL {
        documentsURL.appendingPathComponent("Imports", isDirectory: true)
    }

    /// Ensures `Documents/` exists and is non-empty (creates an empty `.keep` file if needed)
    /// so iOS immediately shows the `PulseDSP` folder under "На iPhone" in the Files app.
    nonisolated static func ensureDocumentsFolderVisible() {
        let fm = FileManager.default
        let docs = documentsURL
        try? fm.createDirectory(at: docs, withIntermediateDirectories: true)
        let contents = (try? fm.contentsOfDirectory(atPath: docs.path)) ?? []
        if contents.isEmpty {
            let keepURL = docs.appendingPathComponent(".keep")
            fm.createFile(atPath: keepURL.path, contents: Data())
        }
    }

    private var cacheDir: URL {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        return caches.appendingPathComponent("PulseDSP", isDirectory: true)
    }

    private var indexURL: URL { cacheDir.appendingPathComponent("library_index.json") }
    private var favoritesURL: URL { cacheDir.appendingPathComponent("favorites.json") }
    private var playStatsURL: URL { cacheDir.appendingPathComponent("play_stats.json") }
    private var artworkDir: URL { cacheDir.appendingPathComponent("artwork", isDirectory: true) }
    var artworkDirectoryURL: URL { artworkDir }

    init() {
        artworkMemCache.countLimit = 80
        artworkMemCache.totalCostLimit = 48 * 1024 * 1024
        thumbnailMemCache.countLimit = 160
        thumbnailMemCache.totalCostLimit = 48 * 1024 * 1024
        if let rawSort = UserDefaults.standard.string(forKey: Self.sortOrderKey),
           let saved = TrackSortOrder(rawValue: rawSort) {
            self.sortOrder = saved
        }
        ensureDirectories()
        loadPersistedState()
    }

    private func ensureDirectories() {
        let fm = FileManager.default
        Self.ensureDocumentsFolderVisible()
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

    func upsertImportedTracks(_ imported: [Track]) {
        guard !imported.isEmpty else { return }
        ensureDirectories()
        var byId = Dictionary(tracks.map { ($0.id, $0) }, uniquingKeysWith: { _, latest in latest })
        for track in imported {
            byId[track.id] = track
        }
        let merged = Self.sorted(Array(byId.values), by: sortOrder)
        tracks = merged

        let idxURL = indexURL
        Task.detached(priority: .utility) {
            if let data = try? JSONEncoder().encode(merged) {
                try? data.write(to: idxURL, options: .atomic)
            }
        }
    }

    func rescanIfNeeded() {
        let now = ProcessInfo.processInfo.systemUptime
        guard !isScanning && !isCheckingChanges, (lastRescanCheckAt == 0 || now - lastRescanCheckAt >= 30.0) else { return }
        lastRescanCheckAt = now
        isCheckingChanges = true
        let docsURL = Self.documentsURL
        let exts = supportedExtensions
        let knownCount = tracks.count
        let knownTotalSize = tracks.reduce(Int64(0)) { $0 + $1.fileSize }
        let knownMaxMod = tracks.map(\.modifiedDate).max() ?? Date.distantPast

        Task.detached(priority: .utility) {
            let fm = FileManager.default
            var fsCount = 0
            var fsTotalSize: Int64 = 0
            var fsMaxMod = Date.distantPast

            if let enumerator = fm.enumerator(
                at: docsURL,
                includingPropertiesForKeys: [.isRegularFileKey, .contentModificationDateKey, .fileSizeKey],
                options: [.skipsHiddenFiles]
            ) {
                while let obj = enumerator.nextObject() as? URL {
                    let ext = obj.pathExtension.lowercased()
                    guard exts.contains(ext) else { continue }
                    guard let res = try? obj.resourceValues(forKeys: [.isRegularFileKey, .contentModificationDateKey, .fileSizeKey]),
                          res.isRegularFile == true else { continue }
                    fsCount += 1
                    fsTotalSize += Int64(res.fileSize ?? 0)
                    if let mod = res.contentModificationDate, mod > fsMaxMod {
                        fsMaxMod = mod
                    }
                }
            }

            let needsRescan = (fsCount != knownCount) ||
                              (fsTotalSize != knownTotalSize) ||
                              (fsCount > 0 && abs(fsMaxMod.timeIntervalSince(knownMaxMod)) >= 1.0)

            await MainActor.run {
                self.isCheckingChanges = false
                if needsRescan {
                    self.rescan()
                }
            }
        }
    }

    func rescan() {
        if isScanning {
            pendingRescan = true
            return
        }
        isScanning = true
        pendingRescan = false
        ensureDirectories()

        let existingById = Dictionary(uniqueKeysWithValues: tracks.map { ($0.id, $0) })
        let currentSort = sortOrder
        let exts = supportedExtensions
        let artDir = artworkDir
        let idxURL = indexURL
        let docsURL = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]

        Task.detached(priority: .utility) {
            let fm = FileManager.default
            struct CandidateFile {
                let url: URL
                let relPath: String
                let modDate: Date
                let addDate: Date
                let fileSize: Int64
            }

            var candidates: [CandidateFile] = []
            var seenIds = Set<String>()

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
                    let relPath = fullPath.hasPrefix(docsPath + "/")
                        ? String(fullPath.dropFirst(docsPath.count + 1))
                        : obj.lastPathComponent
                    guard !seenIds.contains(relPath) else { continue }
                    seenIds.insert(relPath)

                    let modDate = res.contentModificationDate ?? Date.distantPast
                    let addDate = res.creationDate ?? modDate
                    let fileSize = Int64(res.fileSize ?? 0)
                    candidates.append(CandidateFile(
                        url: obj,
                        relPath: relPath,
                        modDate: modDate,
                        addDate: addDate,
                        fileSize: fileSize
                    ))
                }
            }

            let total = candidates.count
            var discovered: [Track] = []
            discovered.reserveCapacity(total)
            var newlyParsedSinceFlush = 0

            for (idx, item) in candidates.enumerated() {
                if let cached = existingById[item.relPath],
                   abs(cached.modifiedDate.timeIntervalSince(item.modDate)) < 1.0,
                   cached.fileSize == item.fileSize {
                    discovered.append(cached)
                } else {
                    let parsed = await Self.extractTrackMetadata(
                        url: item.url,
                        trackId: item.relPath,
                        relativePath: item.relPath,
                        fileSize: item.fileSize,
                        dateAdded: item.addDate,
                        modifiedDate: item.modDate,
                        artworkDir: artDir
                    )
                    discovered.append(parsed)
                    newlyParsedSinceFlush += 1
                }

                let processed = idx + 1
                if idx == 0 || processed % 5 == 0 || processed == total {
                    let name = item.url.lastPathComponent
                    await MainActor.run {
                        self.scanProgress = LibraryScanProgress(
                            processedCount: processed,
                            totalCount: total,
                            currentFileName: name
                        )
                    }
                }

                if newlyParsedSinceFlush >= 60 {
                    newlyParsedSinceFlush = 0
                    let snapshot = Self.sorted(discovered, by: currentSort)
                    await MainActor.run {
                        self.tracks = snapshot
                    }
                }
            }

            let sorted = Self.sorted(discovered, by: currentSort)
            if let data = try? JSONEncoder().encode(sorted) {
                try? data.write(to: idxURL, options: .atomic)
            }

            await MainActor.run {
                self.tracks = sorted
                self.isScanning = false
                self.scanProgress = nil
                if self.pendingRescan {
                    self.pendingRescan = false
                    self.rescan()
                }
            }
        }
    }

    // MARK: - Security-Scoped Folder Bookmarks

    private func loadBookmarkedFoldersData() -> [Data] {
        UserDefaults.standard.array(forKey: Self.bookmarkedFoldersKey) as? [Data] ?? []
    }

    private func saveBookmarkedFoldersData(_ bookmarks: [Data]) {
        UserDefaults.standard.set(bookmarks, forKey: Self.bookmarkedFoldersKey)
    }

    func addBookmarkedFolder(_ folderURL: URL) {
        ensureDirectories()
        let hasAccess = folderURL.startAccessingSecurityScopedResource()
        defer {
            if hasAccess {
                folderURL.stopAccessingSecurityScopedResource()
            }
        }

        // On iOS, security-scoped bookmark data is included automatically with options: [].
        if let bookmark = try? folderURL.bookmarkData(
            options: [],
            includingResourceValuesForKeys: nil,
            relativeTo: nil
        ) {
            var existing = loadBookmarkedFoldersData()
            let targetPath = folderURL.standardizedFileURL.path
            var alreadySaved = false
            for (idx, data) in existing.enumerated() {
                var isStale = false
                if let resolved = try? URL(
                    resolvingBookmarkData: data,
                    options: [],
                    relativeTo: nil,
                    bookmarkDataIsStale: &isStale
                ) {
                    if resolved.standardizedFileURL.path == targetPath {
                        alreadySaved = true
                        if isStale {
                            existing[idx] = bookmark
                        }
                        break
                    }
                }
            }
            if !alreadySaved {
                existing.append(bookmark)
            }
            saveBookmarkedFoldersData(existing)
        }

        importFolder(from: folderURL)
    }

    /// Re-scans all previously bookmarked folders using iOS security-scoped bookmarks.
    func refreshBookmarkedFolders() {
        let bookmarks = loadBookmarkedFoldersData()
        guard !bookmarks.isEmpty else { return }

        let targetRoot = Self.documentsURL
        let audioExts = supportedExtensions
        let includeLyrics = UserDefaults.standard.bool(forKey: PulseSettingsKeys.importExternalLrcEnabled)
        let importableExts = includeLyrics ? audioExts.union(["lrc", "txt"]) : audioExts

        Task.detached(priority: .utility) {
            var updatedBookmarks = bookmarks
            var bookmarksChanged = false
            var totalCopiedAudio = 0

            for (idx, data) in bookmarks.enumerated() {
                var isStale = false
                guard let url = try? URL(
                    resolvingBookmarkData: data,
                    options: [],
                    relativeTo: nil,
                    bookmarkDataIsStale: &isStale
                ) else {
                    continue
                }

                let hasAccess = url.startAccessingSecurityScopedResource()
                defer {
                    if hasAccess {
                        url.stopAccessingSecurityScopedResource()
                    }
                }

                if isStale, let refreshed = try? url.bookmarkData(
                    options: [],
                    includingResourceValuesForKeys: nil,
                    relativeTo: nil
                ) {
                    updatedBookmarks[idx] = refreshed
                    bookmarksChanged = true
                }

                let result = Self.copyDirectoryContents(
                    from: url,
                    into: targetRoot,
                    allowedExtensions: importableExts,
                    audioExtensions: audioExts
                )
                totalCopiedAudio += result.copiedAudio
            }

            let finalBookmarks = updatedBookmarks
            let shouldSave = bookmarksChanged
            let copiedCount = totalCopiedAudio

            await MainActor.run {
                if shouldSave {
                    self.saveBookmarkedFoldersData(finalBookmarks)
                }
                if copiedCount > 0 {
                    self.rescan()
                }
            }
        }
    }

    private func showImportBanner(_ message: String) {
        importBannerTask?.cancel()
        importBannerMessage = message
        importBannerTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 3_500_000_000)
            guard !Task.isCancelled, let self else { return }
            self.importBannerMessage = nil
        }
    }

    func importFile(from url: URL) {
        importFiles(from: [url])
    }

    func importFiles(from urls: [URL]) {
        guard !urls.isEmpty else { return }
        ensureDirectories()

        let targetRoot = Self.documentsURL
        let audioExts = supportedExtensions
        let includeLyrics = UserDefaults.standard.bool(forKey: PulseSettingsKeys.importExternalLrcEnabled)
        let importableExts = includeLyrics ? audioExts.union(["lrc", "txt"]) : audioExts

        // Reject network URLs.
        let localURLs = urls.filter { url in
            if let scheme = url.scheme?.lowercased(), ["http", "https", "ftp", "sftp"].contains(scheme) {
                return false
            }
            return true
        }
        guard !localURLs.isEmpty else { return }

        let fm = FileManager.default
        let tmpPath = fm.temporaryDirectory.standardizedFileURL.resolvingSymlinksInPath().path
        let tmpPrefix = tmpPath.hasSuffix("/") ? tmpPath : tmpPath + "/"

        var movedAudioCount = 0
        var movedLyricsCount = 0
        var remainingItems: [(url: URL, accessed: Bool)] = []

        // Fast path: UIDocumentPickerViewController(asCopy: true) places files in the app's
        // tmp/<bundle>-Inbox/ directory and iOS may purge them once didPickDocumentsAt returns.
        // Move them into Documents/ synchronously via O(1) APFS rename before returning.
        for srcURL in localURLs {
            let srcResolved = srcURL.standardizedFileURL.resolvingSymlinksInPath()
            let isTempCopy = srcResolved.path.hasPrefix(tmpPrefix) || srcResolved.path.contains("-Inbox/")
            let isDir = (try? srcURL.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) ?? false

            if isTempCopy && !isDir {
                let ext = srcURL.pathExtension.lowercased()
                guard importableExts.contains(ext) else {
                    try? fm.removeItem(at: srcURL)
                    continue
                }

                let destURL = targetRoot.appendingPathComponent(srcURL.lastPathComponent)
                let destResolved = destURL.standardizedFileURL.resolvingSymlinksInPath()
                if srcResolved.path == destResolved.path {
                    if audioExts.contains(ext) { movedAudioCount += 1 } else { movedLyricsCount += 1 }
                    continue
                }

                do {
                    if fm.fileExists(atPath: destURL.path) {
                        try fm.removeItem(at: destURL)
                    }
                    try fm.moveItem(at: srcURL, to: destURL)
                    if audioExts.contains(ext) {
                        movedAudioCount += 1
                    } else {
                        movedLyricsCount += 1
                    }
                    continue
                } catch {
                    // Fall back to background coordinatedCopy below.
                }
            }

            // For non-temp URLs (external security-scoped files/folders), acquire access
            // synchronously while the picker callback is still active.
            let accessed = srcURL.startAccessingSecurityScopedResource()
            remainingItems.append((url: srcURL, accessed: accessed))
        }

        let isEnglish = UserDefaults.standard.string(forKey: PulseSettingsKeys.language) == AppLanguage.en.rawValue

        if remainingItems.isEmpty {
            if movedAudioCount > 0 {
                self.rescan()
                showImportBanner(isEnglish ? "Added tracks: \(movedAudioCount)" : "Добавлено треков: \(movedAudioCount)")
            } else if movedLyricsCount > 0 {
                showImportBanner(isEnglish ? "Added lyrics files: \(movedLyricsCount)" : "Добавлено текстов: \(movedLyricsCount)")
            }
            return
        }

        isImporting = true
        importProgress = LibraryScanProgress(
            processedCount: 0,
            totalCount: remainingItems.count,
            currentFileName: ""
        )

        let baseAudioCount = movedAudioCount
        let baseLyricsCount = movedLyricsCount
        let itemsToCopy = remainingItems
        Task.detached(priority: .userInitiated) {
            var copiedAudioCount = baseAudioCount
            var copiedLyricsCount = baseLyricsCount
            let total = itemsToCopy.count
            var released = Array(repeating: false, count: total)
            defer {
                for (i, item) in itemsToCopy.enumerated() where item.accessed && !released[i] {
                    item.url.stopAccessingSecurityScopedResource()
                }
            }

            for (idx, item) in itemsToCopy.enumerated() {
                autoreleasepool {
                    let srcURL = item.url
                    defer {
                        if item.accessed && !released[idx] {
                            srcURL.stopAccessingSecurityScopedResource()
                            released[idx] = true
                        }
                    }

                    let isDir = (try? srcURL.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) ?? false
                    if isDir {
                        let res = Self.copyDirectoryContents(from: srcURL, into: targetRoot, allowedExtensions: importableExts, audioExtensions: audioExts)
                        copiedAudioCount += res.copiedAudio
                        copiedLyricsCount += res.copiedLyrics
                    } else {
                        let ext = srcURL.pathExtension.lowercased()
                        if importableExts.contains(ext) {
                            let destURL = targetRoot.appendingPathComponent(srcURL.lastPathComponent)
                            if Self.coordinatedCopy(from: srcURL, to: destURL) {
                                if audioExts.contains(ext) {
                                    copiedAudioCount += 1
                                } else {
                                    copiedLyricsCount += 1
                                }
                            }
                        }
                    }
                }

                let processed = idx + 1
                if idx == 0 || processed % 5 == 0 || processed == total {
                    let name = item.url.lastPathComponent
                    await MainActor.run {
                        self.importProgress = LibraryScanProgress(
                            processedCount: processed,
                            totalCount: total,
                            currentFileName: name
                        )
                    }
                }
            }

            let finalAudio = copiedAudioCount
            let finalLyrics = copiedLyricsCount
            await MainActor.run {
                self.isImporting = false
                self.importProgress = nil
                if finalAudio > 0 {
                    self.rescan()
                    self.showImportBanner(isEnglish ? "Added tracks: \(finalAudio)" : "Добавлено треков: \(finalAudio)")
                } else if finalLyrics > 0 {
                    self.showImportBanner(isEnglish ? "Added lyrics files: \(finalLyrics)" : "Добавлено текстов: \(finalLyrics)")
                }
            }
        }
    }

    func importFolder(from folderURL: URL) {
        ensureDirectories()
        isImporting = true
        importProgress = LibraryScanProgress(
            processedCount: 0,
            totalCount: 0,
            currentFileName: folderURL.lastPathComponent
        )

        let targetRoot = Self.documentsURL
        let audioExts = supportedExtensions
        let includeLyrics = UserDefaults.standard.bool(forKey: PulseSettingsKeys.importExternalLrcEnabled)
        let importableExts = includeLyrics ? audioExts.union(["lrc", "txt"]) : audioExts
        let isEnglish = UserDefaults.standard.string(forKey: PulseSettingsKeys.language) == AppLanguage.en.rawValue
        // Acquire security-scoped access synchronously while the picker callback is still active.
        let accessed = folderURL.startAccessingSecurityScopedResource()

        Task.detached(priority: .userInitiated) {
            defer {
                if accessed {
                    folderURL.stopAccessingSecurityScopedResource()
                }
            }

            let result = Self.copyDirectoryContents(
                from: folderURL,
                into: targetRoot,
                allowedExtensions: importableExts,
                audioExtensions: audioExts
            )

            await MainActor.run {
                self.isImporting = false
                self.importProgress = nil
                if result.copiedAudio > 0 {
                    self.rescan()
                    self.showImportBanner(isEnglish ? "Imported from folder: \(result.copiedAudio)" : "Добавлено из папки: \(result.copiedAudio)")
                } else if result.copiedLyrics > 0 {
                    self.showImportBanner(isEnglish ? "Imported lyrics: \(result.copiedLyrics)" : "Добавлено текстов: \(result.copiedLyrics)")
                } else if !accessed || result.permissionDenied {
                    self.showImportBanner(
                        isEnglish
                            ? "iOS denied folder access — copy it via Files → PulseDSP"
                            : "iOS не дала доступ к папке — скопируйте её в «Файлы → PulseDSP»"
                    )
                } else {
                    self.showImportBanner(
                        isEnglish
                            ? "No supported audio files found in folder"
                            : "В папке не найдено аудиофайлов"
                    )
                }
            }
        }
    }

    private nonisolated static func copyDirectoryContents(
        from srcFolder: URL,
        into targetRoot: URL,
        allowedExtensions: Set<String>,
        audioExtensions: Set<String>
    ) -> (copiedAudio: Int, copiedLyrics: Int, permissionDenied: Bool) {
        let fm = FileManager.default
        let folderName = srcFolder.lastPathComponent.isEmpty ? "Imported" : srcFolder.lastPathComponent
        let destBase = targetRoot.appendingPathComponent(folderName, isDirectory: true)

        var copiedAudio = 0
        var copiedLyrics = 0
        var permissionDenied = false

        func performWalk(on rootFolder: URL) {
            let resolvedSource = rootFolder.standardizedFileURL.resolvingSymlinksInPath()
            let resolvedDest = destBase.standardizedFileURL.resolvingSymlinksInPath()
            if resolvedSource.path == resolvedDest.path {
                // Folder is already inside Documents/
                if let items = try? fm.contentsOfDirectory(at: rootFolder, includingPropertiesForKeys: nil, options: [.skipsHiddenFiles]) {
                    for item in items where audioExtensions.contains(item.pathExtension.lowercased()) {
                        copiedAudio += 1
                    }
                }
                return
            }

            let srcBasePath = resolvedSource.path.hasSuffix("/") ? resolvedSource.path : resolvedSource.path + "/"

            func copyOneFile(_ obj: URL) {
                autoreleasepool {
                    let isDir = (try? obj.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) ?? false
                    guard !isDir else { return }

                    let ext = obj.pathExtension.lowercased()
                    guard allowedExtensions.contains(ext) else { return }

                    let fileResolved = obj.standardizedFileURL.resolvingSymlinksInPath()
                    let relPath = fileResolved.path.hasPrefix(srcBasePath)
                        ? String(fileResolved.path.dropFirst(srcBasePath.count))
                        : obj.lastPathComponent
                    let destURL = destBase.appendingPathComponent(relPath)

                    let parent = destURL.deletingLastPathComponent()
                    try? fm.createDirectory(at: parent, withIntermediateDirectories: true)

                    var copied = false
                    do {
                        if fm.fileExists(atPath: destURL.path) {
                            try fm.removeItem(at: destURL)
                        }
                        try fm.copyItem(at: obj, to: destURL)
                        copied = true
                    } catch let err as NSError {
                        if err.domain == NSCocoaErrorDomain && (err.code == 257 || err.code == 513) {
                            permissionDenied = true
                        }
                    }

                    if !copied {
                        // Fallback: stream/read bytes directly when copyItem across FileProvider fails.
                        if let data = try? Data(contentsOf: obj, options: .mappedIfSafe) {
                            if (try? data.write(to: destURL, options: .atomic)) != nil {
                                copied = true
                            }
                        }
                    }

                    if copied {
                        if audioExtensions.contains(ext) {
                            copiedAudio += 1
                        } else {
                            copiedLyrics += 1
                        }
                    }
                }
            }

            // Recursive FileManager.enumerator walk skipping hidden and unsupported files.
            if let enumerator = fm.enumerator(
                at: rootFolder,
                includingPropertiesForKeys: [.isRegularFileKey],
                options: [.skipsHiddenFiles]
            ) {
                while let obj = enumerator.nextObject() as? URL {
                    do {
                        let res = try obj.resourceValues(forKeys: [.isRegularFileKey])
                        guard res.isRegularFile == true else { continue }
                        let ext = obj.pathExtension.lowercased()
                        guard allowedExtensions.contains(ext) else { continue }
                        copyOneFile(obj)
                    } catch {
                        continue
                    }
                }
            }
        }

        // Coordinate reading the folder first so iOS FileProvider materializes its entries.
        var coordError: NSError?
        var ranCoordinated = false
        let coordinator = NSFileCoordinator(filePresenter: nil)
        coordinator.coordinate(readingItemAt: srcFolder, options: .withoutChanges, error: &coordError) { coordinatedFolder in
            ranCoordinated = true
            performWalk(on: coordinatedFolder)
        }

        if let err = coordError, err.domain == NSCocoaErrorDomain && (err.code == 257 || err.code == 513) {
            permissionDenied = true
        }

        if !ranCoordinated || (copiedAudio == 0 && copiedLyrics == 0) {
            performWalk(on: srcFolder)
        }

        return (copiedAudio, copiedLyrics, permissionDenied)
    }

    private nonisolated static func coordinatedCopy(from srcURL: URL, to destURL: URL) -> Bool {
        let fm = FileManager.default
        guard srcURL.standardizedFileURL != destURL.standardizedFileURL else { return true }

        let parent = destURL.deletingLastPathComponent()
        try? fm.createDirectory(at: parent, withIntermediateDirectories: true)

        var coordinatorError: NSError?
        var copied = false
        let coordinator = NSFileCoordinator(filePresenter: nil)
        coordinator.coordinate(readingItemAt: srcURL, options: .withoutChanges, error: &coordinatorError) { readableURL in
            do {
                if fm.fileExists(atPath: destURL.path) {
                    try fm.removeItem(at: destURL)
                }
                try fm.copyItem(at: readableURL, to: destURL)
                copied = true
            } catch {
                copied = false
            }
        }

        if !copied {
            do {
                if fm.fileExists(atPath: destURL.path) {
                    try fm.removeItem(at: destURL)
                }
                try fm.copyItem(at: srcURL, to: destURL)
                copied = true
            } catch {
                copied = false
            }
        }
        return copied
    }

    func openInFilesApp() {
        Self.ensureDocumentsFolderVisible()
        let docsURL = Self.documentsURL
        var components = URLComponents(url: docsURL, resolvingAgainstBaseURL: false)
        components?.scheme = "shareddocuments"
        guard let sharedURL = components?.url else { return }
        UIApplication.shared.open(sharedURL, options: [:], completionHandler: nil)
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

    func cachedArtwork(for track: Track?) -> UIImage? {
        guard let name = track?.artworkFileName else { return nil }
        return artworkMemCache.object(forKey: name as NSString)
    }

    func cachedThumbnail(for track: Track?, maxPixelSize: Int = 160) -> UIImage? {
        guard let name = track?.artworkFileName else { return nil }
        let bucket = Self.thumbnailBucket(for: maxPixelSize)
        let key = "\(name)_\(bucket)" as NSString
        return thumbnailMemCache.object(forKey: key)
    }

    private static func thumbnailBucket(for maxPixelSize: Int) -> Int {
        if maxPixelSize <= 160 { return 160 }
        if maxPixelSize <= 256 { return 256 }
        return 384
    }

    func loadArtworkAsync(for track: Track?) async -> UIImage? {
        guard let name = track?.artworkFileName else { return nil }
        let key = name as NSString
        if let cached = artworkMemCache.object(forKey: key) {
            return cached
        }
        let fileURL = artworkDir.appendingPathComponent(name)
        let decoded: UIImage? = await Task.detached(priority: .userInitiated) {
            guard let img = UIImage(contentsOfFile: fileURL.path) else { return nil }
            if #available(iOS 15.0, *) {
                return img.preparingForDisplay() ?? img
            }
            return img
        }.value
        if let decoded {
            let cost = decoded.cgImage.map { $0.bytesPerRow * $0.height } ?? 0
            artworkMemCache.setObject(decoded, forKey: key, cost: cost)
        }
        return decoded
    }

    func loadThumbnailAsync(for track: Track?, maxPixelSize: Int = 160) async -> UIImage? {
        guard let name = track?.artworkFileName else { return nil }
        let bucket = Self.thumbnailBucket(for: maxPixelSize)
        let key = "\(name)_\(bucket)" as NSString
        if let cached = thumbnailMemCache.object(forKey: key) {
            return cached
        }
        let fileURL = artworkDir.appendingPathComponent(name)
        let targetSize = CGSize(width: bucket, height: bucket)
        let decoded: UIImage? = await Task.detached(priority: .utility) {
            let options: [CFString: Any] = [kCGImageSourceShouldCache: false]
            if let source = CGImageSourceCreateWithURL(fileURL as CFURL, options as CFDictionary) {
                let thumbOpts: [CFString: Any] = [
                    kCGImageSourceCreateThumbnailFromImageAlways: true,
                    kCGImageSourceShouldCacheImmediately: true,
                    kCGImageSourceCreateThumbnailWithTransform: true,
                    kCGImageSourceThumbnailMaxPixelSize: bucket
                ]
                if let cgThumb = CGImageSourceCreateThumbnailAtIndex(source, 0, thumbOpts as CFDictionary) {
                    return UIImage(cgImage: cgThumb)
                }
            }
            // Fallback using iOS 15+ async-safe thumbnail API (never return an unscaled 3000×3000 bitmap).
            guard let raw = UIImage(contentsOfFile: fileURL.path) else { return nil }
            if #available(iOS 15.0, *) {
                return raw.preparingThumbnail(of: targetSize) ?? raw
            }
            return raw
        }.value
        if let decoded {
            let cost = decoded.cgImage.map { $0.bytesPerRow * $0.height } ?? 0
            thumbnailMemCache.setObject(decoded, forKey: key, cost: cost)
        }
        return decoded
    }

    func artworkImage(for track: Track?) -> UIImage? {
        guard let track = track, let name = track.artworkFileName else { return nil }
        let key = name as NSString
        if let cached = artworkMemCache.object(forKey: key) {
            return cached
        }
        let fileURL = artworkDir.appendingPathComponent(name)
        guard let img = UIImage(contentsOfFile: fileURL.path) else { return nil }
        let cost = img.cgImage.map { $0.bytesPerRow * $0.height } ?? 0
        artworkMemCache.setObject(img, forKey: key, cost: cost)
        return img
    }

    func thumbnailImage(for track: Track?) -> UIImage? {
        guard let track = track, let name = track.artworkFileName else { return nil }
        let key = name as NSString
        if let cached = thumbnailMemCache.object(forKey: key) {
            return cached
        }
        let fileURL = artworkDir.appendingPathComponent(name)
        let options: [CFString: Any] = [
            kCGImageSourceShouldCache: false
        ]
        if let source = CGImageSourceCreateWithURL(fileURL as CFURL, options as CFDictionary) {
            let thumbOpts: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceShouldCacheImmediately: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: 256
            ]
            if let cgThumb = CGImageSourceCreateThumbnailAtIndex(source, 0, thumbOpts as CFDictionary) {
                let thumb = UIImage(cgImage: cgThumb)
                let cost = cgThumb.bytesPerRow * cgThumb.height
                thumbnailMemCache.setObject(thumb, forKey: key, cost: cost)
                return thumb
            }
        }
        return artworkImage(for: track)
    }

    func clearArtworkCache() {
        artworkMemCache.removeAllObjects()
        thumbnailMemCache.removeAllObjects()
        ArtworkBackdropCache.shared.clearCache()
        try? FileManager.default.removeItem(at: artworkDir)
        try? FileManager.default.removeItem(at: indexURL)
        ensureDirectories()
        rescan()
    }

    // MARK: - Derived Collections for Home & Library (Cached)

    private func rebuildDerivedCollections() {
        cachedFolderGroups = nil
        cachedAlbumGroups = nil
        cachedRecentlyAddedTracks = Array(tracks.sorted { $0.dateAdded > $1.dateAdded }.prefix(12))
        rebuildFavoriteCollection()
        rebuildPlayDerivedCollections()
    }

    private func rebuildFavoriteCollection() {
        cachedFavoriteTracks = tracks.filter { favoriteIDs.contains($0.id) }
    }

    private func rebuildPlayDerivedCollections() {
        cachedTotalPlayCount = playCounts.values.reduce(0, +)
        let playedTracks = tracks.filter { (playCounts[$0.id] ?? 0) > 0 }
        let sortedByPlays = playedTracks.sorted { (playCounts[$0.id] ?? 0) > (playCounts[$1.id] ?? 0) }
        cachedDailyMixTracks = playedTracks.count >= 3 ? Array(sortedByPlays.prefix(15)) : []

        let grouped = Dictionary(grouping: tracks.filter {
            $0.artist != "Неизвестный исполнитель" && !$0.artist.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }) { $0.artist }

        let allArtistMixes = grouped.map { artist, artistTracks in
            let totalPlays = artistTracks.reduce(0) { $0 + (playCounts[$1.id] ?? 0) }
            let score = artistTracks.reduce(0) { $0 + max(1, playCounts[$1.id] ?? 0) }
            let avatar = artistTracks.sorted { lhs, rhs in
                let lp = playCounts[lhs.id] ?? 0
                let rp = playCounts[rhs.id] ?? 0
                if lp != rp { return lp > rp }
                return (lhs.artworkFileName != nil) && (rhs.artworkFileName == nil)
            }.first
            return (score, ArtistMix(artist: artist, tracks: artistTracks, totalPlays: totalPlays, avatarTrack: avatar))
        }

        cachedTopArtists = allArtistMixes
            .sorted { lhs, rhs in
                if lhs.0 != rhs.0 { return lhs.0 > rhs.0 }
                return lhs.1.tracks.count > rhs.1.tracks.count
            }
            .prefix(12)
            .map { $0.1 }

        let eligibleForRandom = allArtistMixes.map(\.1).filter { $0.tracks.count >= 5 }
        let randomPool = eligibleForRandom.isEmpty ? allArtistMixes.map(\.1) : eligibleForRandom
        if !hasGeneratedSessionMixes || (cachedTopArtistMix == nil && !randomPool.isEmpty) {
            if let picked = randomPool.randomElement() {
                cachedTopArtistMix = ArtistMix(
                    artist: picked.artist,
                    tracks: Array(picked.tracks.shuffled().prefix(15)),
                    totalPlays: picked.totalPlays,
                    avatarTrack: picked.avatarTrack
                )
            } else {
                cachedTopArtistMix = nil
            }
            if !tracks.isEmpty {
                cachedFreshMixTracks = randomMixTracks(maxTracks: 15)
                cachedForgottenMixTracks = forgottenTracks(excludeIds: Set(cachedDailyMixTracks.map(\.id)), maxTracks: 15)
                cachedQuickStartTracks = Array(tracks.shuffled().prefix(8))
                hasGeneratedSessionMixes = true
            }
        } else {
            if playedTracks.count < 5 {
                cachedForgottenMixTracks = []
            } else if cachedForgottenMixTracks.isEmpty {
                cachedForgottenMixTracks = forgottenTracks(excludeIds: Set(cachedDailyMixTracks.map(\.id)), maxTracks: 15)
            }
        }
    }

    func refreshQuickStartTracks() {
        cachedQuickStartTracks = Array(tracks.shuffled().prefix(8))
        objectWillChange.send()
    }

    func refreshHomeMixes() {
        let grouped = Dictionary(grouping: tracks.filter {
            $0.artist != "Неизвестный исполнитель" && !$0.artist.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }) { $0.artist }
        let mixes = grouped.map { artist, artistTracks -> ArtistMix in
            let totalPlays = artistTracks.reduce(0) { $0 + (playCounts[$1.id] ?? 0) }
            let avatar = artistTracks.sorted { lhs, rhs in
                let lp = playCounts[lhs.id] ?? 0
                let rp = playCounts[rhs.id] ?? 0
                if lp != rp { return lp > rp }
                return (lhs.artworkFileName != nil) && (rhs.artworkFileName == nil)
            }.first
            return ArtistMix(artist: artist, tracks: artistTracks, totalPlays: totalPlays, avatarTrack: avatar)
        }
        let eligible = mixes.filter { $0.tracks.count >= 5 }
        let pool = eligible.isEmpty ? mixes : eligible
        if let picked = pool.randomElement() {
            cachedTopArtistMix = ArtistMix(
                artist: picked.artist,
                tracks: Array(picked.tracks.shuffled().prefix(15)),
                totalPlays: picked.totalPlays,
                avatarTrack: picked.avatarTrack
            )
        } else {
            cachedTopArtistMix = nil
        }
        cachedFreshMixTracks = randomMixTracks(maxTracks: 15)
        cachedForgottenMixTracks = forgottenTracks(excludeIds: Set(cachedDailyMixTracks.map(\.id)), maxTracks: 15)
        hasGeneratedSessionMixes = true
        objectWillChange.send()
    }

    var totalDuration: TimeInterval {
        tracks.reduce(0) { $0 + $1.duration }
    }

    var favoriteTracks: [Track] {
        cachedFavoriteTracks
    }

    var recentlyAddedTracks: [Track] {
        cachedRecentlyAddedTracks
    }

    var dailyMixTracks: [Track] {
        cachedDailyMixTracks
    }

    func randomMixTracks(excludeIds: Set<String> = [], maxTracks: Int = 15) -> [Track] {
        guard !tracks.isEmpty else { return [] }
        let preferred = tracks.filter { !excludeIds.contains($0.id) }
        let pool = preferred.count >= min(6, tracks.count) ? preferred : tracks
        return Array(pool.shuffled().prefix(maxTracks))
    }

    func forgottenTracks(excludeIds: Set<String> = [], maxTracks: Int = 15) -> [Track] {
        guard !tracks.isEmpty else { return [] }
        let playedCount = tracks.reduce(0) { $0 + ((playCounts[$1.id] ?? 0) > 0 ? 1 : 0) }
        guard playedCount >= 5 else { return [] }
        let filtered = tracks.filter { !excludeIds.contains($0.id) }
        let base = filtered.count >= min(6, tracks.count) ? filtered : tracks
        let sorted = base.sorted { lhs, rhs in
            let lp = playCounts[lhs.id] ?? 0
            let rp = playCounts[rhs.id] ?? 0
            if lp != rp { return lp < rp }
            return lhs.dateAdded < rhs.dateAdded
        }
        return Array(Array(sorted.prefix(25)).shuffled().prefix(maxTracks))
    }

    func topArtistsList(maxCount: Int = 12) -> [ArtistMix] {
        Array(cachedTopArtists.prefix(maxCount))
    }

    var topArtistMix: ArtistMix? {
        cachedTopArtistMix
    }

    func folderGroups(strings: PulseStrings) -> [FolderGroup] {
        if let cached = cachedFolderGroups,
           cached.revision == tracksRevision,
           cached.isEnglish == strings.isEnglish {
            return cached.groups
        }

        var byFolder: [String: [Track]] = [:]
        var importedBucket: [Track] = []

        for track in tracks {
            let rel = (track.relativePath ?? track.id).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            let comps = rel.split(separator: "/").map(String.init)
            if comps.count <= 1 || comps.first == "Imports" || comps.first == "Inbox" {
                importedBucket.append(track)
            } else if let topFolder = comps.first {
                byFolder[topFolder, default: []].append(track)
            }
        }

        var result = byFolder.keys
            .sorted { $0.localizedStandardCompare($1) == .orderedAscending }
            .map { name in
                FolderGroup(
                    id: "folder:\(name)",
                    displayName: name,
                    tracks: byFolder[name] ?? [],
                    isImportedBucket: false
                )
            }

        if !importedBucket.isEmpty {
            result.append(
                FolderGroup(
                    id: "folder:__imports__",
                    displayName: strings.internalFolderName,
                    tracks: importedBucket,
                    isImportedBucket: true
                )
            )
        }
        cachedFolderGroups = (tracksRevision, strings.isEnglish, result)
        return result
    }

    var totalPlayCount: Int {
        cachedTotalPlayCount
    }

    // MARK: - Albums & Artists

    nonisolated static func validAlbumName(for raw: String) -> String? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let lower = trimmed.lowercased()
        if lower == "неизвестный альбом" || lower == "unknown album" || lower == "<unknown>" {
            return nil
        }
        return trimmed
    }

    nonisolated static func validArtistName(for raw: String) -> String? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let lower = trimmed.lowercased()
        if lower == "неизвестный исполнитель" || lower == "unknown artist" || lower == "<unknown>" {
            return nil
        }
        return trimmed
    }

    nonisolated static func normalizedAlbumKey(for raw: String) -> String? {
        validAlbumName(for: raw)?.lowercased()
    }

    nonisolated static func normalizedArtistKey(for raw: String) -> String? {
        validArtistName(for: raw)?.lowercased()
    }

    /// Groups tracks with a valid (signed) album name case-insensitively by album title.
    /// Excludes tracks without an album name and single-track albums (singles, count < 2).
    func albumGroups() -> [AlbumGroup] {
        if let cached = cachedAlbumGroups, cached.revision == tracksRevision {
            return cached.groups
        }

        var buckets: [String: (title: String, tracks: [Track])] = [:]
        for track in tracks {
            guard let albumTitle = Self.validAlbumName(for: track.album) else { continue }
            let key = albumTitle.lowercased()
            if buckets[key] == nil {
                buckets[key] = (title: albumTitle, tracks: [track])
            } else {
                buckets[key]?.tracks.append(track)
            }
        }

        let groups = buckets.compactMap { key, value -> AlbumGroup? in
            guard value.tracks.count >= 2 else { return nil }
            let sortedTracks = Self.sortedForAlbum(value.tracks)
            let artistDisplay = Self.albumArtistDisplay(for: sortedTracks)
            let coverTrack = sortedTracks.first(where: { $0.artworkFileName != nil }) ?? sortedTracks.first
            return AlbumGroup(
                id: key,
                title: value.title,
                artistDisplay: artistDisplay,
                tracks: sortedTracks,
                coverTrack: coverTrack
            )
        }
        .sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }

        let byKey = Dictionary(uniqueKeysWithValues: groups.map { ($0.id, $0) })
        cachedAlbumGroups = (tracksRevision, groups, byKey)
        return groups
    }

    private nonisolated static func splitArtistTokens(from rawArtist: String) -> [String] {
        guard let valid = validArtistName(for: rawArtist) else { return [] }
        let normalized = valid.replacingOccurrences(
            of: #"\s*(?:&|×|\bfeat\.?|\bft\.?|\bfeaturing\b)\s*"#,
            with: ", ",
            options: [.regularExpression, .caseInsensitive]
        )
        var seen = Set<String>()
        return normalized
            .components(separatedBy: CharacterSet(charactersIn: ",;/"))
            .compactMap { part -> String? in
                let trimmed = part.trimmingCharacters(in: .whitespacesAndNewlines)
                guard let name = validArtistName(for: trimmed) else { return nil }
                let key = name.lowercased()
                guard seen.insert(key).inserted else { return nil }
                return name
            }
    }

    private nonisolated static func albumArtistDisplay(for tracks: [Track]) -> String? {
        var counts: [String: (name: String, count: Int, order: Int)] = [:]
        var nextOrder = 0
        for track in tracks {
            for artist in splitArtistTokens(from: track.artist) {
                let key = artist.lowercased()
                if var entry = counts[key] {
                    entry.count += 1
                    counts[key] = entry
                } else {
                    counts[key] = (name: artist, count: 1, order: nextOrder)
                    nextOrder += 1
                }
            }
        }
        let top = counts.values
            .sorted {
                if $0.count != $1.count { return $0.count > $1.count }
                return $0.order < $1.order
            }
            .prefix(2)
            .map(\.name)
        return top.isEmpty ? nil : top.joined(separator: ", ")
    }

    func albumGroup(forKey key: String) -> AlbumGroup? {
        let normalized = key.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !normalized.isEmpty else { return nil }
        _ = albumGroups()
        return cachedAlbumGroups?.byKey[normalized]
    }

    func tracks(forArtist rawArtist: String) -> [Track] {
        guard let targetKey = Self.normalizedArtistKey(for: rawArtist) else { return [] }
        return tracks.filter { Self.normalizedArtistKey(for: $0.artist) == targetKey }
    }

    // MARK: - Sorting

    nonisolated static func sortedForAlbum(_ list: [Track]) -> [Track] {
        list.sorted { lhs, rhs in
            if lhs.discNumber != rhs.discNumber {
                return lhs.discNumber < rhs.discNumber
            }
            if lhs.trackNumber != rhs.trackNumber {
                if lhs.trackNumber == 0 { return false }
                if rhs.trackNumber == 0 { return true }
                return lhs.trackNumber < rhs.trackNumber
            }
            let titleCmp = lhs.title.localizedStandardCompare(rhs.title)
            if titleCmp != .orderedSame {
                return titleCmp == .orderedAscending
            }
            return lhs.fileName.localizedStandardCompare(rhs.fileName) == .orderedAscending
        }
    }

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

    nonisolated static func extractTrackMetadata(
        url: URL,
        trackId: String,
        relativePath: String,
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
        var bitrateKbps = 0
        var artworkFileName: String?

        if let dur = try? await asset.load(.duration) {
            let sec = CMTimeGetSeconds(dur)
            if sec.isFinite && sec > 0 { duration = sec }
        }

        if let audioTracks = try? await asset.loadTracks(withMediaType: .audio),
           let first = audioTracks.first {
            if let descs = try? await first.load(.formatDescriptions),
               let desc = descs.first,
               let asbd = CMAudioFormatDescriptionGetStreamBasicDescription(desc) {
                if asbd.pointee.mSampleRate > 0 {
                    sampleRateHz = Int(asbd.pointee.mSampleRate)
                }
            }
            if let dataRate = try? await first.load(.estimatedDataRate),
               dataRate.isFinite && dataRate > 0 {
                bitrateKbps = Int((dataRate / 1000.0).rounded())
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
                        artworkFileName = saveCompressedArtwork(data: data, relId: trackId, artworkDir: artworkDir)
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

        // FLAC Vorbis comment & METADATA_BLOCK_PICTURE fallback
        if url.pathExtension.lowercased() == "flac" && (trackNumber == 0 || artworkFileName == nil) {
            let flacInfo = parseFlacMetadataBlocks(url: url, needArtwork: artworkFileName == nil)
            if trackNumber == 0 && flacInfo.track > 0 { trackNumber = flacInfo.track }
            if flacInfo.disc > 0 { discNumber = flacInfo.disc }
            if artworkFileName == nil, let picData = flacInfo.artworkData {
                artworkFileName = saveCompressedArtwork(data: picData, relId: trackId, artworkDir: artworkDir)
            }
        }

        let ext = url.pathExtension.uppercased()
        let fmtLabel = ext.isEmpty ? "PCM" : ext

        return Track(
            id: trackId,
            fileName: url.lastPathComponent,
            title: title,
            artist: artist,
            album: album,
            discNumber: discNumber,
            trackNumber: trackNumber,
            duration: duration,
            formatLabel: fmtLabel,
            sampleRateHz: sampleRateHz,
            bitrateKbps: bitrateKbps,
            fileSize: fileSize,
            dateAdded: dateAdded,
            modifiedDate: modifiedDate,
            artworkFileName: artworkFileName,
            folderId: nil,
            relativePath: relativePath,
            resolvedFilePath: nil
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

    private nonisolated static func parseFlacMetadataBlocks(url: URL, needArtwork: Bool) -> (track: Int, disc: Int, artworkData: Data?) {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return (0, 0, nil) }
        defer { try? handle.close() }
        guard let magic = try? handle.read(upToCount: 4),
              String(data: magic, encoding: .ascii) == "fLaC" else { return (0, 0, nil) }

        var track = 0
        var disc = 0
        var artworkData: Data? = nil

        while true {
            guard let hdr = try? handle.read(upToCount: 4), hdr.count == 4 else { break }
            let b0 = hdr[0]
            let isLast = (b0 & 0x80) != 0
            let blockType = b0 & 0x7F
            let blockLen = (Int(hdr[1]) << 16) | (Int(hdr[2]) << 8) | Int(hdr[3])

            if blockLen <= 0 || blockLen > 16_000_000 {
                break
            }

            if blockType == 4 || (blockType == 6 && needArtwork && artworkData == nil) {
                guard let blockData = try? handle.read(upToCount: blockLen), blockData.count == blockLen else { break }
                if blockType == 4 {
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
                } else if blockType == 6 {
                    artworkData = extractFlacPictureData(from: blockData)
                }
            } else {
                let currentOffset = handle.offsetInFile
                try? handle.seek(toOffset: currentOffset + UInt64(blockLen))
            }

            if isLast { break }
        }
        return (track, disc, artworkData)
    }

    private nonisolated static func extractFlacPictureData(from data: Data) -> Data? {
        func readBE32(_ offset: Int) -> Int? {
            guard offset + 4 <= data.count else { return nil }
            return (Int(data[offset]) << 24)
                | (Int(data[offset + 1]) << 16)
                | (Int(data[offset + 2]) << 8)
                | Int(data[offset + 3])
        }
        var cursor = 4 // skip picture type
        guard let mimeLen = readBE32(cursor), mimeLen >= 0 else { return nil }
        cursor += 4 + mimeLen
        guard let descLen = readBE32(cursor), descLen >= 0 else { return nil }
        cursor += 4 + descLen + 16 // skip width, height, depth, indexed colors
        guard let picLen = readBE32(cursor), picLen > 0 else { return nil }
        cursor += 4
        guard cursor + picLen <= data.count else { return nil }
        return data.subdata(in: cursor..<(cursor + picLen))
    }

    private nonisolated static func stableArtworkHash(_ input: String) -> String {
        var hash: UInt64 = 0xcbf29ce484222325
        for byte in input.utf8 {
            hash ^= UInt64(byte)
            hash &*= 0x100000001b3
        }
        return String(format: "%016llx", hash)
    }

    private nonisolated static func saveCompressedArtwork(data: Data, relId: String, artworkDir: URL) -> String? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: 800,
            kCGImageSourceShouldCacheImmediately: false
        ]
        guard let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        guard let jpeg = UIImage(cgImage: cgImage).jpegData(compressionQuality: 0.92) else { return nil }
        let hash = stableArtworkHash(relId)
        let fileName = "art_\(hash).jpg"
        let outURL = artworkDir.appendingPathComponent(fileName)
        try? jpeg.write(to: outURL, options: .atomic)
        return fileName
    }
}
