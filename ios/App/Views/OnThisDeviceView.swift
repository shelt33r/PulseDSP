import SwiftUI

struct OnThisDeviceView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.playlistOledModeEnabled) private var playlistOledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue

    let title: String
    let tracks: [Track]
    let showSortPicker: Bool
    var artworkTrack: Track? = nil
    let onOpenLrcEditor: (Track) -> Void
    let onOpenDSP: () -> Void

    private var strings: PulseStrings {
        PulseStrings(languageCode)
    }

    private var language: AppLanguage {
        AppLanguage.from(code: languageCode)
    }

    private var summaryText: String {
        let totalSec = Int(tracks.reduce(0) { $0 + $1.duration })
        let hours = totalSec / 3600
        let mins = (totalSec % 3600) / 60
        return strings.collectionSummary(tracks.count, hours, mins)
    }

    var body: some View {
        let bgColor = playlistOledModeEnabled ? Color.black : PulseTheme.background(oled: oledModeEnabled)

        GeometryReader { outerGeo in
            let topInset = outerGeo.safeAreaInsets.top

            ZStack(alignment: .top) {
                bgColor.ignoresSafeArea()

                ScrollView {
                    VStack(spacing: 0) {
                        // Hero header with blurred backdrop fading smoothly into solid background
                        VStack(spacing: 16) {
                            ArtworkImageView(track: artworkTrack ?? tracks.first, cornerRadius: 14, size: 190)
                                .shadow(color: .black.opacity(0.5), radius: 18, y: 8)
                                .padding(.top, topInset + 56)

                        VStack(spacing: 4) {
                            Text(title)
                                .font(.system(size: 22, weight: .bold))
                                .foregroundColor(.white)
                                .multilineTextAlignment(.center)
                            Text(summaryText)
                                .font(.system(size: 13, weight: .medium).monospacedDigit())
                                .foregroundColor(PulseTheme.secondaryText)
                        }

                        HStack(spacing: 12) {
                            Button {
                                if let first = tracks.first {
                                    playback.playTrack(first, in: tracks, startShuffled: false)
                                }
                            } label: {
                                HStack(spacing: 8) {
                                    Image(systemName: "play.fill")
                                        .font(.system(size: 15))
                                    Text(strings.play)
                                        .font(.system(size: 15, weight: .bold))
                                }
                                .foregroundColor(PulseTheme.accent)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .background(oledModeEnabled ? Color.black : PulseTheme.cardSurface.opacity(0.9))
                                .clipShape(Capsule())
                                .overlay(
                                    Capsule()
                                        .stroke(oledModeEnabled ? PulseTheme.oledBorderColor : .clear, lineWidth: 0.5)
                                )
                            }

                            Button {
                                if let random = tracks.randomElement() {
                                    playback.playTrack(random, in: tracks, startShuffled: true)
                                }
                            } label: {
                                HStack(spacing: 8) {
                                    Image(systemName: "shuffle")
                                        .font(.system(size: 15))
                                    Text(strings.shuffle)
                                        .font(.system(size: 15, weight: .bold))
                                }
                                .foregroundColor(PulseTheme.accent)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .background(oledModeEnabled ? Color.black : PulseTheme.cardSurface.opacity(0.9))
                                .clipShape(Capsule())
                                .overlay(
                                    Capsule()
                                        .stroke(oledModeEnabled ? PulseTheme.oledBorderColor : .clear, lineWidth: 0.5)
                                )
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.bottom, 16)
                    }
                    .frame(maxWidth: .infinity)
                    .background {
                        if !playlistOledModeEnabled {
                            ZStack {
                                StaticBlurredBackdropView(track: artworkTrack ?? tracks.first)
                                LinearGradient(
                                    stops: [
                                        .init(color: .clear, location: 0.0),
                                        .init(color: .clear, location: 0.62),
                                        .init(color: bgColor.opacity(0.85), location: 0.88),
                                        .init(color: bgColor, location: 1.0)
                                    ],
                                    startPoint: .top,
                                    endPoint: .bottom
                                )
                            }
                            .padding(.top, 0)
                            .ignoresSafeArea(edges: .top)
                        }
                    }

                    LazyVStack(spacing: 0) {
                        ForEach(tracks) { track in
                            TrackRowView(
                                track: track,
                                onTap: { playback.playTrack(track, in: tracks) },
                                onEditLyrics: { onOpenLrcEditor(track) },
                                onOpenDSP: onOpenDSP
                            )
                            Divider().background(PulseTheme.dividerColor).padding(.leading, 62)
                        }
                    }
                    .padding(.horizontal, 16)
                }
                .padding(.bottom, playback.currentTrack != nil ? 154 : 95)
            }
            .ignoresSafeArea(edges: .top)

            // Custom Top Nav Bar matching Android TrackCollectionScreen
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

                if showSortPicker {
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
                        Circle()
                            .fill(Color.white.opacity(0.12))
                            .frame(width: 36, height: 36)
                            .overlay(
                                Image(systemName: "arrow.up.arrow.down")
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundColor(.white)
                            )
                    }
                } else {
                    Color.clear.frame(width: 36, height: 36)
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 10)
            .padding(.bottom, 10)
            }
        }
        .toolbar(.hidden, for: .navigationBar)
    }
}
