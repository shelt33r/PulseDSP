import SwiftUI

enum HomeRoute: Hashable {
    case playlist(title: String, tracks: [Track])
    case search
    case albumDetail(String)
    case artistDetail(String)
}

struct HomeView: View {
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.screenBlurEnabled) private var screenBlurEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue
    @AppStorage(PulseSettingsKeys.customHomeTitle) private var customHomeTitle: String = ""

    let onOpenSettings: () -> Void
    let onOpenImport: () -> Void
    let onOpenFolderPicker: () -> Void
    let onOpenOnThisDevice: () -> Void
    let onOpenLrcEditor: (Track) -> Void
    let onOpenDSP: () -> Void

    @State private var quickStartTracks: [Track] = []
    @State private var randomMix1: [Track] = []
    @State private var randomMix2: [Track] = []
    @Binding var navigationPath: [HomeRoute]

    private let twoColumns = [
        GridItem(.flexible(), spacing: 14),
        GridItem(.flexible(), spacing: 14)
    ]

    private let threeColumns = [
        GridItem(.flexible(), spacing: 14),
        GridItem(.flexible(), spacing: 14),
        GridItem(.flexible(), spacing: 14)
    ]

    private let fourColumns = [
        GridItem(.flexible(), spacing: 14),
        GridItem(.flexible(), spacing: 14),
        GridItem(.flexible(), spacing: 14),
        GridItem(.flexible(), spacing: 14)
    ]

    private var strings: PulseStrings {
        PulseStrings(languageCode)
    }

    private var headerTitle: String {
        let trimmed = customHomeTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? strings.tabHome : trimmed
    }

    private var bottomScrollPadding: CGFloat {
        playback.currentTrack != nil ? 154 : 95
    }

    var body: some View {
        PulseNavigationStack(path: $navigationPath) {
            ZStack(alignment: .top) {
                if screenBlurEnabled {
                    ScreenAmbientBackdropView(track: playback.currentTrack)
                } else {
                    PulseTheme.background(oled: oledModeEnabled)
                        .ignoresSafeArea()

                    if !oledModeEnabled {
                        RadialGradient(
                            colors: [
                                PulseTheme.accent.opacity(0.16),
                                PulseTheme.accent.opacity(0.05),
                                PulseTheme.background
                            ],
                            center: .top,
                            startRadius: 10,
                            endRadius: 420
                        )
                        .ignoresSafeArea()
                    } else {
                        RadialGradient(
                            colors: [
                                PulseTheme.accent.opacity(0.10),
                                Color.black
                            ],
                            center: .top,
                            startRadius: 10,
                            endRadius: 320
                        )
                        .ignoresSafeArea()
                    }
                }

                VStack(spacing: 0) {
                    PulseMainTopBar(
                        title: headerTitle,
                        strings: strings,
                        onRescan: { library.rescan() },
                        onOpenFolderPicker: onOpenFolderPicker,
                        onOpenImportFiles: onOpenImport,
                        onOpenSearch: { navigationPath.append(.search) },
                        showRescanAndAdd: false
                    )

                    GeometryReader { geo in
                        let isWide = geo.size.width >= 600
                        let forYouCols = isWide ? fourColumns : twoColumns
                        let recentCols = geo.size.width >= 840 ? fourColumns : (isWide ? threeColumns : twoColumns)

                        ScrollView {
                            VStack(alignment: .leading, spacing: 22) {
                                if library.isScanning {
                                    ScanProgressCardView(
                                        title: strings.scanningProgress,
                                        subtitle: library.scanProgress?.currentFileName,
                                        processedCount: library.scanProgress?.processedCount ?? 0,
                                        totalCount: library.scanProgress?.totalCount ?? 0
                                    )
                                }

                                if library.tracks.isEmpty {
                                    EmptyLibraryCard(
                                        strings: strings,
                                        oledModeEnabled: oledModeEnabled,
                                        onPickFolder: onOpenFolderPicker,
                                        onImport: onOpenImport,
                                        onOpenFiles: { library.openInFilesApp() }
                                    )
                                } else {
                                    // 1. Начать слушать / Quick Picks
                                    quickStartSection

                                    // 2. Для вас / For You (4 cards opening full playlist screen)
                                    forYouSection(columns: forYouCols)

                                    // 3. Любимые исполнители / Top Artists
                                    let artists = library.topArtistsList(maxCount: 12)
                                    if !artists.isEmpty {
                                        topArtistsSection(artists: artists)
                                    }

                                    // 4. Недавно добавленные / Recently Added
                                    recentlyAddedSection(columns: recentCols)
                                }
                            }
                            .padding(.horizontal, 16)
                            .padding(.top, 16)
                            .padding(.bottom, bottomScrollPadding)
                        }
                    }
                }
            }
            .pulseHideNavigationBar()
        } destination: { route in
                switch route {
                case .playlist(let title, let tracks):
                    OnThisDeviceView(
                        title: title,
                        tracks: tracks,
                        showSortPicker: false,
                        onOpenLrcEditor: onOpenLrcEditor,
                        onOpenDSP: onOpenDSP
                    )
                case .search:
                    HomeSearchView(
                        onOpenLrcEditor: onOpenLrcEditor,
                        onOpenDSP: onOpenDSP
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
                }
        }
        .onAppear {
            if quickStartTracks.isEmpty && !library.tracks.isEmpty {
                refreshCollections()
            }
        }
        .onChange(of: library.tracks.count) { _ in
            refreshCollections()
        }
    }

    private var quickStartSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(strings.quickStart)
                    .font(.system(size: 21, weight: .bold))
                    .foregroundColor(.white)
                Spacer()
                Button {
                    library.refreshQuickStartTracks()
                    quickStartTracks = library.cachedQuickStartTracks
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "shuffle")
                            .font(.system(size: 12, weight: .bold))
                        Text(strings.refresh)
                            .font(.system(size: 12.5, weight: .bold))
                    }
                    .foregroundColor(PulseTheme.accent)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(Color.white.opacity(0.08))
                    .clipShape(Capsule())
                }
            }

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 12) {
                    ForEach(quickStartTracks) { track in
                        let isNowPlaying = playback.currentTrack?.id == track.id && playback.isPlaying
                        QuickStartTrackCard(track: track, isNowPlaying: isNowPlaying) {
                            if playback.currentTrack?.id == track.id {
                                playback.togglePlayPause()
                            } else {
                                playback.playTrack(track, in: quickStartTracks)
                            }
                        }
                    }
                }
            }
        }
    }

    private func forYouSection(columns: [GridItem]) -> some View {
        let dailyTracks = library.dailyMixTracks
        let topArtist = library.topArtistMix
        let mix2 = library.cachedFreshMixTracks.isEmpty ? library.randomMixTracks(maxTracks: 15) : library.cachedFreshMixTracks
        let forgotten = library.cachedForgottenMixTracks

        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(strings.forYou)
                    .font(.system(size: 21, weight: .bold))
                    .foregroundColor(.white)
                Spacer()
                Button {
                    library.refreshHomeMixes()
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "shuffle")
                            .font(.system(size: 12, weight: .bold))
                        Text(strings.refresh)
                            .font(.system(size: 12.5, weight: .bold))
                    }
                    .foregroundColor(PulseTheme.accent)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(Color.white.opacity(0.08))
                    .clipShape(Capsule())
                }
            }

            LazyVGrid(columns: columns, spacing: 14) {
                ForYouCollageCard(
                    title: strings.yourDays,
                    subtitle: dailyTracks.isEmpty ? strings.forYouNotEnoughData : strings.yourDaysSub(library.totalPlayCount),
                    tracks: dailyTracks,
                    emptySystemImage: "waveform"
                ) {
                    navigationPath.append(.playlist(title: strings.yourDays, tracks: dailyTracks))
                }

                if let mix = topArtist {
                    let cardTitle = "\(strings.mixPrefix)\n\(mix.artist)"
                    let openTitle = "\(strings.mixPrefix) \(mix.artist)"
                    ForYouCollageCard(
                        title: cardTitle,
                        subtitle: strings.mixArtistSub(mix.artist, mix.totalPlays),
                        tracks: mix.tracks
                    ) {
                        navigationPath.append(.playlist(title: openTitle, tracks: mix.tracks))
                    }
                } else {
                    let fallback = mix2
                    let openTitle = strings.freshMix.replacingOccurrences(of: "\n", with: " ")
                    ForYouCollageCard(
                        title: strings.freshMix,
                        subtitle: strings.freshMixSub(fallback.count),
                        tracks: fallback
                    ) {
                        navigationPath.append(.playlist(title: openTitle, tracks: fallback))
                    }
                }

                let title2 = strings.freshMix.replacingOccurrences(of: "\n", with: " ")
                ForYouCollageCard(
                    title: strings.freshMix,
                    subtitle: strings.freshMixSub(mix2.count),
                    tracks: mix2
                ) {
                    navigationPath.append(.playlist(title: title2, tracks: mix2))
                }

                let forgottenTitle = strings.forgottenMix.replacingOccurrences(of: "\n", with: " ")
                ForYouCollageCard(
                    title: strings.forgottenMix,
                    subtitle: forgotten.isEmpty ? strings.forYouNotEnoughData : strings.forgottenMixSub,
                    tracks: forgotten,
                    emptySystemImage: "clock.arrow.circlepath"
                ) {
                    navigationPath.append(.playlist(title: forgottenTitle, tracks: forgotten))
                }
            }
        }
    }

    private func topArtistsSection(artists: [ArtistMix]) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(strings.topArtists)
                .font(.system(size: 21, weight: .bold))
                .foregroundColor(.white)

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 14) {
                    ForEach(artists) { artistMix in
                        TopArtistCircleCard(artistMix: artistMix) {
                            navigationPath.append(
                                .playlist(
                                    title: artistMix.artist,
                                    tracks: artistMix.tracks
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private func recentlyAddedSection(columns: [GridItem]) -> some View {
        let recent = Array(library.recentlyAddedTracks.prefix(8))
        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(strings.recentlyAdded)
                    .font(.system(size: 21, weight: .bold))
                    .foregroundColor(.white)
                Spacer()
                Button {
                    onOpenOnThisDevice()
                } label: {
                    HStack(spacing: 4) {
                        Text(strings.showAll)
                        Image(systemName: "chevron.right")
                            .font(.system(size: 12, weight: .semibold))
                    }
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(PulseTheme.secondaryText)
                }
            }

            LazyVGrid(columns: columns, spacing: 16) {
                ForEach(recent) { track in
                    let isNowPlaying = playback.currentTrack?.id == track.id && playback.isPlaying
                    RecentTrackCard(track: track, isNowPlaying: isNowPlaying) {
                        if playback.currentTrack?.id == track.id {
                            playback.togglePlayPause()
                        } else {
                            playback.playTrack(track, in: recent)
                        }
                    }
                }
            }
        }
    }

    private func refreshCollections() {
        if library.cachedQuickStartTracks.isEmpty {
            library.refreshQuickStartTracks()
        }
        quickStartTracks = library.cachedQuickStartTracks
    }
}

private struct TopArtistCircleCard: View {
    let artistMix: ArtistMix
    let onTap: () -> Void

    var body: some View {
        VStack(spacing: 8) {
            ArtworkImageView(
                track: artistMix.avatarTrack ?? artistMix.tracks.first,
                cornerRadius: 46,
                size: 92
            )
            .clipShape(Circle())

            Text(artistMix.artist)
                .font(.system(size: 13, weight: .bold))
                .foregroundColor(.white)
                .multilineTextAlignment(.center)
                .lineLimit(2)
        }
        .frame(width: 96)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }
}

private struct QuickStartTrackCard: View {
    let track: Track
    var isNowPlaying: Bool = false
    let onTap: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .bottomTrailing) {
                ArtworkImageView(track: track, cornerRadius: 12, size: 136)

                Circle()
                    .fill(Color.black.opacity(0.65))
                    .frame(width: 26, height: 26)
                    .overlay(
                        Image(systemName: isNowPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 10.5))
                            .foregroundColor(.white)
                            .offset(x: isNowPlaying ? 0 : 1)
                    )
                    .padding(7)
            }

            Text(track.title)
                .font(.system(size: 14, weight: .bold))
                .foregroundColor(.white)
                .lineLimit(1)

            Text(track.artist)
                .font(.system(size: 12.5, weight: .regular))
                .foregroundColor(PulseTheme.secondaryText)
                .lineLimit(1)
        }
        .frame(width: 136)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }
}

private struct ForYouCollageCard: View {
    let title: String
    let subtitle: String
    let tracks: [Track]
    var emptySystemImage: String = "music.note.list"
    let onTap: () -> Void

    var body: some View {
        let isEmpty = tracks.isEmpty
        return VStack(alignment: .leading, spacing: 8) {
            ZStack(alignment: .bottomLeading) {
                if isEmpty {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(
                            LinearGradient(
                                colors: [
                                    Color(red: 0.095, green: 0.095, blue: 0.12),
                                    Color(red: 0.055, green: 0.055, blue: 0.07)
                                ],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )
                        .aspectRatio(1.0, contentMode: .fit)
                        .overlay(
                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                .stroke(Color.white.opacity(0.08), lineWidth: 0.75)
                        )
                        .overlay(
                            Circle()
                                .fill(Color.white.opacity(0.05))
                                .frame(width: 44, height: 44)
                                .overlay(
                                    Image(systemName: emptySystemImage)
                                        .font(.system(size: 19, weight: .medium))
                                        .foregroundColor(.white.opacity(0.24))
                                )
                                .padding(.bottom, 26)
                        )
                } else {
                    VStack(spacing: 0) {
                        HStack(spacing: 0) {
                            ArtworkImageView(track: tracks.indices.contains(0) ? tracks[0] : nil, cornerRadius: 0)
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                            ArtworkImageView(track: tracks.indices.contains(1) ? tracks[1] : tracks.first, cornerRadius: 0)
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                        }
                        HStack(spacing: 0) {
                            ArtworkImageView(track: tracks.indices.contains(2) ? tracks[2] : tracks.first, cornerRadius: 0)
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                            ArtworkImageView(track: tracks.indices.contains(3) ? tracks[3] : tracks.first, cornerRadius: 0)
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                        }
                    }
                    .aspectRatio(1.0, contentMode: .fit)
                    .overlay(
                        LinearGradient(
                            colors: [.clear, .black.opacity(0.68)],
                            startPoint: .center,
                            endPoint: .bottom
                        )
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }

                Text(title)
                    .font(.system(size: 18, weight: .bold))
                    .foregroundColor(isEmpty ? .white.opacity(0.72) : .white)
                    .lineLimit(2)
                    .padding(12)
            }

            Text(subtitle)
                .font(.system(size: 12.5, weight: .regular))
                .foregroundColor(PulseTheme.secondaryText)
                .lineLimit(2)
        }
        .contentShape(Rectangle())
        .onTapGesture {
            if !isEmpty {
                onTap()
            }
        }
    }
}

private struct RecentTrackCard: View {
    let track: Track
    var isNowPlaying: Bool = false
    let onTap: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .bottomTrailing) {
                ArtworkImageView(track: track, cornerRadius: 14)
                    .aspectRatio(1.0, contentMode: .fit)

                Circle()
                    .fill(Color.black.opacity(0.65))
                    .frame(width: 30, height: 30)
                    .overlay(
                        Image(systemName: isNowPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 12))
                            .foregroundColor(.white)
                            .offset(x: isNowPlaying ? 0 : 1)
                    )
                    .padding(8)
            }

            Text(track.title)
                .font(.system(size: 14.5, weight: .bold))
                .foregroundColor(.white)
                .lineLimit(1)

            Text(track.artist)
                .font(.system(size: 13, weight: .regular))
                .foregroundColor(PulseTheme.secondaryText)
                .lineLimit(1)
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }
}

private struct EmptyLibraryCard: View {
    let strings: PulseStrings
    let oledModeEnabled: Bool
    let onPickFolder: () -> Void
    let onImport: () -> Void
    let onOpenFiles: () -> Void

    var body: some View {
        VStack(spacing: 14) {
            Image(systemName: "music.note.list")
                .font(.system(size: 44, weight: .light))
                .foregroundColor(PulseTheme.accent)

            Text(strings.emptyLibraryTitle)
                .font(.system(size: 20, weight: .bold))
                .foregroundColor(.white)

            Text(strings.emptyLibraryDesc)
                .font(.system(size: 14))
                .foregroundColor(PulseTheme.secondaryText)
                .multilineTextAlignment(.center)

            HStack(spacing: 10) {
                Button(action: onImport) {
                    Text(strings.importFile)
                        .font(.system(size: 14.5, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(PulseTheme.accent)
                        .clipShape(Capsule())
                }

                Button(action: onOpenFiles) {
                    Text(strings.openInFiles)
                        .font(.system(size: 14.5, weight: .bold))
                        .foregroundColor(PulseTheme.accent)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(PulseTheme.elevatedSurface(oled: oledModeEnabled))
                        .clipShape(Capsule())
                }
            }
        }
        .padding(24)
        .frame(maxWidth: .infinity)
        .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 18)
    }
}

private struct HomeSearchView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue

    let onOpenLrcEditor: (Track) -> Void
    let onOpenDSP: () -> Void

    @State private var query: String = ""

    private var strings: PulseStrings {
        PulseStrings(languageCode)
    }

    private var trimmedQuery: String {
        query.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var filteredTracks: [Track] {
        guard !trimmedQuery.isEmpty else { return library.tracks }
        return library.tracks.filter {
            $0.title.localizedCaseInsensitiveContains(trimmedQuery) ||
            $0.artist.localizedCaseInsensitiveContains(trimmedQuery) ||
            $0.album.localizedCaseInsensitiveContains(trimmedQuery) ||
            $0.fileName.localizedCaseInsensitiveContains(trimmedQuery)
        }
    }

    var body: some View {
        ZStack(alignment: .top) {
            PulseTheme.background(oled: oledModeEnabled)
                .ignoresSafeArea()

            VStack(spacing: 0) {
                HStack(spacing: 12) {
                    Button {
                        dismiss()
                    } label: {
                        Circle()
                            .fill(Color.white.opacity(0.12))
                            .frame(width: 36, height: 36)
                            .overlay(
                                Image(systemName: "chevron.left")
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundColor(.white)
                            )
                    }

                    Text(strings.searchTitle)
                        .font(.system(size: 24, weight: .bold))
                        .foregroundColor(.white)

                    Spacer()
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 12)

                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass")
                        .foregroundColor(PulseTheme.secondaryText)
                    TextField(strings.searchPlaceholder, text: $query)
                        .foregroundColor(.white)
                        .pulseDisableAutocorrection()
                    if !query.isEmpty {
                        Button {
                            query = ""
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundColor(PulseTheme.secondaryText)
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 12)
                .padding(.horizontal, 16)
                .padding(.bottom, 10)

                ScrollView {
                    LazyVStack(spacing: 0) {
                        if !trimmedQuery.isEmpty {
                            HStack {
                                Text(strings.foundCount(filteredTracks.count))
                                    .font(.system(size: 14, weight: .bold))
                                    .foregroundColor(PulseTheme.secondaryText)
                                Spacer()
                            }
                            .padding(.vertical, 6)
                        }

                        ForEach(filteredTracks) { track in
                            TrackRowView(
                                track: track,
                                onTap: { playback.playTrack(track, in: filteredTracks) },
                                onEditLyrics: { onOpenLrcEditor(track) },
                                onOpenDSP: onOpenDSP
                            )
                            Divider().background(PulseTheme.dividerColor).padding(.leading, 62)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, playback.currentTrack != nil ? 154 : 95)
                }
            }
        }
        .pulseHideNavigationBar()
    }
}
