import SwiftUI

struct SettingsSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController
    @EnvironmentObject private var lyricsManager: LyricsManager

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.playlistOledModeEnabled) private var playlistOledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.playerBlurEnabled) private var playerBlurEnabled: Bool = true
    @AppStorage(PulseSettingsKeys.playerBackdropDarkness) private var playerBackdropDarkness: Double = 1.0
    @AppStorage(PulseSettingsKeys.playerBackdropBlurIntensity) private var playerBackdropBlurIntensity: Double = 0.67
    @AppStorage(PulseSettingsKeys.layoutMode) private var layoutModeRaw: String = PulseLayoutMode.auto.rawValue
    @AppStorage(PulseSettingsKeys.screenBlurEnabled) private var screenBlurEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.screenBlurStyle) private var screenBlurStyleRaw: String = ScreenBlurStyle.artwork.rawValue
    @AppStorage(PulseSettingsKeys.powerSavingModeEnabled) private var powerSavingModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.lyricsFontFamily) private var lyricsFontFamilyRaw: String = LyricsFontFamilyOption.default.rawValue
    @AppStorage(PulseSettingsKeys.lyricsFontSize) private var lyricsFontSize: Double = 27.0
    @AppStorage(PulseSettingsKeys.lyricsAlignment) private var lyricsAlignmentRaw: String = LyricsAlignmentOption.center.rawValue
    @AppStorage(PulseSettingsKeys.artworkCornerRadius) private var artworkCornerRadius: Double = 16.0
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue
    @AppStorage(PulseSettingsKeys.customHomeTitle) private var customHomeTitle: String = ""
    @AppStorage(PulseSettingsKeys.keepScreenOnPlayer) private var keepScreenOnPlayer: Bool = false
    @AppStorage(PulseSettingsKeys.keepScreenOnLyrics) private var keepScreenOnLyrics: Bool = false
    @AppStorage(PulseSettingsKeys.lyricsOnlineLrclibEnabled) private var lyricsOnlineLrclibEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.lyricsOnlineNeteaseEnabled) private var lyricsOnlineNeteaseEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.importExternalLrcEnabled) private var importExternalLrcEnabled: Bool = false

    @State private var appearanceExpanded: Bool = false
    @State private var displayExpanded: Bool = false
    @State private var libraryExpanded: Bool = false
    @State private var onlineLyricsExpanded: Bool = false
    @State private var engineExpanded: Bool = false
    @State private var replayGainExpanded: Bool = false
    @State private var aboutExpanded: Bool = false
    @State private var backupExpanded: Bool = false
    @State private var backupBannerMessage: String? = nil

    var onOpenFolderPicker: (() -> Void)? = nil
    var onOpenImportFiles: (() -> Void)? = nil

    private var strings: PulseStrings { PulseStrings(languageCode) }
    private var language: AppLanguage { AppLanguage.from(code: languageCode) }

    private var lyricsFontOption: LyricsFontFamilyOption {
        LyricsFontFamilyOption(rawValue: lyricsFontFamilyRaw) ?? .default
    }

    private var lyricsAlignmentOption: LyricsAlignmentOption {
        LyricsAlignmentOption(rawValue: lyricsAlignmentRaw) ?? .center
    }

    var body: some View {
        ZStack {
            PulseTheme.sheetBackground(oled: oledModeEnabled)
                .ignoresSafeArea()

            VStack(spacing: 0) {
                Capsule()
                    .fill(Color.white.opacity(0.28))
                    .frame(width: 40, height: 5)
                    .padding(.top, 10)

                HStack {
                    Text(strings.settingsTitle)
                        .font(.system(size: 20, weight: .bold))
                        .foregroundColor(.white)
                    Spacer()
                    Button(strings.done) {
                        dismiss()
                    }
                    .font(.system(size: 16, weight: .bold))
                    .foregroundColor(PulseTheme.accent)
                }
                .padding(.horizontal, 18)
                .padding(.top, 12)
                .padding(.bottom, 12)

                Divider()
                    .background(PulseTheme.dividerColor)

                ScrollView {
                    LazyVStack(spacing: 12) {
                        // 1. Оформление (Appearance)
                        ExpandableSettingsSection(
                            icon: "paintpalette.fill",
                            title: strings.settingsAppearance,
                            summary: "\(oledModeEnabled ? "OLED" : "Dark") · \(playerBlurEnabled ? "Blur" : "Flat") · \(Int(lyricsFontSize)) pt",
                            oledModeEnabled: oledModeEnabled,
                            isExpanded: $appearanceExpanded
                        ) {
                            VStack(spacing: 0) {
                                // Global OLED Mode
                                SettingsToggleRow(
                                    title: strings.settingsOledMode,
                                    subtitle: strings.settingsOledModeSub,
                                    isOn: $oledModeEnabled
                                )

                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                // Optional OLED Mode for Playlists / Folders
                                SettingsToggleRow(
                                    title: strings.settingsPlaylistOledMode,
                                    subtitle: strings.settingsPlaylistOledModeSub,
                                    isOn: $playlistOledModeEnabled
                                )

                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                // Independent Player Blur
                                SettingsToggleRow(
                                    title: strings.settingsPlayerBlur,
                                    subtitle: strings.settingsPlayerBlurSub,
                                    isOn: $playerBlurEnabled
                                )

                                if playerBlurEnabled {
                                    Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                    VStack(alignment: .leading, spacing: 6) {
                                        HStack {
                                            Text(strings.settingsBackdropDarkness)
                                                .font(.system(size: 15, weight: .bold))
                                                .foregroundColor(.white)
                                            Spacer()
                                            Text("\(Int((playerBackdropDarkness * 100).rounded()))%")
                                                .font(.system(size: 13, weight: .semibold).monospacedDigit())
                                                .foregroundColor(.white.opacity(0.65))
                                        }
                                        Slider(value: $playerBackdropDarkness, in: 0.0...2.5, step: 0.05)
                                            .tint(PulseTheme.accent)
                                    }
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 12)

                                    Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                    VStack(alignment: .leading, spacing: 6) {
                                        HStack {
                                            Text(strings.settingsBlurIntensity)
                                                .font(.system(size: 15, weight: .bold))
                                                .foregroundColor(.white)
                                            Spacer()
                                            Text("\(Int((playerBackdropBlurIntensity * 100).rounded()))%")
                                                .font(.system(size: 13, weight: .semibold).monospacedDigit())
                                                .foregroundColor(.white.opacity(0.65))
                                        }
                                        Slider(value: $playerBackdropBlurIntensity, in: 0.0...1.0, step: 0.05)
                                            .tint(PulseTheme.accent)
                                    }
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 12)
                                }

                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                VStack(alignment: .leading, spacing: 8) {
                                    Text(strings.settingsLayoutMode)
                                        .font(.system(size: 15, weight: .bold))
                                        .foregroundColor(.white)
                                    HStack(spacing: 4) {
                                        ForEach(PulseLayoutMode.allCases) { mode in
                                            let selected = (layoutModeRaw == mode.rawValue)
                                            Button {
                                                layoutModeRaw = mode.rawValue
                                            } label: {
                                                Text(mode.title(lang: language))
                                                    .font(.system(size: 13, weight: selected ? .bold : .medium))
                                                    .foregroundColor(selected ? .white : .white.opacity(0.7))
                                                    .frame(maxWidth: .infinity)
                                                    .padding(.vertical, 8)
                                                    .background(selected ? PulseTheme.accent : Color.clear)
                                                    .cornerRadius(9)
                                            }
                                        }
                                    }
                                    .padding(4)
                                    .background(Color.white.opacity(0.06))
                                    .cornerRadius(12)
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)

                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                // Static Blurred Backdrop behind screens
                                SettingsToggleRow(
                                    title: strings.settingsScreenBlur,
                                    subtitle: strings.settingsScreenBlurSub,
                                    isOn: $screenBlurEnabled
                                )

                                if screenBlurEnabled {
                                    Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                    VStack(alignment: .leading, spacing: 8) {
                                        Text(strings.settingsScreenBlurStyle)
                                            .font(.system(size: 15, weight: .bold))
                                            .foregroundColor(.white)

                                        Picker(strings.settingsScreenBlurStyle, selection: $screenBlurStyleRaw) {
                                            ForEach(ScreenBlurStyle.allCases) { opt in
                                                Text(opt.title(lang: language)).tag(opt.rawValue)
                                            }
                                        }
                                        .pickerStyle(.segmented)
                                    }
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 12)
                                }

                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                // Artwork Corners (16 vs 0)
                                VStack(alignment: .leading, spacing: 8) {
                                    Text(strings.settingsArtworkCorners)
                                        .font(.system(size: 15, weight: .bold))
                                        .foregroundColor(.white)

                                    Picker(strings.settingsArtworkCorners, selection: $artworkCornerRadius) {
                                        ForEach(ArtworkCornerOption.allCases) { opt in
                                            Text(opt.title(lang: language)).tag(opt.rawValue)
                                        }
                                    }
                                    .pickerStyle(.segmented)
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)

                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                // Lyrics Font Design (built-in iOS SF Pro designs only)
                                HStack(alignment: .center, spacing: 12) {
                                    Text(strings.settingsLyricsFont)
                                        .font(.system(size: 15, weight: .bold))
                                        .foregroundColor(.white)
                                        .lineLimit(1)
                                        .layoutPriority(1)
                                    Spacer(minLength: 8)
                                    Menu {
                                        ForEach(LyricsFontFamilyOption.allCases) { opt in
                                            Button {
                                                lyricsFontFamilyRaw = opt.rawValue
                                            } label: {
                                                if opt.rawValue == lyricsFontFamilyRaw {
                                                    Label(opt.title(lang: language), systemImage: "checkmark")
                                                } else {
                                                    Text(opt.title(lang: language))
                                                }
                                            }
                                        }
                                    } label: {
                                        HStack(spacing: 5) {
                                            Text(lyricsFontOption.shortTitle(lang: language))
                                                .font(.system(size: 14, weight: .semibold))
                                                .lineLimit(1)
                                                .minimumScaleFactor(0.85)
                                            Image(systemName: "chevron.up.chevron.down")
                                                .font(.system(size: 11, weight: .semibold))
                                        }
                                        .foregroundColor(PulseTheme.accent)
                                        .padding(.vertical, 6)
                                        .padding(.horizontal, 10)
                                        .background(PulseTheme.accent.opacity(0.12))
                                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                                    }
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 10)

                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                // Lyrics Font Size (14 - 32 pt)
                                VStack(spacing: 6) {
                                    HStack {
                                        Text(strings.settingsLyricsFontSize)
                                            .font(.system(size: 15, weight: .bold))
                                            .foregroundColor(.white)
                                        Spacer()
                                        Text("\(Int(lyricsFontSize)) pt")
                                            .font(.system(size: 14, weight: .semibold).monospacedDigit())
                                            .foregroundColor(PulseTheme.secondaryText)
                                    }
                                    Slider(value: $lyricsFontSize, in: 14...36, step: 1)
                                        .tint(PulseTheme.accent)
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)

                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                // Lyrics Alignment (leading / center)
                                VStack(alignment: .leading, spacing: 8) {
                                    Text(strings.settingsLyricsAlignment)
                                        .font(.system(size: 15, weight: .bold))
                                        .foregroundColor(.white)

                                    Picker(strings.settingsLyricsAlignment, selection: $lyricsAlignmentRaw) {
                                        ForEach(LyricsAlignmentOption.allCases) { opt in
                                            Text(opt.title(lang: language)).tag(opt.rawValue)
                                        }
                                    }
                                    .pickerStyle(.segmented)
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)

                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                // Interface Language (RU / EN)
                                HStack {
                                    Image(systemName: "globe")
                                        .foregroundColor(PulseTheme.accent)
                                        .font(.system(size: 17))
                                    Text(strings.settingsLanguage)
                                        .font(.system(size: 15, weight: .bold))
                                        .foregroundColor(.white)
                                    Spacer()
                                    HStack(spacing: 4) {
                                        ForEach(AppLanguage.allCases) { lang in
                                            let selected = lang == language
                                            Button {
                                                languageCode = lang.rawValue
                                            } label: {
                                                Text(lang.rawValue.uppercased())
                                                    .font(.system(size: 12.5, weight: .bold))
                                                    .foregroundColor(selected ? .white : PulseTheme.secondaryText)
                                                    .padding(.horizontal, 12)
                                                    .padding(.vertical, 5)
                                                    .background(selected ? PulseTheme.accent : Color.clear)
                                                    .clipShape(Capsule())
                                            }
                                        }
                                    }
                                    .padding(3)
                                    .background(Color.white.opacity(0.08))
                                    .clipShape(Capsule())
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)

                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                // Custom Home Title
                                VStack(alignment: .leading, spacing: 8) {
                                    HStack {
                                        Text(strings.settingsHomeTitle)
                                            .font(.system(size: 15, weight: .bold))
                                            .foregroundColor(.white)
                                        Spacer()
                                        if !customHomeTitle.isEmpty {
                                            Button(strings.reset) {
                                                customHomeTitle = ""
                                            }
                                            .font(.system(size: 13, weight: .bold))
                                            .foregroundColor(PulseTheme.accent)
                                        }
                                    }
                                    TextField(strings.settingsHomeTitleHint, text: Binding(
                                        get: { customHomeTitle },
                                        set: { customHomeTitle = String($0.prefix(32)) }
                                    ))
                                    .font(.system(size: 15, weight: .bold))
                                    .foregroundColor(.white)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 10)
                                    .background(Color.white.opacity(0.07))
                                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)
                            }
                        }

                        // 2. Экран и питание (Keep Screen On + Power Saving Mode)
                        let displaySummary: String = {
                            var parts: [String] = []
                            if powerSavingModeEnabled {
                                parts.append(strings.isEnglish ? "Power Save" : "Эконом.")
                            }
                            if keepScreenOnPlayer && keepScreenOnLyrics {
                                parts.append(strings.isEnglish ? "Player & Lyrics" : "Плеер и Текст")
                            } else if keepScreenOnPlayer {
                                parts.append(strings.isEnglish ? "Player" : "Плеер")
                            } else if keepScreenOnLyrics {
                                parts.append(strings.isEnglish ? "Lyrics" : "Текст песни")
                            }
                            return parts.isEmpty ? (strings.isEnglish ? "Off" : "Выкл.") : parts.joined(separator: " · ")
                        }()

                        ExpandableSettingsSection(
                            icon: "iphone.radiowaves.left.and.right",
                            title: strings.settingsDisplay,
                            summary: displaySummary,
                            oledModeEnabled: oledModeEnabled,
                            isExpanded: $displayExpanded
                        ) {
                            VStack(spacing: 0) {
                                SettingsToggleRow(
                                    title: strings.settingsPowerSaving,
                                    subtitle: strings.settingsPowerSavingSub,
                                    isOn: $powerSavingModeEnabled
                                )
                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)
                                SettingsToggleRow(
                                    title: strings.keepScreenOnPlayer,
                                    subtitle: strings.keepScreenOnPlayerSub,
                                    isOn: $keepScreenOnPlayer
                                )
                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)
                                SettingsToggleRow(
                                    title: strings.keepScreenOnLyrics,
                                    subtitle: strings.keepScreenOnLyricsSub,
                                    isOn: $keepScreenOnLyrics
                                )
                            }
                        }

                        // 3. Медиатека и папки
                        ExpandableSettingsSection(
                            icon: "folder.fill",
                            title: strings.settingsLibraryAndFolders,
                            summary: "\(library.tracks.count)",
                            oledModeEnabled: oledModeEnabled,
                            isExpanded: $libraryExpanded
                        ) {
                            VStack(spacing: 0) {
                                if let onOpenFolderPicker = onOpenFolderPicker {
                                    SettingsActionRow(
                                        icon: "folder.badge.plus",
                                        title: strings.importFolderMenu,
                                        color: PulseTheme.accent,
                                        action: onOpenFolderPicker
                                    )
                                    Divider().background(PulseTheme.dividerColor).padding(.leading, 48)
                                }

                                if let onOpenImportFiles = onOpenImportFiles {
                                    SettingsActionRow(
                                        icon: "plus.circle",
                                        title: strings.importFilesMenu,
                                        color: PulseTheme.accent,
                                        action: onOpenImportFiles
                                    )
                                    Divider().background(PulseTheme.dividerColor).padding(.leading, 48)
                                }

                                SettingsToggleRow(
                                    title: strings.importExternalLrcTitle,
                                    subtitle: strings.importExternalLrcSub,
                                    isOn: $importExternalLrcEnabled
                                )
                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                SettingsActionRow(
                                    icon: "folder",
                                    title: strings.openFolderInFiles,
                                    color: PulseTheme.accent,
                                    action: { library.openInFilesApp() }
                                )
                                Divider().background(PulseTheme.dividerColor).padding(.leading, 48)

                                SettingsActionRow(
                                    icon: "arrow.clockwise",
                                    title: strings.rescanLibrary,
                                    color: .white,
                                    action: { library.rescan() }
                                )
                                Divider().background(PulseTheme.dividerColor).padding(.leading, 48)

                                SettingsActionRow(
                                    icon: "trash",
                                    title: strings.clearArtworkCache,
                                    color: Color(red: 248/255, green: 113/255, blue: 113/255),
                                    action: { library.clearArtworkCache() }
                                )
                            }
                        }

                        // 4. Онлайн-поиск текстов (опционально, выкл. по умолчанию)
                        let onlineLyricsSummary: String = {
                            var active: [String] = []
                            if lyricsOnlineLrclibEnabled { active.append("LRCLIB") }
                            if lyricsOnlineNeteaseEnabled { active.append("NetEase") }
                            return active.isEmpty ? strings.settingsOnlineLyricsOffSummary : active.joined(separator: " · ")
                        }()

                        ExpandableSettingsSection(
                            icon: "quote.bubble.fill",
                            title: strings.settingsOnlineLyrics,
                            summary: onlineLyricsSummary,
                            oledModeEnabled: oledModeEnabled,
                            isExpanded: $onlineLyricsExpanded
                        ) {
                            VStack(spacing: 0) {
                                SettingsToggleRow(
                                    title: strings.lyricsSourceLrclib,
                                    subtitle: strings.lyricsSourceLrclibSub,
                                    isOn: $lyricsOnlineLrclibEnabled
                                )
                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)
                                SettingsToggleRow(
                                    title: strings.lyricsSourceNetease,
                                    subtitle: strings.lyricsSourceNeteaseSub,
                                    isOn: $lyricsOnlineNeteaseEnabled
                                )
                            }
                        }
                        .onChange(of: lyricsOnlineLrclibEnabled) { enabled in
                            if enabled {
                                lyricsManager.clearNotFoundCacheAndReload(for: playback.currentTrack)
                            }
                        }
                        .onChange(of: lyricsOnlineNeteaseEnabled) { enabled in
                            if enabled {
                                lyricsManager.clearNotFoundCacheAndReload(for: playback.currentTrack)
                            }
                        }

                        // 4.5 ReplayGain 2.0 (только в Настройках, нормализация до компрессора)
                        ReplayGainSettingsSection(
                            replayGain: playback.replayGainManager,
                            tracks: library.tracks,
                            strings: strings,
                            oledModeEnabled: oledModeEnabled,
                            isExpanded: $replayGainExpanded
                        )

                        // 5. Аудиодвижок
                        ExpandableSettingsSection(
                            icon: "slider.horizontal.3",
                            title: strings.settingsAudioEngine,
                            summary: "\(Int(playback.hardwareSampleRate)) Hz · \(String(format: "%.1f", playback.actualIOBufferMs)) ms",
                            oledModeEnabled: oledModeEnabled,
                            isExpanded: $engineExpanded
                        ) {
                            VStack(spacing: 0) {
                                infoRow(strings.engineLabel, "AudioUnit RemoteIO + ExtAudioFile")
                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)
                                infoRow(strings.outputRateLabel, "\(Int(playback.hardwareSampleRate)) Hz")
                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)
                                infoRow(
                                    strings.ioBufferLabel,
                                    String(format: "%.1f %@", playback.actualIOBufferMs, strings.isEnglish ? "ms" : "мс")
                                )
                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)
                                infoRow("AUv3 RoughRider3", auv3Label)
                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)
                                infoRow(strings.tracksInDbLabel, "\(library.tracks.count)")
                            }
                        }

                        // 5. Резервная копия (JSON Export / Import)
                        ExpandableSettingsSection(
                            icon: "square.and.arrow.up.on.square",
                            title: strings.settingsBackupSection,
                            summary: "JSON",
                            oledModeEnabled: oledModeEnabled,
                            isExpanded: $backupExpanded
                        ) {
                            VStack(spacing: 0) {
                                Button {
                                    exportSettingsBackup()
                                } label: {
                                    HStack {
                                        Text(strings.settingsExportJson)
                                            .font(.system(size: 15, weight: .semibold))
                                            .foregroundColor(.white)
                                        Spacer()
                                        Image(systemName: "square.and.arrow.up")
                                            .font(.system(size: 14, weight: .semibold))
                                            .foregroundColor(PulseTheme.accent)
                                    }
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 13)
                                    .contentShape(Rectangle())
                                }

                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)

                                Button {
                                    DocumentPickerPresenter.shared.presentJsonFilePicker { url in
                                        importSettingsBackup(from: url)
                                    }
                                } label: {
                                    HStack {
                                        Text(strings.settingsImportJson)
                                            .font(.system(size: 15, weight: .semibold))
                                            .foregroundColor(.white)
                                        Spacer()
                                        Image(systemName: "square.and.arrow.down")
                                            .font(.system(size: 14, weight: .semibold))
                                            .foregroundColor(PulseTheme.accent)
                                    }
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 13)
                                    .contentShape(Rectangle())
                                }
                            }
                        }

                        // 6. О приложении
                        ExpandableSettingsSection(
                            icon: "info.circle.fill",
                            title: strings.settingsAbout,
                            summary: appShortVersion,
                            oledModeEnabled: oledModeEnabled,
                            isExpanded: $aboutExpanded
                        ) {
                            VStack(spacing: 0) {
                                infoRow(strings.versionLabel, appVersionLabel)
                                Divider().background(PulseTheme.dividerColor).padding(.leading, 16)
                                infoRow("Bundle ID", "dev.shelt33r.PulseDSP")
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 14)
                    .padding(.bottom, 28)
                }
            }

            if let msg = backupBannerMessage {
                VStack {
                    Text(msg)
                        .font(.system(size: 13.5, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(PulseTheme.accent)
                        .clipShape(Capsule())
                        .padding(.top, 18)
                    Spacer()
                }
                .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
    }

    private struct PulseDSPBackup: Codable {
        struct AppBackupSettings: Codable {
            let oledModeEnabled: Bool
            let playlistOledModeEnabled: Bool
            let playerBlurEnabled: Bool
            let playerBackdropDarkness: Double
            let playerBackdropBlurIntensity: Double?
            let layoutMode: String?
            let screenBlurEnabled: Bool?
            let screenBlurStyle: String?
            let powerSavingModeEnabled: Bool
            let language: String
            let importExternalLrcEnabled: Bool
            let keepScreenOnPlayer: Bool
            let keepScreenOnLyrics: Bool
            let lyricsOnlineLrclibEnabled: Bool
            let lyricsOnlineNeteaseEnabled: Bool
        }

        let version: Int
        let exportedAt: String
        let dspSettings: DSPSettings
        let appSettings: AppBackupSettings
        let lyricsOffsets: [String: Int]
    }

    private func exportSettingsBackup() {
        let formatter = ISO8601DateFormatter()
        let backup = PulseDSPBackup(
            version: 1,
            exportedAt: formatter.string(from: Date()),
            dspSettings: playback.dspSettings,
            appSettings: PulseDSPBackup.AppBackupSettings(
                oledModeEnabled: oledModeEnabled,
                playlistOledModeEnabled: playlistOledModeEnabled,
                playerBlurEnabled: playerBlurEnabled,
                playerBackdropDarkness: playerBackdropDarkness,
                playerBackdropBlurIntensity: playerBackdropBlurIntensity,
                layoutMode: layoutModeRaw,
                screenBlurEnabled: screenBlurEnabled,
                screenBlurStyle: screenBlurStyleRaw,
                powerSavingModeEnabled: powerSavingModeEnabled,
                language: languageCode,
                importExternalLrcEnabled: UserDefaults.standard.bool(forKey: PulseSettingsKeys.importExternalLrcEnabled),
                keepScreenOnPlayer: keepScreenOnPlayer,
                keepScreenOnLyrics: keepScreenOnLyrics,
                lyricsOnlineLrclibEnabled: lyricsOnlineLrclibEnabled,
                lyricsOnlineNeteaseEnabled: lyricsOnlineNeteaseEnabled
            ),
            lyricsOffsets: lyricsManager.lyricsOffsets
        )

        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        guard let data = try? encoder.encode(backup) else { return }

        let tempURL = FileManager.default.temporaryDirectory.appendingPathComponent("PulseDSP_Settings.json")
        do {
            try data.write(to: tempURL, options: .atomic)
            DocumentPickerPresenter.shared.presentShareSheet(for: tempURL)
        } catch {
            showBackupBanner(strings.settingsImportFailed)
        }
    }

    private func importSettingsBackup(from url: URL) {
        let accessed = url.startAccessingSecurityScopedResource()
        defer {
            if accessed {
                url.stopAccessingSecurityScopedResource()
            }
        }
        guard let data = try? Data(contentsOf: url),
              let backup = try? JSONDecoder().decode(PulseDSPBackup.self, from: data) else {
            showBackupBanner(strings.settingsImportFailed)
            return
        }

        playback.dspSettings = backup.dspSettings
        oledModeEnabled = backup.appSettings.oledModeEnabled
        playlistOledModeEnabled = backup.appSettings.playlistOledModeEnabled
        playerBlurEnabled = backup.appSettings.playerBlurEnabled
        playerBackdropDarkness = backup.appSettings.playerBackdropDarkness
        if let bi = backup.appSettings.playerBackdropBlurIntensity {
            playerBackdropBlurIntensity = max(0.0, min(1.0, bi))
        }
        if let lm = backup.appSettings.layoutMode, let parsed = PulseLayoutMode(rawValue: lm) {
            layoutModeRaw = parsed.rawValue
        }
        if let sb = backup.appSettings.screenBlurEnabled {
            screenBlurEnabled = sb
        }
        if let sbs = backup.appSettings.screenBlurStyle {
            screenBlurStyleRaw = ScreenBlurStyle(rawValue: sbs)?.rawValue ?? ScreenBlurStyle.artwork.rawValue
        }
        powerSavingModeEnabled = backup.appSettings.powerSavingModeEnabled
        languageCode = backup.appSettings.language
        UserDefaults.standard.set(backup.appSettings.importExternalLrcEnabled, forKey: PulseSettingsKeys.importExternalLrcEnabled)
        keepScreenOnPlayer = backup.appSettings.keepScreenOnPlayer
        keepScreenOnLyrics = backup.appSettings.keepScreenOnLyrics
        lyricsOnlineLrclibEnabled = backup.appSettings.lyricsOnlineLrclibEnabled
        lyricsOnlineNeteaseEnabled = backup.appSettings.lyricsOnlineNeteaseEnabled
        lyricsManager.replaceAllOffsets(backup.lyricsOffsets)
        showBackupBanner(strings.settingsImportSuccess)
    }

    private func showBackupBanner(_ message: String) {
        withAnimation(.easeInOut(duration: 0.2)) {
            backupBannerMessage = message
        }
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 2_500_000_000)
            withAnimation(.easeInOut(duration: 0.2)) {
                if backupBannerMessage == message {
                    backupBannerMessage = nil
                }
            }
        }
    }

    private var appShortVersion: String {
        let info = Bundle.main.infoDictionary
        return (info?["PulseDSPDisplayVersion"] as? String)
            .flatMap { $0.isEmpty ? nil : $0 }
            ?? (info?["CFBundleShortVersionString"] as? String)
            ?? "1.0.0-local"
    }

    private var appVersionLabel: String {
        let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
        return "PulseDSP \(appShortVersion) (\(build))"
    }

    private var auv3Label: String {
        switch playback.auv3Status {
        case .available:    return strings.isEnglish ? "Installed (AUv3)" : "Установлен (AUv3)"
        case .notInstalled: return strings.isEnglish ? "Not installed (Fallback C++)" : "Не установлен (Fallback C++)"
        case .loadFailed:   return strings.isEnglish ? "Load error (Fallback C++)" : "Ошибка загрузки (Fallback C++)"
        case .notChecked:   return strings.isEnglish ? "Checking..." : "Проверка..."
        @unknown default:   return strings.isEnglish ? "Unknown" : "Неизвестно"
        }
    }

    private func infoRow(_ title: String, _ value: String) -> some View {
        HStack {
            Text(title)
                .font(.system(size: 15, weight: .bold))
                .foregroundColor(.white)
            Spacer()
            Text(value)
                .font(.system(size: 13.5, weight: .medium).monospacedDigit())
                .foregroundColor(PulseTheme.secondaryText)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 13)
    }
}

private struct ExpandableSettingsSection<Content: View>: View {
    let icon: String
    let title: String
    let summary: String
    let oledModeEnabled: Bool
    @Binding var isExpanded: Bool
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(spacing: 0) {
            Button {
                withAnimation(.easeInOut(duration: 0.2)) {
                    isExpanded.toggle()
                }
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: icon)
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundColor(PulseTheme.accent)
                        .frame(width: 22)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(title)
                            .font(.system(size: 15.5, weight: .bold))
                            .foregroundColor(.white)
                            .lineLimit(1)
                        if !isExpanded && !summary.isEmpty {
                            Text(summary)
                                .font(.system(size: 12.5).monospacedDigit())
                                .foregroundColor(PulseTheme.secondaryText)
                                .lineLimit(1)
                        }
                    }

                    Spacer()

                    Image(systemName: "chevron.down")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(PulseTheme.secondaryText)
                        .rotationEffect(.degrees(isExpanded ? 180 : 0))
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)
                .contentShape(Rectangle())
            }

            if isExpanded {
                Divider().background(PulseTheme.dividerColor)
                content()
            }
        }
        .pulseCardStyle(
            oled: oledModeEnabled,
            cornerRadius: 16,
            surface: PulseTheme.settingsCardSurface(oled: oledModeEnabled)
        )
    }
}

private struct SettingsToggleRow: View {
    let title: String
    let subtitle: String
    @Binding var isOn: Bool

    var body: some View {
        Toggle(isOn: $isOn) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 15, weight: .bold))
                    .foregroundColor(.white)
                Text(subtitle)
                    .font(.system(size: 12.5))
                    .foregroundColor(PulseTheme.secondaryText)
            }
        }
        .tint(PulseTheme.accent)
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
    }
}

private struct SettingsActionRow: View {
    let icon: String
    let title: String
    let color: Color
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: icon)
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundColor(color)
                    .frame(width: 20)
                Text(title)
                    .font(.system(size: 15, weight: .bold))
                    .foregroundColor(color)
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 14)
            .contentShape(Rectangle())
        }
    }
}

private struct ReplayGainSettingsSection: View {
    @EnvironmentObject private var playback: PlaybackController
    @ObservedObject var replayGain: ReplayGainManager
    let tracks: [Track]
    let strings: PulseStrings
    let oledModeEnabled: Bool
    @Binding var isExpanded: Bool
    @State private var showClearConfirm = false

    var body: some View {
        ExpandableSettingsSection(
            icon: "waveform.path.ecg",
            title: "ReplayGain 2.0",
            summary: {
                if replayGain.isScanning, let p = replayGain.scanProgress {
                    return "\(p.processedCount)/\(p.totalCount)"
                }
                return playback.dspSettings.replayGainMode.localizedTitle(isEnglish: strings.isEnglish)
            }(),
            oledModeEnabled: oledModeEnabled,
            isExpanded: $isExpanded
        ) {
            VStack(alignment: .leading, spacing: 12) {
                Picker("", selection: $playback.dspSettings.replayGainMode) {
                    ForEach(ReplayGainMode.allCases) { mode in
                        Text(mode.localizedTitle(isEnglish: strings.isEnglish)).tag(mode)
                    }
                }
                .pickerStyle(.segmented)

                VStack(spacing: 6) {
                    HStack {
                        Text(strings.isEnglish ? "Preamp" : "Предусиление")
                            .font(.system(size: 14, weight: .medium))
                            .foregroundColor(.white)
                        Spacer()
                        Text(String(format: "%+.1f dB", playback.dspSettings.replayGainPreampDb))
                            .font(.system(size: 14, weight: .bold).monospacedDigit())
                            .foregroundColor(PulseTheme.accent)
                    }
                    Slider(
                        value: Binding(
                            get: { Double(playback.dspSettings.replayGainPreampDb) },
                            set: { val in
                                let snapped = (val * 2.0).rounded() / 2.0
                                playback.dspSettings.replayGainPreampDb = Float(min(12.0, max(-12.0, snapped)))
                            }
                        ),
                        in: -12.0...12.0
                    )
                    .tint(PulseTheme.accent)
                }

                Text(strings.isEnglish
                     ? "Normalized to -14 LUFS before the compressor. Analyzed: \(replayGain.records.count)/\(tracks.count). Never modifies audio files."
                     : "Нормализация к -14 LUFS до компрессора. Проанализировано: \(replayGain.records.count)/\(tracks.count). Файлы не изменяются.")
                    .font(.system(size: 12))
                    .foregroundColor(PulseTheme.secondaryText)

                if replayGain.isScanning {
                    if let p = replayGain.scanProgress {
                        Text("\(p.processedCount)/\(p.totalCount) · \(p.currentFileName)")
                            .font(.system(size: 12).monospacedDigit())
                            .foregroundColor(.white.opacity(0.8))
                            .lineLimit(1)
                    }
                    Button {
                        replayGain.cancelScan()
                    } label: {
                        Text(strings.isEnglish ? "Cancel scan" : "Отменить сканирование")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(Color.white.opacity(0.12))
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                } else {
                    Button {
                        replayGain.startScan(tracks: tracks)
                    } label: {
                        Text(strings.isEnglish ? "Scan loudness" : "Сканировать громкость")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(PulseTheme.accent)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                    .disabled(tracks.isEmpty)

                    let hasMeasured = replayGain.records.values.contains { $0.trackGainTagDb == nil && $0.albumGainTagDb == nil }
                    if hasMeasured {
                        Button {
                            showClearConfirm = true
                        } label: {
                            Text(strings.isEnglish ? "Clear measured data" : "Очистить измеренные")
                                .font(.system(size: 13.5, weight: .medium))
                                .foregroundColor(Color(red: 1.0, green: 0.27, blue: 0.23).opacity(0.9))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 4)
                        }
                        .confirmationDialog(
                            strings.isEnglish
                                ? "Delete measured ReplayGain values? Embedded tags and audio files are not affected."
                                : "Удалить измеренные данные ReplayGain? Встроенные теги и аудиофайлы не затронуты.",
                            isPresented: $showClearConfirm,
                            titleVisibility: .visible
                        ) {
                            Button(strings.isEnglish ? "Clear measured" : "Очистить измеренные", role: .destructive) {
                                replayGain.clearMeasured()
                                playback.applyCurrentReplayGain()
                            }
                            Button(strings.cancel, role: .cancel) {}
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
        }
    }
}
