import Foundation

struct PlaylistItemRecord: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id: String { "\(trackId)_\(position)" }
    var position: Int
    let trackId: String
    let fallbackTitle: String?
    let fallbackPath: String?
}

struct PlaylistRecord: Codable, Identifiable, Equatable, Hashable, Sendable {
    let id: String
    var name: String
    let createdAt: Date
    var updatedAt: Date
    var items: [PlaylistItemRecord]
}

struct ResolvedPlaylistItem: Identifiable, Sendable {
    var id: String { "\(trackId)_\(position)" }
    let position: Int
    let trackId: String
    let track: Track?          // nil when missing/reindexed -> rendered as unavailable, never silently deleted
    let fallbackTitle: String?
    let fallbackPath: String?
    var isAvailable: Bool { track != nil }
}

@MainActor
final class PlaylistManager: ObservableObject {
    @Published private(set) var playlists: [PlaylistRecord] = []

    private static var storeURL: URL {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let dir = appSupport.appendingPathComponent("PulseDSP", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("playlists_v1.json")
    }

    init() {
        load()
    }

    func resolveItems(for playlist: PlaylistRecord, libraryTracks: [Track]) -> [ResolvedPlaylistItem] {
        let byId = Dictionary(libraryTracks.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        return playlist.items
            .sorted { $0.position < $1.position }
            .map { item in
                ResolvedPlaylistItem(
                    position: item.position,
                    trackId: item.trackId,
                    track: byId[item.trackId],
                    fallbackTitle: item.fallbackTitle,
                    fallbackPath: item.fallbackPath
                )
            }
    }

    @discardableResult
    func createPlaylist(name: String, initialTracks: [Track] = []) -> PlaylistRecord {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let now = Date()
        let items = initialTracks.enumerated().map { idx, t in
            PlaylistItemRecord(
                position: idx,
                trackId: t.id,
                fallbackTitle: "\(t.artist) - \(t.title)",
                fallbackPath: t.relativePath ?? t.fileName
            )
        }
        let record = PlaylistRecord(
            id: UUID().uuidString,
            name: clean.isEmpty ? "Playlist" : clean,
            createdAt: now,
            updatedAt: now,
            items: items
        )
        playlists.insert(record, at: 0)
        save()
        return record
    }

    func renamePlaylist(id: String, newName: String) {
        let clean = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, let idx = playlists.firstIndex(where: { $0.id == id }) else { return }
        playlists[idx].name = clean
        playlists[idx].updatedAt = Date()
        save()
    }

    func deletePlaylist(id: String) {
        playlists.removeAll { $0.id == id }
        save()
    }

    func addTrack(_ track: Track, toPlaylistId id: String) {
        addTracks([track], toPlaylistId: id)
    }

    func addTracks(_ tracksToAdd: [Track], toPlaylistId id: String) {
        guard !tracksToAdd.isEmpty, let idx = playlists.firstIndex(where: { $0.id == id }) else { return }
        let startPos = (playlists[idx].items.map(\.position).max() ?? -1) + 1
        for (offset, track) in tracksToAdd.enumerated() {
            playlists[idx].items.append(
                PlaylistItemRecord(
                    position: startPos + offset,
                    trackId: track.id,
                    fallbackTitle: "\(track.artist) - \(track.title)",
                    fallbackPath: track.relativePath ?? track.fileName
                )
            )
        }
        playlists[idx].updatedAt = Date()
        save()
    }

    func removeItem(atPosition position: Int, fromPlaylistId id: String) {
        guard let idx = playlists.firstIndex(where: { $0.id == id }) else { return }
        var filtered = playlists[idx].items
            .filter { $0.position != position }
            .sorted { $0.position < $1.position }
        for i in filtered.indices {
            filtered[i].position = i
        }
        playlists[idx].items = filtered
        playlists[idx].updatedAt = Date()
        save()
    }

    func moveItem(inPlaylistId id: String, fromIndex: Int, toIndex: Int) {
        guard let idx = playlists.firstIndex(where: { $0.id == id }) else { return }
        var list = playlists[idx].items.sorted { $0.position < $1.position }
        guard list.indices.contains(fromIndex), list.indices.contains(toIndex), fromIndex != toIndex else { return }
        let moved = list.remove(at: fromIndex)
        list.insert(moved, at: toIndex)
        for i in list.indices {
            list[i].position = i
        }
        playlists[idx].items = list
        playlists[idx].updatedAt = Date()
        save()
    }

    private func load() {
        guard let data = try? Data(contentsOf: Self.storeURL),
              let decoded = try? JSONDecoder().decode([PlaylistRecord].self, from: data) else {
            return
        }
        playlists = decoded
    }

    private func save() {
        guard let data = try? JSONEncoder().encode(playlists) else { return }
        try? data.write(to: Self.storeURL, options: .atomic)
    }
}
