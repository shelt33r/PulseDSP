import SwiftUI

struct LibraryFoldersView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue

    let onOpenFolderPicker: () -> Void
    let onSelectFolder: (FolderGroup) -> Void

    private var strings: PulseStrings {
        PulseStrings(languageCode)
    }

    var body: some View {
        let groups = library.folderGroups(strings: strings)

        ZStack(alignment: .top) {
            PulseTheme.background(oled: oledModeEnabled)
                .ignoresSafeArea()

            ScrollView {
                VStack(spacing: 14) {
                    if groups.isEmpty {
                        VStack(spacing: 12) {
                            Image(systemName: "folder.fill")
                                .font(.system(size: 40, weight: .light))
                                .foregroundColor(PulseTheme.accent)

                            Text(strings.noFoldersTitle)
                                .font(.system(size: 19, weight: .bold))
                                .foregroundColor(.white)

                            Text(strings.noFoldersDesc)
                                .font(.system(size: 14))
                                .foregroundColor(PulseTheme.secondaryText)
                                .multilineTextAlignment(.center)

                            Button(action: onOpenFolderPicker) {
                                Text(strings.addFolderAction)
                                    .font(.system(size: 14.5, weight: .bold))
                                    .foregroundColor(.white)
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 10)
                                    .background(PulseTheme.accent)
                                    .clipShape(Capsule())
                            }
                        }
                        .padding(24)
                        .frame(maxWidth: .infinity)
                        .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 18)
                    } else {
                        VStack(spacing: 0) {
                            ForEach(Array(groups.enumerated()), id: \.element.id) { index, group in
                                if index > 0 {
                                    Divider()
                                        .background(PulseTheme.dividerColor)
                                        .padding(.leading, 52)
                                }

                                Button {
                                    onSelectFolder(group)
                                } label: {
                                    HStack(spacing: 14) {
                                        Image(systemName: group.isImportedBucket ? "iphone" : "folder.fill")
                                            .font(.system(size: 18, weight: .semibold))
                                            .foregroundColor(PulseTheme.accent)
                                            .frame(width: 24)

                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(group.displayName)
                                                .font(.system(size: 16, weight: .bold))
                                                .foregroundColor(.white)
                                                .lineLimit(1)
                                            Text(strings.tracksCountShort(group.tracks.count))
                                                .font(.system(size: 13).monospacedDigit())
                                                .foregroundColor(PulseTheme.secondaryText)
                                        }

                                        Spacer()

                                        Image(systemName: "chevron.right")
                                            .font(.system(size: 13, weight: .semibold))
                                            .foregroundColor(PulseTheme.tertiaryText)
                                    }
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 12)
                                    .contentShape(Rectangle())
                                }
                            }
                        }
                        .pulseCardStyle(oled: oledModeEnabled, cornerRadius: 16)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 60)
                .padding(.bottom, playback.currentTrack != nil ? 154 : 95)
            }

            // Floating Top Bar matching Android LibraryFoldersScreen
            HStack {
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

                Spacer()

                Text(strings.folders)
                    .font(.system(size: 17, weight: .bold))
                    .foregroundColor(.white)

                Spacer()

                Button(action: onOpenFolderPicker) {
                    Circle()
                        .fill(Color.white.opacity(0.12))
                        .frame(width: 36, height: 36)
                        .overlay(
                            Image(systemName: "folder.badge.plus")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(PulseTheme.accent)
                        )
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 10)
            .padding(.bottom, 10)
        }
        .toolbar(.hidden, for: .navigationBar)
    }
}
