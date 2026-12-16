import SwiftUI

enum PlayerDisplayMode {
    case artwork
    case lyrics
    case queue
}

struct PlayerControlsBar: View {
    @EnvironmentObject private var playback: PlaybackController

    @Binding var displayMode: PlayerDisplayMode
    var accentColor: Color = PulseTheme.accent
    let onOpenDSP: () -> Void

    @State private var isDraggingSlider = false
    @State private var dragValue: TimeInterval = 0

    private var shownTime: TimeInterval {
        isDraggingSlider ? dragValue : playback.currentTime
    }

    private var totalDuration: TimeInterval {
        max(0.1, playback.duration > 0 ? playback.duration : (playback.currentTrack?.duration ?? 0.1))
    }

    private var techLabel: String {
        if let track = playback.currentTrack {
            return track.technicalSummary
        }
        return playback.activeFormatLabel
    }

    var body: some View {
        VStack(spacing: 14) {
            // Progress Bar + Technical Readout (single line, monospacedDigit)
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
                                playback.seek(to: ratio * totalDuration)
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

                    Spacer(minLength: 6)

                    Text(Track.formatRemaining(totalDuration - shownTime))
                        .font(Font.system(size: 12, weight: .bold).monospacedDigit())
                        .foregroundColor(.white.opacity(0.75))
                }
            }

            // Transport Row: Shuffle, Prev, Play/Pause, Next, Repeat (all >= 44x44 pt hit targets)
            HStack {
                Button {
                    playback.toggleShuffle()
                } label: {
                    Image(systemName: "shuffle")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundColor(playback.isShuffleEnabled ? PulseTheme.accent : .white.opacity(0.75))
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }

                Spacer()

                Button {
                    playback.previousTrack()
                } label: {
                    Image(systemName: "backward.fill")
                        .font(.system(size: 28, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(width: 54, height: 54)
                        .contentShape(Rectangle())
                }

                Spacer()

                Button {
                    playback.togglePlayPause()
                } label: {
                    Image(systemName: playback.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 40, weight: .bold))
                        .foregroundColor(.white)
                        .frame(width: 66, height: 66)
                        .contentShape(Rectangle())
                }

                Spacer()

                Button {
                    playback.nextTrack()
                } label: {
                    Image(systemName: "forward.fill")
                        .font(.system(size: 28, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(width: 54, height: 54)
                        .contentShape(Rectangle())
                }

                Spacer()

                Button {
                    playback.repeatMode.cycle()
                } label: {
                    Image(systemName: playback.repeatMode == .one ? "repeat.1" : "repeat")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundColor(playback.repeatMode != .off ? PulseTheme.accent : .white.opacity(0.75))
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
            }
            .padding(.top, 6)
            .padding(.horizontal, 4)

            // Bottom Action Row: Lyrics, AirPlay, DSP Knob, Queue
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
            .padding(.horizontal, 18)
        }
    }
}
