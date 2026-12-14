import Foundation

enum TrackSortOrder: String, CaseIterable, Identifiable, Codable, Sendable {
    case trackNumber = "trackNumber"
    case dateAdded = "dateAdded"
    case title = "title"
    case artist = "artist"
    case fileSize = "fileSize"

    var id: String { rawValue }

    var displayTitle: String {
        switch self {
        case .trackNumber: return "По номеру трека"
        case .dateAdded:   return "По дате добавления"
        case .title:       return "По названию"
        case .artist:      return "По исполнителю"
        case .fileSize:    return "По размеру файла"
        }
    }
}

struct Track: Identifiable, Codable, Equatable, Hashable, Sendable {
    let id: String              // Relative path inside Documents/
    let fileName: String
    let title: String
    let artist: String
    let album: String
    let discNumber: Int
    let trackNumber: Int
    let duration: TimeInterval
    let formatLabel: String     // MP3, FLAC, M4A, WAV, AAC, ALAC, AIFF
    let sampleRateHz: Int
    let fileSize: Int64
    let dateAdded: Date
    let modifiedDate: Date
    let artworkFileName: String?

    var fileURL: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        return docs.appendingPathComponent(id)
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

    var technicalSummary: String {
        if sampleRateHz > 0 {
            let khz = Double(sampleRateHz) / 1000.0
            let khzStr = khz.truncatingRemainder(dividingBy: 1.0) == 0
                ? String(format: "%.0f kHz", khz)
                : String(format: "%.1f kHz", khz)
            return "\(formatLabel) · \(khzStr)"
        }
        return formatLabel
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
