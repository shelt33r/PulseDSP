import Foundation
import SwiftUI

actor IncomingImportCoordinator {
    struct ImportFileResult: Sendable {
        let importedAudio: [(url: URL, relativePath: String)]
        let importedLrc: [(url: URL, originalBaseName: String)]
        let rejectedCount: Int
    }

    func processBatch(
        items: [(url: URL, accessed: Bool)],
        audioExtensions: Set<String>,
        allowedExtensions: Set<String>,
        documentsURL: URL,
        importsURL: URL
    ) -> ImportFileResult {
        let fm = FileManager.default
        try? fm.createDirectory(at: importsURL, withIntermediateDirectories: true)

        let docsResolved = documentsURL.standardizedFileURL.resolvingSymlinksInPath()
        let inboxResolved = docsResolved.appendingPathComponent("Inbox", isDirectory: true)
        let inboxPrefix = inboxResolved.path.hasSuffix("/") ? inboxResolved.path : inboxResolved.path + "/"
        let docsPath = docsResolved.path

        var importedAudio: [(url: URL, relativePath: String)] = []
        var importedLrc: [(url: URL, originalBaseName: String)] = []
        var rejectedCount = 0

        for item in items {
            autoreleasepool { () -> Void in
                let srcURL = item.url
                defer {
                    if item.accessed {
                        srcURL.stopAccessingSecurityScopedResource()
                    }
                }

                let ext = srcURL.pathExtension.lowercased()
                guard allowedExtensions.contains(ext) else {
                    rejectedCount += 1
                    return
                }

                let isDir = (try? srcURL.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) ?? false
                guard !isDir else {
                    rejectedCount += 1
                    return
                }

                let rawFileName = srcURL.lastPathComponent.isEmpty ? "Imported.\(ext)" : srcURL.lastPathComponent
                let srcResolved = srcURL.standardizedFileURL.resolvingSymlinksInPath()

                // If file already resides in Documents/Imports/, avoid duplicating it.
                let importsResolved = importsURL.standardizedFileURL.resolvingSymlinksInPath()
                if srcResolved.deletingLastPathComponent().path == importsResolved.path,
                   fm.fileExists(atPath: srcResolved.path) {
                    let relPath = srcResolved.path.hasPrefix(docsPath + "/")
                        ? String(srcResolved.path.dropFirst(docsPath.count + 1))
                        : "Imports/\(srcResolved.lastPathComponent)"
                    if audioExtensions.contains(ext) {
                        importedAudio.append((url: srcResolved, relativePath: relPath))
                    } else if ext == "lrc" {
                        let baseName = srcResolved.deletingPathExtension().lastPathComponent
                        importedLrc.append((url: srcResolved, originalBaseName: baseName))
                    }
                    return
                }

                let destURL = Self.uniqueDestinationURL(in: importsURL, fileName: rawFileName)
                let isInInbox = srcResolved.path.hasPrefix(inboxPrefix) || srcURL.standardizedFileURL.path.contains("/Documents/Inbox/")

                var success = false
                if isInInbox {
                    do {
                        try fm.moveItem(at: srcURL, to: destURL)
                        success = true
                    } catch {
                        success = Self.coordinatedCopy(from: srcURL, to: destURL)
                    }
                } else {
                    success = Self.coordinatedCopy(from: srcURL, to: destURL)
                }

                guard success else {
                    rejectedCount += 1
                    return
                }

                let destResolved = destURL.standardizedFileURL.resolvingSymlinksInPath()
                let relPath = destResolved.path.hasPrefix(docsPath + "/")
                    ? String(destResolved.path.dropFirst(docsPath.count + 1))
                    : "Imports/\(destURL.lastPathComponent)"

                if audioExtensions.contains(ext) {
                    importedAudio.append((url: destURL, relativePath: relPath))
                } else if ext == "lrc" {
                    let baseName = (rawFileName as NSString).deletingPathExtension
                    importedLrc.append((url: destURL, originalBaseName: baseName))
                }
            }
        }

        return ImportFileResult(
            importedAudio: importedAudio,
            importedLrc: importedLrc,
            rejectedCount: rejectedCount
        )
    }

    private static func uniqueDestinationURL(in directory: URL, fileName: String) -> URL {
        let fm = FileManager.default
        let ext = (fileName as NSString).pathExtension
        let stem = (fileName as NSString).deletingPathExtension
        let safeStem = stem.isEmpty ? "Imported" : stem

        var candidate = directory.appendingPathComponent(fileName)
        var counter = 2
        while fm.fileExists(atPath: candidate.path) {
            let nextName = ext.isEmpty ? "\(safeStem) (\(counter))" : "\(safeStem) (\(counter)).\(ext)"
            candidate = directory.appendingPathComponent(nextName)
            counter += 1
        }
        return candidate
    }

    private static func coordinatedCopy(from srcURL: URL, to destURL: URL) -> Bool {
        let fm = FileManager.default
        var coordinatorError: NSError?
        var copied = false

        let coordinator = NSFileCoordinator(filePresenter: nil)
        coordinator.coordinate(readingItemAt: srcURL, options: .withoutChanges, error: &coordinatorError) { readableURL in
            do {
                try fm.copyItem(at: readableURL, to: destURL)
                copied = true
            } catch {
                copied = false
            }
        }

        if !copied {
            do {
                try fm.copyItem(at: srcURL, to: destURL)
                copied = true
            } catch {
                copied = false
            }
        }
        return copied
    }
}

@MainActor
final class IncomingImportHandler: ObservableObject {
    @Published private(set) var bannerMessage: String? = nil
    @Published private(set) var isProcessing: Bool = false

    static let audioExtensions: Set<String> = [
        "flac", "mp3", "m4a", "alac", "aac", "wav", "aiff", "aif", "ogg", "opus"
    ]
    static let allowedExtensions: Set<String> = audioExtensions.union(["lrc"])

    private let coordinator = IncomingImportCoordinator()
    private var pendingItems: [(url: URL, accessed: Bool)] = []
    private var coalesceTask: Task<Void, Never>?
    private var bannerDismissTask: Task<Void, Never>?

    deinit {
        coalesceTask?.cancel()
        bannerDismissTask?.cancel()
        for item in pendingItems where item.accessed {
            item.url.stopAccessingSecurityScopedResource()
        }
        pendingItems.removeAll()
    }

    func handleIncomingURL(
        _ url: URL,
        library: LibraryManager,
        playback: PlaybackController,
        lyricsManager: LyricsManager
    ) {
        if let scheme = url.scheme?.lowercased(),
           ["http", "https", "ftp", "sftp"].contains(scheme) {
            return
        }

        let ext = url.pathExtension.lowercased()
        guard Self.allowedExtensions.contains(ext) else {
            return
        }

        // Acquire security-scoped access synchronously while onOpenURL is active.
        let accessed = url.startAccessingSecurityScopedResource()
        pendingItems.append((url: url, accessed: accessed))

        coalesceTask?.cancel()
        coalesceTask = Task { [weak self, weak library, weak playback, weak lyricsManager] in
            do {
                try await Task.sleep(nanoseconds: 400_000_000)
            } catch {
                return
            }
            guard let self else { return }
            guard let library, let playback, let lyricsManager else {
                let stale = self.pendingItems
                self.pendingItems.removeAll()
                self.coalesceTask = nil
                for item in stale where item.accessed {
                    item.url.stopAccessingSecurityScopedResource()
                }
                return
            }
            await self.flushBatch(library: library, playback: playback, lyricsManager: lyricsManager)
        }
    }

    private func flushBatch(
        library: LibraryManager,
        playback: PlaybackController,
        lyricsManager: LyricsManager
    ) async {
        let batch = pendingItems
        pendingItems.removeAll()
        coalesceTask = nil
        guard !batch.isEmpty else { return }

        isProcessing = true
        defer { isProcessing = false }

        let docsURL = LibraryManager.documentsURL
        let importsURL = LibraryManager.importsDirectoryURL
        let artworkDir = library.artworkDirectoryURL

        let result = await coordinator.processBatch(
            items: batch,
            audioExtensions: Self.audioExtensions,
            allowedExtensions: Self.allowedExtensions,
            documentsURL: docsURL,
            importsURL: importsURL
        )

        var newTracks: [Track] = []
        for entry in result.importedAudio {
            let res = try? entry.url.resourceValues(forKeys: [.contentModificationDateKey, .creationDateKey, .fileSizeKey])
            let modDate = res?.contentModificationDate ?? Date()
            let addDate = res?.creationDate ?? modDate
            let fileSize = Int64(res?.fileSize ?? 0)

            let track = await LibraryManager.extractTrackMetadata(
                url: entry.url,
                trackId: entry.relativePath,
                relativePath: entry.relativePath,
                fileSize: fileSize,
                dateAdded: addDate,
                modifiedDate: modDate,
                artworkDir: artworkDir
            )
            newTracks.append(track)
        }

        if !newTracks.isEmpty {
            library.upsertImportedTracks(newTracks)
        }

        var matchedLyricsTracks = 0
        for lrcEntry in result.importedLrc {
            let updated = await lyricsManager.applyImportedLrc(
                from: lrcEntry.url,
                originalBaseName: lrcEntry.originalBaseName,
                allTracks: library.tracks,
                activeTrack: playback.currentTrack
            )
            matchedLyricsTracks += updated
        }

        // Autoplay rule:
        // Exactly 1 audio file (not .lrc) in batch -> play immediately.
        // 2+ files or only .lrc -> silently add/update library + show short banner.
        if batch.count == 1, newTracks.count == 1, result.importedLrc.isEmpty {
            let track = newTracks[0]
            let queueSource = library.tracks.isEmpty ? [track] : library.tracks
            playback.playTrack(track, in: queueSource)
        } else {
            let isEnglish = UserDefaults.standard.string(forKey: PulseSettingsKeys.language) == AppLanguage.en.rawValue
            let audioCount = newTracks.count
            let lrcCount = result.importedLrc.count
            if audioCount > 0 && lrcCount > 0 {
                showBanner(isEnglish ? "Added tracks: \(audioCount), .lrc: \(lrcCount)" : "Добавлено треков: \(audioCount), текстов .lrc: \(lrcCount)")
            } else if audioCount > 0 {
                showBanner(isEnglish ? "Added to library: \(audioCount)" : "Добавлено в медиатеку: \(audioCount)")
            } else if lrcCount > 0 {
                if matchedLyricsTracks > 0 {
                    showBanner(isEnglish ? "Updated .lrc lyrics (\(matchedLyricsTracks))" : "Текст .lrc обновлён (\(matchedLyricsTracks))")
                } else {
                    showBanner(isEnglish ? "Saved .lrc to Imports (\(lrcCount))" : "Файл .lrc сохранён в Imports (\(lrcCount))")
                }
            }
        }
    }

    private func showBanner(_ message: String) {
        bannerDismissTask?.cancel()
        withAnimation(.easeInOut(duration: 0.2)) {
            bannerMessage = message
        }
        bannerDismissTask = Task { [weak self] in
            do {
                try await Task.sleep(nanoseconds: 2_800_000_000)
            } catch {
                return
            }
            guard let self else { return }
            withAnimation(.easeInOut(duration: 0.25)) {
                self.bannerMessage = nil
            }
        }
    }
}
