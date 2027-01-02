import SwiftUI

enum PlayerDisplayMode {
    case artwork
    case lyrics
    case queue
}

struct PlayerProgressSectionView: View {
    @ObservedObject var progress: PlaybackProgressModel
    let fallbackDuration: Double
    let accentColor: Color
    let techLabel: String
    let onSeek: (TimeInterval) -> Void

    @State private var isDraggingSlider = false
    @State private var dragValue: TimeInterval = 0

    private var shownTime: TimeInterval {
        isDraggingSlider ? dragValue : progress.currentTime
    }

    private var totalDuration: TimeInterval {
        max(0.1, progress.duration > 0 ? progress.duration : fallbackDuration)
    }

    var body: some View {
        VStack(spacing: 6) {
            GeometryReader { geo in
                let pct = min(1.0, max(0.0, shownTime / totalDuration))
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(Color.white.opacity(0.22))
                        .frame(height: isDraggingSlider ? 7 : 4.5)
                    Capsule()
                        .fill(accentColor.opacity(0.95))
                        .frame(width: max(4, geo.size.width * pct), height: isDraggingSlider ? 7 : 4.5)
                }
                .drawingGroup()
                .frame(maxHeight: .infinity)
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            isDraggingSlider = true
                            let ratio = min(1.0, max(0.0, value.location.x / max(1, geo.size.width)))
                            dragValue = ratio * totalDuration
                        }
                        .onEnded { value in
                            let ratio = min(1.0, max(0.0, value.location.x / max(1, geo.size.width)))
                            onSeek(ratio * totalDuration)
                            isDraggingSlider = false
                        }
                )
            }
            .frame(height: 22)

            HStack(spacing: 8) {
                Text(Track.formatDuration(shownTime))
                    .font(Font.system(size: 12, weight: .bold).monospacedDigit())
                    .foregroundColor(.white.opacity(0.75))

                Spacer(minLength: 6)

                Text(techLabel)
                    .font(Font.system(size: 12, weight: .bold).monospacedDigit())
                    .foregroundColor(.white.opacity(0.65))
                    .lineLimit(1)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.vertical, 1)

                Spacer(minLength: 6)

                Text(Track.formatRemaining(totalDuration - shownTime))
                    .font(Font.system(size: 12, weight: .bold).monospacedDigit())
                    .foregroundColor(.white.opacity(0.75))
            }
        }
    }
}

struct PlayerControlsBar: View {
    @EnvironmentObject private var playback: PlaybackController

    @Binding var displayMode: PlayerDisplayMode
    var accentColor: Color = PulseTheme.accent
    let onOpenDSP: () -> Void
    var onOpenSleepTimer: (() -> Void)? = nil
    var sleepTimerActive: Bool = false
    var compactVertical: Bool = false

    private var techLabel: String {
        if let track = playback.currentTrack {
            return track.technicalSummary
        }
        return playback.activeFormatLabel
    }

    var body: some View {
        let skipFrame: CGFloat = compactVertical ? 48 : 54
        let skipIcon: CGFloat = compactVertical ? 24 : 28
        let playFrame: CGFloat = compactVertical ? 58 : 66
        let playIcon: CGFloat = compactVertical ? 34 : 40
        let sideIcon: CGFloat = compactVertical ? 17 : 18

        return VStack(spacing: compactVertical ? 6 : 14) {
            // Isolated progress section so 0.25s ticks don't re-diff transport controls
            PlayerProgressSectionView(
                progress: playback.progress,
                fallbackDuration: max(0.1, playback.currentTrack?.duration ?? 0.1),
                accentColor: accentColor,
                techLabel: techLabel,
                onSeek: { playback.seek(to: $0) }
            )
            .padding(.bottom, compactVertical ? 4 : 0)

            // Transport Row: Shuffle, Prev, Play/Pause, Next, Repeat (all >= 44x44 pt hit targets)
            HStack {
                Button {
                    playback.toggleShuffle()
                } label: {
                    Image(systemName: "shuffle")
                        .font(.system(size: sideIcon, weight: .semibold))
                        .foregroundColor(playback.isShuffleEnabled ? PulseTheme.accent : .white.opacity(0.75))
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }

                Spacer()

                Button {
                    playback.previousTrack()
                } label: {
                    Image(systemName: "backward.fill")
                        .font(.system(size: skipIcon, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(width: skipFrame, height: skipFrame)
                        .contentShape(Rectangle())
                }

                Spacer()

                Button {
                    playback.togglePlayPause()
                } label: {
                    Image(systemName: playback.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: playIcon, weight: .bold))
                        .foregroundColor(.white)
                        .frame(width: playFrame, height: playFrame)
                        .contentShape(Rectangle())
                }

                Spacer()

                Button {
                    playback.nextTrack()
                } label: {
                    Image(systemName: "forward.fill")
                        .font(.system(size: skipIcon, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(width: skipFrame, height: skipFrame)
                        .contentShape(Rectangle())
                }

                Spacer()

                Button {
                    playback.repeatMode.cycle()
                } label: {
                    Image(systemName: playback.repeatMode == .one ? "repeat.1" : "repeat")
                        .font(.system(size: sideIcon, weight: .semibold))
                        .foregroundColor(playback.repeatMode != .off ? PulseTheme.accent : .white.opacity(0.75))
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
            }
			.padding(.top, compactVertical ? 0 : 2)
            .padding(.horizontal, 4)

            // Bottom Action Row: Lyrics, AirPlay, DSP Knob, (optional Sleep Timer), Queue
            PlayerSecondaryActionsRow(
                displayMode: $displayMode,
                onOpenDSP: onOpenDSP,
                onOpenSleepTimer: onOpenSleepTimer,
                sleepTimerActive: sleepTimerActive
            )
            .padding(.horizontal, 18)
        }
    }
}

struct PlayerSecondaryActionsRow: View {
    @Binding var displayMode: PlayerDisplayMode
    let onOpenDSP: () -> Void
    var onOpenSleepTimer: (() -> Void)? = nil
    var sleepTimerActive: Bool = false

    var body: some View {
        HStack {
            Button {
                withAnimation(.easeInOut(duration: 0.2)) {
                    displayMode = (displayMode == .lyrics) ? .artwork : .lyrics
                }
            } label: {
                Circle()
                    .fill(displayMode == .lyrics ? Color.white : Color.clear)
                    .frame(width: 40, height: 40)
                    .overlay(
                        Image(systemName: "quote.bubble")
                            .font(.system(size: 18, weight: .medium))
                            .foregroundColor(displayMode == .lyrics ? .black : .white.opacity(0.85))
                    )
            }

            Spacer()

            AirPlayRoutePicker(tintColor: .white)
                .frame(width: 40, height: 40)

            Spacer()

            Button {
                onOpenDSP()
            } label: {
                Circle()
                    .fill(Color.clear)
                    .frame(width: 40, height: 40)
                    .overlay(
                        DSPKnobIcon(size: 22, color: .white.opacity(0.9))
                    )
            }

            if let onOpenSleepTimer = onOpenSleepTimer {
                Spacer()

                Button {
                    onOpenSleepTimer()
                } label: {
                    Circle()
                        .fill(sleepTimerActive ? PulseTheme.accent.opacity(0.25) : Color.clear)
                        .frame(width: 40, height: 40)
                        .overlay(
                            Image(systemName: "moon.zzz.fill")
                                .font(.system(size: 17, weight: .medium))
                                .foregroundColor(sleepTimerActive ? PulseTheme.accent : .white.opacity(0.85))
                        )
                }
            }

            Spacer()

            Button {
                withAnimation(.easeInOut(duration: 0.2)) {
                    displayMode = (displayMode == .queue) ? .artwork : .queue
                }
            } label: {
                Circle()
                    .fill(displayMode == .queue ? Color.white : Color.clear)
                    .frame(width: 40, height: 40)
                    .overlay(
                        Image(systemName: "list.bullet")
                            .font(.system(size: 18, weight: .medium))
                            .foregroundColor(displayMode == .queue ? .black : .white.opacity(0.85))
                    )
            }
        }
    }
}
