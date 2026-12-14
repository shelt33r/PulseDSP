import SwiftUI

enum PulseTheme {
    static let accent = Color(red: 233.0 / 255.0, green: 30.0 / 255.0, blue: 90.0 / 255.0)
    static let pulseAccent = Color(red: 1.0, green: 45.0 / 255.0, blue: 85.0 / 255.0) // #FF2D55
    static let background = Color(red: 13.0 / 255.0, green: 13.0 / 255.0, blue: 15.0 / 255.0)
    static let cardSurface = Color(red: 28.0 / 255.0, green: 28.0 / 255.0, blue: 32.0 / 255.0)
    static let elevatedSurface = Color(red: 36.0 / 255.0, green: 36.0 / 255.0, blue: 41.0 / 255.0)
    static let pillBackground = Color.white.opacity(0.12)
    static let secondaryText = Color.white.opacity(0.65)
    static let tertiaryText = Color.white.opacity(0.45)

    // Typography (SF Pro)
    static let listTitleFont = Font.system(size: 17, weight: .semibold)
    static let listSubtitleFont = Font.system(size: 14, weight: .regular)
    static let playerTitleFont = Font.system(size: 22, weight: .bold)
    static let playerSubtitleFont = Font.system(size: 16, weight: .regular)
    static let techMonoFont = Font.system(size: 12, weight: .medium).monospacedDigit()
}

/// Custom DSP rotary knob icon matching the bottom-bar icon in the player screenshots.
struct DSPKnobIcon: View {
    var size: CGFloat = 22
    var color: Color = .white

    var body: some View {
        Canvas { context, canvasSize in
            let w = canvasSize.width
            let h = canvasSize.height
            let cx = w * 0.5
            let cy = h * 0.56
            let r = min(w, h) * 0.25

            // Center knob circle
            let circleRect = CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2)
            context.stroke(Path(ellipseIn: circleRect), with: .color(color), lineWidth: 1.7)

            // Pointer line inside knob
            var ptr = Path()
            ptr.move(to: CGPoint(x: cx, y: cy))
            ptr.addLine(to: CGPoint(x: cx, y: cy - r * 0.78))
            context.stroke(ptr, with: .color(color), style: StrokeStyle(lineWidth: 1.7, lineCap: .round))

            // 5 radial tick dots around upper arc
            let angles: [Double] = [-145, -112, -90, -68, -35]
            let tickRadius = min(w, h) * 0.42
            for deg in angles {
                let rad = deg * .pi / 180.0
                let tx = cx + cos(rad) * tickRadius
                let ty = cy + sin(rad) * tickRadius
                let dotRect = CGRect(x: tx - 1.1, y: ty - 1.1, width: 2.2, height: 2.2)
                context.fill(Path(ellipseIn: dotRect), with: .color(color))
            }
        }
        .frame(width: size, height: size)
    }
}

/// Vector PulseDSP logo: crisp waveform pulse inside a #FF2D55 rounded square.
struct PulseDSPLogoIcon: View {
    var size: CGFloat = 32

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: size * 0.26, style: .continuous)
                .fill(PulseTheme.pulseAccent)

            Canvas { context, canvasSize in
                let w = canvasSize.width
                let h = canvasSize.height
                let midY = h * 0.52

                var pulse = Path()
                pulse.move(to: CGPoint(x: w * 0.14, y: midY))
                pulse.addLine(to: CGPoint(x: w * 0.30, y: midY))
                pulse.addLine(to: CGPoint(x: w * 0.40, y: h * 0.24))
                pulse.addLine(to: CGPoint(x: w * 0.52, y: h * 0.78))
                pulse.addLine(to: CGPoint(x: w * 0.64, y: h * 0.32))
                pulse.addLine(to: CGPoint(x: w * 0.73, y: midY))
                pulse.addLine(to: CGPoint(x: w * 0.86, y: midY))

                context.stroke(
                    pulse,
                    with: .color(.white),
                    style: StrokeStyle(
                        lineWidth: max(1.8, size * 0.08),
                        lineCap: .round,
                        lineJoin: .round
                    )
                )
            }
        }
        .frame(width: size, height: size)
        .shadow(color: PulseTheme.pulseAccent.opacity(0.35), radius: 6, y: 2)
    }
}

struct ArtworkImageView: View {
    @EnvironmentObject private var library: LibraryManager
    let track: Track?
    var cornerRadius: CGFloat = 8
    var size: CGFloat? = nil

    var body: some View {
        Group {
            if let uiImage = library.artworkImage(for: track) {
                Image(uiImage: uiImage)
                    .resizable()
                    .aspectRatio(contentMode: .fill)
            } else {
                ZStack {
                    LinearGradient(
                        colors: [Color(white: 0.18), Color(white: 0.10)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                    Image(systemName: "music.note")
                        .font(.system(size: (size ?? 80) * 0.36, weight: .medium))
                        .foregroundColor(.white.opacity(0.35))
                }
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
    }
}

struct StaticBlurredBackdropView: View {
    @EnvironmentObject private var library: LibraryManager
    let track: Track?
    @State private var backdropImage: UIImage?

    var body: some View {
        ZStack {
            Color(red: 16/255, green: 16/255, blue: 20/255)
            if let img = backdropImage {
                Image(uiImage: img)
                    .resizable()
                    .aspectRatio(contentMode: .fill)
                    .ignoresSafeArea()
            }
            LinearGradient(
                colors: [
                    Color.black.opacity(0.28),
                    Color.black.opacity(0.45),
                    Color.black.opacity(0.72)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea()
        }
        .ignoresSafeArea()
        .onAppear { loadBackdrop() }
        .onChange(of: track?.id) { _ in loadBackdrop() }
    }

    private func loadBackdrop() {
        guard let track = track else {
            backdropImage = nil
            return
        }
        let art = library.artworkImage(for: track)
        ArtworkBackdropCache.shared.backdrop(for: track.artworkFileName ?? track.id, sourceImage: art) { img in
            self.backdropImage = img
        }
    }
}

struct TrackRowView: View {
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    let track: Track
    let onTap: () -> Void
    var onEditLyrics: (() -> Void)? = nil
    var onOpenDSP: (() -> Void)? = nil

    private var isActive: Bool {
        playback.currentTrack?.id == track.id
    }

    var body: some View {
        HStack(spacing: 12) {
            ArtworkImageView(track: track, cornerRadius: 8, size: 50)

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(track.title)
                        .font(PulseTheme.listTitleFont)
                        .foregroundColor(isActive ? PulseTheme.accent : .white)
                        .lineLimit(1)

                    if isActive && playback.isPlaying {
                        Image(systemName: "speaker.wave.2.fill")
                            .font(.system(size: 12))
                            .foregroundColor(PulseTheme.accent)
                    }
                }

                Text(track.artist)
                    .font(PulseTheme.listSubtitleFont)
                    .foregroundColor(PulseTheme.secondaryText)
                    .lineLimit(1)
            }

            Spacer(minLength: 8)

            Text(Track.formatDuration(track.duration))
                .font(Font.system(size: 13, weight: .medium).monospacedDigit())
                .foregroundColor(PulseTheme.secondaryText)

            Menu {
                Button {
                    onTap()
                } label: {
                    Label("Воспроизвести", systemImage: "play.fill")
                }

                Button {
                    library.toggleFavorite(track)
                } label: {
                    Label(
                        library.isFavorite(track) ? "Убрать из избранного" : "В избранное",
                        systemImage: library.isFavorite(track) ? "heart.slash" : "heart"
                    )
                }

                if let onEditLyrics = onEditLyrics {
                    Button {
                        onEditLyrics()
                    } label: {
                        Label("Редактор .lrc", systemImage: "quote.bubble")
                    }
                }

                if let onOpenDSP = onOpenDSP {
                    Button {
                        onOpenDSP()
                    } label: {
                        Label("Настройки DSP", systemImage: "slider.horizontal.3")
                    }
                }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundColor(.white.opacity(0.7))
                    .frame(width: 30, height: 30)
                    .contentShape(Rectangle())
            }
        }
        .padding(.vertical, 6)
        .contentShape(Rectangle())
        .onTapGesture {
            onTap()
        }
    }
}
