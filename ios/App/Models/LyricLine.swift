import Foundation

struct LyricWord: Equatable, Hashable, Sendable {
    var timeMs: Int
    var text: String
}

struct LyricLine: Identifiable, Equatable, Hashable, Sendable {
    let id = UUID()
    var timeMs: Int?   // nil for plain/unsynced lines
    var text: String
    var words: [LyricWord]? = nil

    var timeSeconds: TimeInterval? {
        guard let ms = timeMs else { return nil }
        return TimeInterval(ms) / 1000.0
    }

    var formattedTimestamp: String {
        guard let ms = timeMs, ms >= 0 else { return "" }
        let totalSec = ms / 1000
        let mins = totalSec / 60
        let secs = totalSec % 60
        let centis = (ms % 1000) / 10
        return String(format: "[%02d:%02d.%02d]", mins, secs, centis)
    }
}

enum LyricsState: Equatable, Sendable {
    case idle
    case loading
    case synced([LyricLine])
    case plain(String)
    case notFound
}
