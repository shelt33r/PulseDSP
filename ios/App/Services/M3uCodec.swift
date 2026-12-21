import Foundation

struct M3uEntry: Equatable, Sendable {
    let path: String
    let title: String?
    let durationSec: Int

    init(path: String, title: String? = nil, durationSec: Int = -1) {
        self.path = path
        self.title = title
        self.durationSec = durationSec
    }
}

struct M3uMatchResult<T> {
    let matched: [T]
    let unmatched: [M3uEntry]
}

/// Pure, testable M3U / M3U8 parser and writer.
/// Supports #EXTM3U, #EXTINF, relative/absolute paths, UTF-8 with optional BOM, and unicode paths.
enum M3uCodec {
    private static let utf8Bom = "\u{FEFF}"

    static func parse(_ rawContent: String) -> [M3uEntry] {
        let cleaned = rawContent.hasPrefix(utf8Bom)
            ? String(rawContent.dropFirst())
            : rawContent

        var entries: [M3uEntry] = []
        var pendingTitle: String? = nil
        var pendingDuration: Int = -1

        for rawLine in cleaned.split(whereSeparator: \.isNewline) {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            if line.isEmpty { continue }

            if line.uppercased().hasPrefix("#EXTINF:") {
                let payload = String(line.dropFirst("#EXTINF:".count)).trimmingCharacters(in: .whitespaces)
                if let commaIdx = payload.firstIndex(of: ",") {
                    let durStr = payload[..<commaIdx].trimmingCharacters(in: .whitespaces)
                    let titleStr = payload[payload.index(after: commaIdx)...].trimmingCharacters(in: .whitespaces)
                    pendingDuration = Int(durStr) ?? -1
                    pendingTitle = titleStr.isEmpty ? nil : titleStr
                } else {
                    pendingDuration = Int(payload) ?? -1
                    pendingTitle = nil
                }
                continue
            }
            if line.hasPrefix("#") {
                continue
            }

            entries.append(M3uEntry(path: line, title: pendingTitle, durationSec: pendingDuration))
            pendingTitle = nil
            pendingDuration = -1
        }
        return entries
    }

    static func write(_ entries: [M3uEntry]) -> String {
        var lines: [String] = ["#EXTM3U"]
        for entry in entries {
            if let title = entry.title, !title.isEmpty {
                lines.append("#EXTINF:\(entry.durationSec),\(title)")
            }
            lines.append(entry.path)
        }
        return lines.joined(separator: "\n") + "\n"
    }

    static func matchEntries<T>(
        _ entries: [M3uEntry],
        in library: [T],
        relativePathOf: (T) -> String,
        fileNameOf: (T) -> String
    ) -> M3uMatchResult<T> {
        var byRelPath: [String: T] = [:]
        var byFileName: [String: T] = [:]
        for item in library {
            let normRel = normalizePath(relativePathOf(item))
            if !normRel.isEmpty, byRelPath[normRel] == nil {
                byRelPath[normRel] = item
            }
            let normName = fileNameOf(item).trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if !normName.isEmpty, byFileName[normName] == nil {
                byFileName[normName] = item
            }
        }

        var matched: [T] = []
        var unmatched: [M3uEntry] = []
        for entry in entries {
            let normEntry = normalizePath(entry.path)
            let entryFileName = normEntry.split(separator: "/").last.map(String.init)?.lowercased() ?? normEntry.lowercased()

            var found: T? = byRelPath[normEntry]
            if found == nil {
                found = byRelPath.first(where: { key, _ in
                    normEntry.hasSuffix("/" + key) || key.hasSuffix("/" + normEntry)
                })?.value
            }
            if found == nil {
                found = byFileName[entryFileName]
            }

            if let match = found {
                matched.append(match)
            } else {
                unmatched.append(entry)
            }
        }
        return M3uMatchResult(matched: matched, unmatched: unmatched)
    }

    static func normalizePath(_ path: String) -> String {
        var normalized = path
            .replacingOccurrences(of: "\\", with: "/")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        while normalized.hasPrefix("/") {
            normalized.removeFirst()
        }
        return normalized.lowercased()
    }
}
