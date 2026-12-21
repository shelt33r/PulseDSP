import SwiftUI
import UniformTypeIdentifiers

struct LibraryPlaylistsView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue

    @ObservedObject var playlistManager: PlaylistManager
    let onSelectPlaylist: (String) -> Void

    @State private var showCreateAlert = false
    @State private var newPlaylistName = ""
    @State private var renameTarget: PlaylistRecord? = nil
    @State private var renameText = ""
    @State private var showM3uImporter = false
    @State private var importResultMessage: String? = nil

    private var strings: PulseStrings { PulseStrings(languageCode) }

    var body: some View {
        ZStack {
            PulseTheme.background(oled: oledModeEnabled)
                .ignoresSafeArea()

            VStack(spacing: 0) {
                topBar

                ScrollView {
                    VStack(spacing: 12) {
                        if let msg = importResultMessage {
                            Text(msg)
                                .font(.system(size: 13.5, weight: .semibold))
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 10)
                                .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 12)
                        }

                        if playlistManager.playlists.isEmpty {
                            emptyState
                        } else {
                            playlistList
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                    .padding(.bottom, playback.currentTrack != nil ? 154 : 95)
                }
            }
        }
        .toolbar(.hidden, for: .navigationBar)
        .sheet(isPresented: $showCreateAlert) {
            PlaylistNamePromptSheet(
                title: strings.isEnglish ? "New Playlist" : "Новый плейлист",
                placeholder: strings.isEnglish ? "Name" : "Название",
                cancelTitle: strings.cancel,
                doneTitle: strings.done,
                oledModeEnabled: oledModeEnabled,
                text: $newPlaylistName,
                onCancel: {
                    newPlaylistName = ""
                    showCreateAlert = false
                },
                onConfirm: {
                    playlistManager.createPlaylist(name: newPlaylistName)
                    newPlaylistName = ""
                    showCreateAlert = false
                }
            )
        }
        .sheet(isPresented: Binding(
            get: { renameTarget != nil },
            set: { if !$0 { renameTarget = nil } }
        )) {
            PlaylistNamePromptSheet(
                title: strings.isEnglish ? "Rename Playlist" : "Переименовать плейлист",
                placeholder: strings.isEnglish ? "Name" : "Название",
                cancelTitle: strings.cancel,
                doneTitle: strings.done,
                oledModeEnabled: oledModeEnabled,
                text: $renameText,
                onCancel: {
                    renameTarget = nil
                },
                onConfirm: {
                    if let target = renameTarget {
                        playlistManager.renamePlaylist(id: target.id, newName: renameText)
                    }
                    renameTarget = nil
                }
            )
        }
        .fileImporter(
            isPresented: $showM3uImporter,
            allowedContentTypes: [
                UTType(filenameExtension: "m3u") ?? .plainText,
                UTType(filenameExtension: "m3u8") ?? .plainText,
                .plainText
            ],
            allowsMultipleSelection: false
        ) { result in
            guard case .success(let urls) = result, let url = urls.first else { return }
            importM3u(from: url)
        }
    }

    private func importM3u(from url: URL) {
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }
        guard let content = try? String(contentsOf: url, encoding: .utf8) else { return }
        let entries = M3uCodec.parse(content)
        let matchResult = M3uCodec.matchEntries(
            entries,
            in: library.tracks,
            relativePathOf: { $0.relativePath ?? $0.fileName },
            fileNameOf: { $0.fileName }
        )
        let name = url.deletingPathExtension().lastPathComponent
        playlistManager.createPlaylist(name: name, initialTracks: matchResult.matched)
        let added = matchResult.matched.count
        let missing = matchResult.unmatched.count
        importResultMessage = strings.isEnglish
            ? "Imported «\(name)»: added \(added), not found \(missing)"
            : "Импортировано «\(name)»: добавлено \(added), не найдено \(missing)"
    }

    private var emptyState: some View {
        VStack(spacing: 12) {
            Image(systemName: "music.note.list")
                .font(.system(size: 40, weight: .light))
                .foregroundColor(PulseTheme.accent)
            Text(strings.isEnglish ? "No playlists yet" : "Плейлистов пока нет")
                .font(.system(size: 19, weight: .bold))
                .foregroundColor(.white)
            Text(strings.isEnglish ? "Create a playlist or import an .m3u / .m3u8 file." : "Создайте плейлист или импортируйте файл .m3u / .m3u8.")
                .font(.system(size: 14))
                .foregroundColor(PulseTheme.secondaryText)
                .multilineTextAlignment(.center)
        }
        .padding(24)
        .frame(maxWidth: .infinity)
        .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 18)
    }

    private var playlistList: some View {
        VStack(spacing: 0) {
            ForEach(Array(playlistManager.playlists.enumerated()), id: \.element.id) { idx, pl in
                if idx > 0 {
                    Divider().background(PulseTheme.dividerColor).padding(.leading, 54)
                }
                HStack(spacing: 12) {
                    Button {
                        onSelectPlaylist(pl.id)
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: "music.note.list")
                                .font(.system(size: 19, weight: .semibold))
                                .foregroundColor(PulseTheme.accent)
                                .frame(width: 28)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(pl.name)
                                    .font(.system(size: 16, weight: .bold))
                                    .foregroundColor(.white)
                                    .lineLimit(1)
                                Text(strings.tracksCountShort(pl.items.count))
                                    .font(.system(size: 13).monospacedDigit())
                                    .foregroundColor(PulseTheme.secondaryText)
                            }
                            Spacer()
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    Menu {
                        Button {
                            renameText = pl.name
                            renameTarget = pl
                        } label: {
                            Label(strings.isEnglish ? "Rename" : "Переименовать", systemImage: "pencil")
                        }
                        Button(role: .destructive) {
                            playlistManager.deletePlaylist(id: pl.id)
                        } label: {
                            Label(strings.delete, systemImage: "trash")
                        }
                    } label: {
                        Image(systemName: "ellipsis")
                            .foregroundColor(PulseTheme.secondaryText)
                            .frame(width: 32, height: 32)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
            }
        }
        .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 16)
    }

    private var topBar: some View {
        HStack(spacing: 8) {
            Button { dismiss() } label: {
                Circle()
                    .fill(Color.white.opacity(0.12))
                    .frame(width: 36, height: 36)
                    .overlay(Image(systemName: "chevron.left").font(.system(size: 15, weight: .semibold)).foregroundColor(.white))
            }
            Spacer()
            Text(strings.isEnglish ? "Playlists" : "Плейлисты")
                .font(.system(size: 17, weight: .bold))
                .foregroundColor(.white)
            Spacer()
            Menu {
                Button {
                    newPlaylistName = ""
                    showCreateAlert = true
                } label: {
                    Label(strings.isEnglish ? "New Playlist" : "Новый плейлист", systemImage: "plus")
                }
                Button {
                    showM3uImporter = true
                } label: {
                    Label(strings.isEnglish ? "Import M3U / M3U8" : "Импорт M3U / M3U8", systemImage: "square.and.arrow.down")
                }
            } label: {
                Circle()
                    .fill(Color.white.opacity(0.12))
                    .frame(width: 36, height: 36)
                    .overlay(Image(systemName: "plus").font(.system(size: 16, weight: .semibold)).foregroundColor(PulseTheme.accent))
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 10)
        .padding(.bottom, 10)
    }
}

struct PlaylistDetailView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue

    @ObservedObject var playlistManager: PlaylistManager
    let playlistId: String
    let onOpenLrcEditor: (Track) -> Void
    let onOpenDSP: () -> Void

    @State private var isEditing = false
    @State private var showAddTracksSheet = false
    @State private var addSearchQuery = ""
    @State private var selectedTrackIds: Set<String> = []

    private var strings: PulseStrings { PulseStrings(languageCode) }

    var body: some View {
        let playlist = playlistManager.playlists.first(where: { $0.id == playlistId })
        let items = playlist.map { playlistManager.resolveItems(for: $0, libraryTracks: library.tracks) } ?? []
        let playableTracks = items.compactMap(\.track)

        ZStack {
            PulseTheme.background(oled: oledModeEnabled).ignoresSafeArea()
            VStack(spacing: 0) {
                HStack {
                    Button { dismiss() } label: {
                        Circle().fill(Color.white.opacity(0.12)).frame(width: 36, height: 36)
                            .overlay(Image(systemName: "chevron.left").font(.system(size: 15, weight: .semibold)).foregroundColor(.white))
                    }
                    Spacer()
                    Text(playlist?.name ?? (strings.isEnglish ? "Playlist" : "Плейлист"))
                        .font(.system(size: 17, weight: .bold)).foregroundColor(.white).lineLimit(1)
                    Spacer()
                    if isEditing {
                        Button(strings.done) { isEditing = false }
                            .font(.system(size: 13.5, weight: .bold))
                            .foregroundColor(.white)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(PulseTheme.accent)
                            .clipShape(Capsule())
                    } else {
                        Menu {
                            Button {
                                addSearchQuery = ""
                                selectedTrackIds = []
                                showAddTracksSheet = true
                            } label: {
                                Label(strings.isEnglish ? "Add Tracks" : "Добавить треки", systemImage: "plus")
                            }
                            if !items.isEmpty {
                                Button {
                                    isEditing = true
                                } label: {
                                    Label(strings.isEnglish ? "Edit Order & Remove" : "Порядок и удаление", systemImage: "arrow.up.arrow.down")
                                }
                            }
                            Button {
                                if let pl = playlist { exportM3u8(playlist: pl, tracks: playableTracks) }
                            } label: {
                                Label(strings.isEnglish ? "Export M3U8" : "Экспорт M3U8", systemImage: "square.and.arrow.up")
                            }
                        } label: {
                            Circle().fill(Color.white.opacity(0.12)).frame(width: 36, height: 36)
                                .overlay(Image(systemName: "ellipsis").font(.system(size: 16, weight: .semibold)).foregroundColor(.white))
                        }
                    }
                }
                .padding(.horizontal, 16).padding(.vertical, 10)

                ScrollView {
                    VStack(spacing: 12) {
                        HStack(spacing: 12) {
                            Button {
                                if let first = playableTracks.first { playback.playTrack(first, in: playableTracks, startShuffled: false) }
                            } label: {
                                Label(strings.play, systemImage: "play.fill")
                                    .font(.system(size: 15, weight: .bold)).foregroundColor(PulseTheme.accent)
                                    .frame(maxWidth: .infinity).padding(.vertical, 12)
                                    .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 24)
                            }
                            Button {
                                if let rand = playableTracks.randomElement() { playback.playTrack(rand, in: playableTracks, startShuffled: true) }
                            } label: {
                                Label(strings.shuffle, systemImage: "shuffle")
                                    .font(.system(size: 15, weight: .bold)).foregroundColor(PulseTheme.accent)
                                    .frame(maxWidth: .infinity).padding(.vertical, 12)
                                    .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 24)
                            }
                        }

                        LazyVStack(spacing: 0) {
                            ForEach(Array(items.enumerated()), id: \.element.id) { idx, item in
                                HStack(spacing: 8) {
                                    if let track = item.track {
                                        TrackRowView(
                                            track: track,
                                            onTap: {
                                                if !isEditing { playback.playTrack(track, in: playableTracks) }
                                            },
                                            onEditLyrics: { onOpenLrcEditor(track) },
                                            onOpenDSP: onOpenDSP
                                        )
                                    } else {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(item.fallbackTitle ?? item.fallbackPath ?? item.trackId)
                                                .font(.system(size: 15, weight: .semibold))
                                                .foregroundColor(PulseTheme.tertiaryText)
                                                .lineLimit(1)
                                            Text(strings.isEnglish ? "Unavailable" : "Недоступен")
                                                .font(.system(size: 12))
                                                .foregroundColor(PulseTheme.pulseAccent.opacity(0.8))
                                        }
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                        .padding(.vertical, 10)
                                    }

                                    if isEditing {
                                        HStack(spacing: 4) {
                                            Button {
                                                playlistManager.moveItem(inPlaylistId: playlistId, fromIndex: idx, toIndex: idx - 1)
                                            } label: {
                                                Image(systemName: "chevron.up")
                                                    .foregroundColor(idx > 0 ? .white : .white.opacity(0.25))
                                                    .frame(width: 28, height: 28)
                                            }
                                            .disabled(idx == 0)

                                            Button {
                                                playlistManager.moveItem(inPlaylistId: playlistId, fromIndex: idx, toIndex: idx + 1)
                                            } label: {
                                                Image(systemName: "chevron.down")
                                                    .foregroundColor(idx < items.count - 1 ? .white : .white.opacity(0.25))
                                                    .frame(width: 28, height: 28)
                                            }
                                            .disabled(idx >= items.count - 1)

                                            Button {
                                                playlistManager.removeItem(atPosition: item.position, fromPlaylistId: playlistId)
                                            } label: {
                                                Image(systemName: "xmark")
                                                    .font(.system(size: 13, weight: .bold))
                                                    .foregroundColor(Color(red: 1.0, green: 0.27, blue: 0.23))
                                                    .frame(width: 28, height: 28)
                                            }
                                        }
                                    }
                                }
                                Divider().background(PulseTheme.dividerColor)
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, playback.currentTrack != nil ? 154 : 95)
                }
            }
        }
        .toolbar(.hidden, for: .navigationBar)
        .sheet(isPresented: $showAddTracksSheet) {
            NavigationStack {
                ZStack {
                    PulseTheme.background(oled: oledModeEnabled).ignoresSafeArea()
                    VStack(spacing: 10) {
                        TextField(strings.searchPlaceholder, text: $addSearchQuery)
                            .foregroundColor(.white)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 10)
                            .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 12)
                            .padding(.horizontal, 16)

                        let q = addSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
                        let filtered = q.isEmpty ? library.tracks : library.tracks.filter {
                            $0.title.localizedCaseInsensitiveContains(q) ||
                            $0.artist.localizedCaseInsensitiveContains(q) ||
                            $0.fileName.localizedCaseInsensitiveContains(q)
                        }

                        List(filtered) { track in
                            let picked = selectedTrackIds.contains(track.id)
                            Button {
                                if picked { selectedTrackIds.remove(track.id) }
                                else { selectedTrackIds.insert(track.id) }
                            } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(track.title).font(.system(size: 15, weight: .semibold)).foregroundColor(.white).lineLimit(1)
                                        Text(track.artist).font(.system(size: 13)).foregroundColor(PulseTheme.secondaryText).lineLimit(1)
                                    }
                                    Spacer()
                                    if picked {
                                        Image(systemName: "checkmark").foregroundColor(PulseTheme.accent).font(.system(size: 15, weight: .bold))
                                    }
                                }
                            }
                            .listRowBackground(Color.clear)
                        }
                        .listStyle(.plain)
                    }
                    .padding(.top, 10)
                }
                .navigationTitle(strings.isEnglish ? "Add Tracks" : "Добавить треки")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(strings.cancel) { showAddTracksSheet = false }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        let label = selectedTrackIds.isEmpty
                            ? strings.add
                            : "\(strings.add) (\(selectedTrackIds.count))"
                        Button(label) {
                            let toAdd = library.tracks.filter { selectedTrackIds.contains($0.id) }
                            playlistManager.addTracks(toAdd, toPlaylistId: playlistId)
                            showAddTracksSheet = false
                        }
                        .disabled(selectedTrackIds.isEmpty)
                    }
                }
            }
        }
    }

    private func exportM3u8(playlist: PlaylistRecord, tracks: [Track]) {
        let entries = tracks.map { t in
            M3uEntry(
                path: t.relativePath ?? t.fileName,
                title: "\(t.artist) - \(t.title)",
                durationSec: Int(t.duration.rounded())
            )
        }
        let text = M3uCodec.write(entries)
        let safeName = playlist.name.replacingOccurrences(of: "/", with: "_")
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("\(safeName).m3u8")
        try? text.write(to: url, atomically: true, encoding: .utf8)
        DocumentPickerPresenter.shared.presentShareSheet(for: url)
    }
}

private struct PlaylistNamePromptSheet: View {
    let title: String
    let placeholder: String
    let cancelTitle: String
    let doneTitle: String
    let oledModeEnabled: Bool
    @Binding var text: String
    let onCancel: () -> Void
    let onConfirm: () -> Void

    @FocusState private var isFieldFocused: Bool

    private var canConfirm: Bool {
        !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        ZStack {
            PulseTheme.background(oled: oledModeEnabled)
                .ignoresSafeArea()

            VStack(alignment: .leading, spacing: 16) {
                Text(title)
                    .font(.system(size: 18, weight: .bold))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity, alignment: .center)

                TextField(placeholder, text: $text)
                    .font(.system(size: 16))
                    .foregroundColor(.white)
                    .tint(PulseTheme.accent)
                    .submitLabel(.done)
                    .onSubmit {
                        if canConfirm { onConfirm() }
                    }
                    .focused($isFieldFocused)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 12)
                    .frame(minHeight: 46)
                    .background(Color.white.opacity(0.08))
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(Color.white.opacity(0.16), lineWidth: 0.75)
                    )

                HStack(spacing: 12) {
                    Button(action: onCancel) {
                        Text(cancelTitle)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(PulseTheme.secondaryText)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(Color.white.opacity(0.08))
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }

                    Button(action: onConfirm) {
                        Text(doneTitle)
                            .font(.system(size: 15, weight: .bold))
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(canConfirm ? PulseTheme.accent : PulseTheme.accent.opacity(0.35))
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .disabled(!canConfirm)
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 22)
            .padding(.bottom, 16)
        }
        .presentationDetents([.height(210)])
        .presentationDragIndicator(.visible)
        .onAppear {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                isFieldFocused = true
            }
        }
    }
}
