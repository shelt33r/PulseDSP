import SwiftUI

enum LibraryRoute: Hashable {
    case onThisDevice
    case favorites
    case playlists
    case playlistDetail(String)
    case albums
    case albumDetail(String)
    case artistDetail(String)
    case folders
    case folderDetail(FolderGroup)
}

struct LibraryView: View {
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue

    @Binding var navigationPath: [LibraryRoute]
    let onOpenFolderPicker: () -> Void
    let onOpenImportFiles: () -> Void
    let onOpenSettings: () -> Void
    let onOpenSearch: () -> Void
    let onOpenLrcEditor: (Track) -> Void
    let onOpenDSP: () -> Void

    @State private var searchQuery: String = ""

    private var strings: PulseStrings {
        PulseStrings(languageCode)
    }

    private var language: AppLanguage {
        AppLanguage.from(code: languageCode)
    }

    private var trimmedQuery: String {
        searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var displayedTracks: [Track] {
        guard !trimmedQuery.isEmpty else { return library.tracks }
        return library.tracks.filter {
            $0.title.localizedCaseInsensitiveContains(trimmedQuery) ||
            $0.artist.localizedCaseInsensitiveContains(trimmedQuery) ||
            $0.album.localizedCaseInsensitiveContains(trimmedQuery) ||
            $0.fileName.localizedCaseInsensitiveContains(trimmedQuery)
        }
    }

    var body: some View {
        PulseNavigationStack(path: $navigationPath) {
            ZStack {
                ScreenAmbientBackdropView(track: playback.currentTrack)

                VStack(spacing: 0) {
                    PulseMainTopBar(
                        title: strings.tabLibrary,
                        strings: strings,
                        onRescan: { library.rescan() },
                        onOpenFolderPicker: onOpenFolderPicker,
                        onOpenImportFiles: onOpenImportFiles,
                        onOpenSearch: onOpenSearch
                    )

                    ScrollView {
                        VStack(alignment: .leading, spacing: 16) {
                            // Embedded Search Bar
                            HStack(spacing: 10) {
                                Image(systemName: "magnifyingglass")
                                    .foregroundColor(PulseTheme.secondaryText)
                                TextField(strings.searchPlaceholder, text: $searchQuery)
                                    .foregroundColor(.white)
                                    .pulseDisableAutocorrection()
                                if !searchQuery.isEmpty {
                                    Button {
                                        searchQuery = ""
                                    } label: {
                                        Image(systemName: "xmark.circle.fill")
                                            .foregroundColor(PulseTheme.secondaryText)
                                    }
                                }
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 10)
                            .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 12)

                            if library.isScanning {
                                ScanProgressCardView(
                                    title: strings.scanningProgress,
                                    subtitle: library.scanProgress?.currentFileName,
                                    processedCount: library.scanProgress?.processedCount ?? 0,
                                    totalCount: library.scanProgress?.totalCount ?? 0
                                )
                            }

                            if trimmedQuery.isEmpty {
                                let folders = library.folderGroups(strings: strings)
                                let albums = library.albumGroups()
                                VStack(spacing: 0) {
                                    Button {
                                        navigationPath.append(.onThisDevice)
                                    } label: {
                                        LibraryCategoryRow(
                                            icon: "iphone",
                                            title: strings.onThisDevice,
                                            countText: "\(library.tracks.count)"
                                        )
                                    }
                                    .buttonStyle(.plain)

                                    Divider().background(PulseTheme.dividerColor).padding(.leading, 52)

                                    Button {
                                        navigationPath.append(.favorites)
                                    } label: {
                                        LibraryCategoryRow(
                                            icon: "heart.fill",
                                            title: strings.favorites,
                                            countText: "\(library.favoriteTracks.count)"
                                        )
                                    }
                                    .buttonStyle(.plain)

                                    Divider().background(PulseTheme.dividerColor).padding(.leading, 52)

                                    Button {
                                        navigationPath.append(.playlists)
                                    } label: {
                                        LibraryCategoryRow(
                                            icon: "music.note.list",
                                            title: strings.isEnglish ? "Playlists" : "Плейлисты",
                                            countText: "\(library.playlistManager.playlists.count)"
                                        )
                                    }
                                    .buttonStyle(.plain)

                                    Divider().background(PulseTheme.dividerColor).padding(.leading, 52)

                                    Button {
                                        navigationPath.append(.albums)
                                    } label: {
                                        LibraryCategoryRow(
                                            icon: "opticaldisc",
                                            title: strings.albums,
                                            countText: "\(albums.count)"
                                        )
                                    }
                                    .buttonStyle(.plain)

                                    Divider().background(PulseTheme.dividerColor).padding(.leading, 52)

                                    Button {
                                        navigationPath.append(.folders)
                                    } label: {
                                        LibraryCategoryRow(
                                            icon: "folder.fill",
                                            title: strings.folders,
                                            countText: "\(folders.count)"
                                        )
                                    }
                                    .buttonStyle(.plain)
                                }
                                .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 14)
                            }

                            if !displayedTracks.isEmpty {
                                HStack {
                                    Text(trimmedQuery.isEmpty ? strings.tracksSection : strings.foundCount(displayedTracks.count))
                                        .font(.system(size: 20, weight: .bold))
                                        .foregroundColor(.white)
                                    Spacer()
                                    Menu {
                                        ForEach(TrackSortOrder.allCases) { order in
                                            Button {
                                                library.sortOrder = order
                                            } label: {
                                                HStack {
                                                    Text(order.localizedTitle(language))
                                                    if library.sortOrder == order {
                                                        Image(systemName: "checkmark")
                                                    }
                                                }
                                            }
                                        }
                                    } label: {
                                        HStack(spacing: 4) {
                                            Image(systemName: "arrow.up.arrow.down")
                                            Text(library.sortOrder.localizedTitle(language))
                                        }
                                        .font(.system(size: 13, weight: .bold))
                                        .foregroundColor(PulseTheme.accent)
                                    }
                                }
                                .padding(.top, 4)

                                LazyVStack(spacing: 0) {
                                    ForEach(displayedTracks) { track in
                                        TrackRowView(
                                            track: track,
                                            onTap: { playback.playTrack(track, in: displayedTracks) },
                                            onEditLyrics: { onOpenLrcEditor(track) },
                                            onOpenDSP: onOpenDSP
                                        )
                                        Divider().background(PulseTheme.dividerColor).padding(.leading, 62)
                                    }
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 14)
                        .padding(.bottom, playback.currentTrack != nil ? 154 : 95)
                    }
                }
            }
            .pulseHideNavigationBar()
        } destination: { route in
                switch route {
                case .onThisDevice:
                    OnThisDeviceView(
                        title: strings.onThisDevice,
                        tracks: library.tracks,
                        showSortPicker: true,
                        onOpenLrcEditor: onOpenLrcEditor,
                        onOpenDSP: onOpenDSP
                    )
                case .favorites:
                    OnThisDeviceView(
                        title: strings.favorites,
                        tracks: library.favoriteTracks,
                        showSortPicker: false,
                        onOpenLrcEditor: onOpenLrcEditor,
                        onOpenDSP: onOpenDSP
                    )
                case .playlists:
                    LibraryPlaylistsView(
                        playlistManager: library.playlistManager,
                        onSelectPlaylist: { pid in
                            navigationPath.append(.playlistDetail(pid))
                        }
                    )
                case .playlistDetail(let playlistId):
                    PlaylistDetailView(
                        playlistManager: library.playlistManager,
                        playlistId: playlistId,
                        onOpenLrcEditor: onOpenLrcEditor,
                        onOpenDSP: onOpenDSP
                    )
                case .albums:
                    LibraryAlbumsView(
                        onSelectAlbum: { album in
                            navigationPath.append(.albumDetail(album.id))
                        }
                    )
                case .albumDetail(let albumKey):
                    let album = library.albumGroup(forKey: albumKey)
                    OnThisDeviceView(
                        title: album?.title ?? albumKey,
                        tracks: album?.tracks ?? [],
                        showSortPicker: false,
                        artworkTrack: album?.coverTrack,
                        onOpenLrcEditor: onOpenLrcEditor,
                        onOpenDSP: onOpenDSP
                    )
                case .artistDetail(let artistName):
                    let artistTracks = library.tracks(forArtist: artistName)
                    let displayArtist = artistTracks.compactMap { LibraryManager.validArtistName(for: $0.artist) }.first ?? artistName
                    let coverTrack = artistTracks.first(where: { $0.artworkFileName != nil }) ?? artistTracks.first
                    OnThisDeviceView(
                        title: displayArtist,
                        tracks: artistTracks,
                        showSortPicker: true,
                        artworkTrack: coverTrack,
                        onOpenLrcEditor: onOpenLrcEditor,
                        onOpenDSP: onOpenDSP
                    )
                case .folders:
                    LibraryFoldersView(
                        onOpenFolderPicker: onOpenFolderPicker,
                        onSelectFolder: { group in
                            navigationPath.append(.folderDetail(group))
                        }
                    )
                case .folderDetail(let group):
                    let liveTracks = library.folderGroups(strings: strings)
                        .first(where: { $0.id == group.id })?.tracks ?? group.tracks
                    OnThisDeviceView(
                        title: group.displayName,
                        tracks: liveTracks,
                        showSortPicker: true,
                        onOpenLrcEditor: onOpenLrcEditor,
                        onOpenDSP: onOpenDSP
                    )
                }
        }
    }
}

private struct LibraryCategoryRow: View {
    let icon: String
    let title: String
    let countText: String?

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: icon)
                .font(.system(size: 18, weight: .semibold))
                .foregroundColor(PulseTheme.accent)
                .frame(width: 24)

            Text(title)
                .font(.system(size: 17, weight: .bold))
                .foregroundColor(.white)

            Spacer()

            if let countText = countText {
                Text(countText)
                    .font(.system(size: 14, weight: .medium).monospacedDigit())
                    .foregroundColor(PulseTheme.secondaryText)
            }

            Image(systemName: "chevron.right")
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(PulseTheme.tertiaryText)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 14)
        .contentShape(Rectangle())
    }
}
