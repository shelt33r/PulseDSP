import Foundation

struct LinkedMusicFolder: Identifiable, Codable, Equatable, Sendable {
    let id: String
    let displayName: String
    var bookmarkData: Data
}

enum TrackSortOrder: String, CaseIterable, Identifiable, Codable, Sendable {
    case trackNumber = "trackNumber"
    case dateAdded = "dateAdded"
    case title = "title"
    case artist = "artist"
    case fileSize = "fileSize"

    var id: String { rawValue }

    var displayTitle: String {
        localizedTitle(.ru)
    }

    func localizedTitle(_ lang: AppLanguage) -> String {
        switch (lang, self) {
        case (.ru, .trackNumber): return "По номеру трека"
        case (.ru, .dateAdded):   return "По дате добавления"
        case (.ru, .title):       return "По названию"
        case (.ru, .artist):      return "По исполнителю"
        case (.ru, .fileSize):    return "По размеру файла"
        case (.en, .trackNumber): return "Track Number"
        case (.en, .dateAdded):   return "Date Added"
        case (.en, .title):       return "Title"
        case (.en, .artist):      return "Artist"
        case (.en, .fileSize):    return "File Size"
        }
    }
}

struct Track: Identifiable, Codable, Equatable, Hashable, Sendable {
    let id: String              // Unique key ("relPath" for Documents or "<folderId>/<relPath>")
    let fileName: String
    let title: String
    let artist: String
    let album: String
    let discNumber: Int
    let trackNumber: Int
    let duration: TimeInterval
    let formatLabel: String     // MP3, FLAC, M4A, WAV, AAC, ALAC, AIFF
    let sampleRateHz: Int
    let bitrateKbps: Int
    let fileSize: Int64
    let dateAdded: Date
    let modifiedDate: Date
    let artworkFileName: String?
    let folderId: String?
    let relativePath: String?
    var resolvedFilePath: String?

    init(
        id: String,
        fileName: String,
        title: String,
        artist: String,
        album: String,
        discNumber: Int,
        trackNumber: Int,
        duration: TimeInterval,
        formatLabel: String,
        sampleRateHz: Int,
        bitrateKbps: Int = 0,
        fileSize: Int64,
        dateAdded: Date,
        modifiedDate: Date,
        artworkFileName: String?,
        folderId: String? = nil,
        relativePath: String? = nil,
        resolvedFilePath: String? = nil
    ) {
        self.id = id
        self.fileName = fileName
        self.title = title
        self.artist = artist
        self.album = album
        self.discNumber = discNumber
        self.trackNumber = trackNumber
        self.duration = duration
        self.formatLabel = formatLabel
        self.sampleRateHz = sampleRateHz
        self.bitrateKbps = bitrateKbps
        self.fileSize = fileSize
        self.dateAdded = dateAdded
        self.modifiedDate = modifiedDate
        self.artworkFileName = artworkFileName
        self.folderId = folderId
        self.relativePath = relativePath
        self.resolvedFilePath = resolvedFilePath
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        fileName = try c.decode(String.self, forKey: .fileName)
        title = try c.decode(String.self, forKey: .title)
        artist = try c.decode(String.self, forKey: .artist)
        album = try c.decode(String.self, forKey: .album)
        discNumber = try c.decode(Int.self, forKey: .discNumber)
        trackNumber = try c.decode(Int.self, forKey: .trackNumber)
        duration = try c.decode(TimeInterval.self, forKey: .duration)
        formatLabel = try c.decode(String.self, forKey: .formatLabel)
        sampleRateHz = try c.decode(Int.self, forKey: .sampleRateHz)
        bitrateKbps = try c.decodeIfPresent(Int.self, forKey: .bitrateKbps) ?? 0
        fileSize = try c.decode(Int64.self, forKey: .fileSize)
        dateAdded = try c.decode(Date.self, forKey: .dateAdded)
        modifiedDate = try c.decode(Date.self, forKey: .modifiedDate)
        artworkFileName = try c.decodeIfPresent(String.self, forKey: .artworkFileName)
        folderId = try c.decodeIfPresent(String.self, forKey: .folderId)
        relativePath = try c.decodeIfPresent(String.self, forKey: .relativePath)
        resolvedFilePath = try c.decodeIfPresent(String.self, forKey: .resolvedFilePath)
    }

    var fileURL: URL {
        if let folderId = folderId, !folderId.isEmpty, let resolved = resolvedFilePath {
            return URL(fileURLWithPath: resolved)
        }
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        return docs.appendingPathComponent(relativePath ?? id)
    }

    var baseFileNameWithoutExtension: String {
        (fileName as NSString).deletingPathExtension
    }

    var lrcURL: URL {
        fileURL.deletingPathExtension().appendingPathExtension("lrc")
    }

    var txtLyricsURL: URL {
        fileURL.deletingPathExtension().appendingPathExtension("txt")
    }

    var effectiveBitrateKbps: Int {
        if bitrateKbps > 0 { return bitrateKbps }
        if fileSize > 0 && duration > 1.0 {
            return max(1, Int((Double(fileSize) * 8.0) / (duration * 1000.0)))
        }
        return 0
    }

    var technicalSummary: String {
        var parts = [formatLabel]
        if sampleRateHz > 0 {
            let khz = Double(sampleRateHz) / 1000.0
            let khzStr = khz.truncatingRemainder(dividingBy: 1.0) == 0
                ? String(format: "%.0f kHz", khz)
                : String(format: "%.1f kHz", khz)
            parts.append(khzStr)
        }
        if effectiveBitrateKbps > 0 {
            parts.append("\(effectiveBitrateKbps) kbps")
        }
        return parts.joined(separator: " · ")
    }

    static func formatDuration(_ seconds: TimeInterval) -> String {
        guard seconds.isFinite && seconds >= 0 else { return "0:00" }
        let total = Int(seconds.rounded(.down))
        let mins = total / 60
        let secs = total % 60
        return String(format: "%d:%02d", mins, secs)
    }

    static func formatRemaining(_ remainingSeconds: TimeInterval) -> String {
        let clamped = max(0, remainingSeconds)
        return "-\(formatDuration(clamped))"
    }
}
