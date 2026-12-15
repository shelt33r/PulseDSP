import SwiftUI
import UIKit

enum PulseTheme {
    // Source of truth: android/app/src/main/java/dev/shelt33r/pulsedsp/ui/theme/PulseTheme.kt
    static let accent = Color(red: 233.0 / 255.0, green: 30.0 / 255.0, blue: 90.0 / 255.0) // #E91E5A
    static let pulseAccent = Color(red: 1.0, green: 45.0 / 255.0, blue: 85.0 / 255.0)     // #FF2D55
    static let background = Color(red: 13.0 / 255.0, green: 13.0 / 255.0, blue: 15.0 / 255.0) // #0D0D0F
    static let sheetBackground = Color(red: 18.0 / 255.0, green: 18.0 / 255.0, blue: 20.0 / 255.0) // #121214
    static let playerBackground = Color(red: 16.0 / 255.0, green: 16.0 / 255.0, blue: 20.0 / 255.0) // #101014
    static let cardSurface = Color(red: 28.0 / 255.0, green: 28.0 / 255.0, blue: 32.0 / 255.0) // #1C1C20
    static let settingsCardSurface = Color(red: 30.0 / 255.0, green: 30.0 / 255.0, blue: 34.0 / 255.0) // #1E1E22
    static let elevatedSurface = Color(red: 36.0 / 255.0, green: 36.0 / 255.0, blue: 41.0 / 255.0) // #242429
    static let pillBackground = Color.white.opacity(0.12)
    static let secondaryText = Color.white.opacity(0.65)
    static let tertiaryText = Color.white.opacity(0.45)
    static let dividerColor = Color.white.opacity(0.08)
    static let oledBorderColor = Color.white.opacity(0.08)

    static func background(oled: Bool) -> Color {
        oled ? .black : background
    }

    static func sheetBackground(oled: Bool) -> Color {
        oled ? .black : sheetBackground
    }

    static func playerBackground(oled: Bool) -> Color {
        oled ? .black : playerBackground
    }

    static func cardSurface(oled: Bool) -> Color {
        oled ? .black : cardSurface
    }

    static func settingsCardSurface(oled: Bool) -> Color {
        oled ? .black : settingsCardSurface
    }

    static func elevatedSurface(oled: Bool) -> Color {
        oled ? sheetBackground : elevatedSurface
    }

    // Typography (native SF Pro .default with clear weight hierarchy)
    static let listTitleFont = Font.system(size: 17, weight: .bold)
    static let listSubtitleFont = Font.system(size: 14, weight: .regular)
    static let playerTitleFont = Font.system(size: 22, weight: .bold)
    static let playerSubtitleFont = Font.system(size: 16, weight: .regular)
    static let techMonoFont = Font.system(size: 12, weight: .medium).monospacedDigit()
}

extension View {
    @ViewBuilder
    func pulseCardStyle(oled: Bool, cornerRadius: CGFloat = 16, surface: Color? = nil) -> some View {
        let fill = surface ?? PulseTheme.cardSurface(oled: oled)
        self
            .background(fill)
            .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .stroke(oled ? PulseTheme.oledBorderColor : .clear, lineWidth: 0.5)
            )
    }
}

/// Custom DSP rotary knob icon matching Android DSPKnobIcon.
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

            let circleRect = CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2)
            context.stroke(Path(ellipseIn: circleRect), with: .color(color), lineWidth: 1.7)

            var ptr = Path()
            ptr.move(to: CGPoint(x: cx, y: cy))
            ptr.addLine(to: CGPoint(x: cx, y: cy - r * 0.78))
            context.stroke(ptr, with: .color(color), style: StrokeStyle(lineWidth: 1.7, lineCap: .round))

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

/// Pinned main top bar matching Android PulseMainTopBar (CommonComponents.kt).
struct PulseMainTopBar: View {
    let title: String
    let strings: PulseStrings
    let onRescan: () -> Void
    let onOpenFolderPicker: () -> Void
    let onOpenImportFiles: () -> Void
    var onOpenSettings: (() -> Void)? = nil
    var onOpenSearch: (() -> Void)? = nil

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 14) {
                PulseDSPLogoIcon(size: 32)

                Text(title)
                    .font(.system(size: 30, weight: .bold))
                    .foregroundColor(.white)
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)

                Button(action: onRescan) {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundColor(PulseTheme.accent)
                        .frame(width: 36, height: 36)
                        .contentShape(Rectangle())
                }

                Menu {
                    Button(action: onOpenFolderPicker) {
                        Label(strings.pickFolder, systemImage: "folder.badge.plus")
                    }
                    Button(action: onOpenImportFiles) {
                        Label(strings.importFile, systemImage: "plus.circle")
                    }
                } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundColor(PulseTheme.accent)
                        .frame(width: 36, height: 36)
                        .contentShape(Rectangle())
                }

                if let onOpenSearch = onOpenSearch {
                    Button(action: onOpenSearch) {
                        Image(systemName: "magnifyingglass")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(PulseTheme.accent)
                            .frame(width: 36, height: 36)
                            .contentShape(Rectangle())
                    }
                } else if let onOpenSettings = onOpenSettings {
                    Button(action: onOpenSettings) {
                        Image(systemName: "gearshape.fill")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(PulseTheme.accent)
                            .frame(width: 36, height: 36)
                            .contentShape(Rectangle())
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)

            Divider()
                .background(PulseTheme.dividerColor)
        }
    }
}

struct ArtworkImageView: View {
    @EnvironmentObject private var library: LibraryManager
    let track: Track?
    var cornerRadius: CGFloat = 8
    var size: CGFloat? = nil

    var body: some View {
        let img: UIImage? = (size ?? 80) <= 64
            ? library.thumbnailImage(for: track)
            : library.artworkImage(for: track)
        Group {
            if let uiImage = img {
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
    @AppStorage(PulseSettingsKeys.playerBlurEnabled) private var playerBlurEnabled: Bool = true
    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.powerSavingModeEnabled) private var powerSavingModeEnabled: Bool = false

    let track: Track?
    var forceBlurEnabled: Bool? = nil
    var onAccentColor: ((Color) -> Void)? = nil

    @State private var backdropImage: UIImage?
    @State private var loadedKey: String = ""

    private var effectiveBlurEnabled: Bool {
        forceBlurEnabled ?? (playerBlurEnabled && !powerSavingModeEnabled)
    }

    var body: some View {
        GeometryReader { geo in
            ZStack {
                PulseTheme.playerBackground(oled: oledModeEnabled)

                if effectiveBlurEnabled, let img = backdropImage {
                    Image(uiImage: img)
                        .resizable()
                        .aspectRatio(contentMode: .fill)
                        .frame(width: geo.size.width, height: geo.size.height)
                        .clipped()
                }

                if effectiveBlurEnabled {
                    LinearGradient(
                        colors: [
                            Color.black.opacity(oledModeEnabled ? 0.38 : 0.28),
                            Color.black.opacity(oledModeEnabled ? 0.56 : 0.45),
                            Color.black.opacity(oledModeEnabled ? 0.88 : 0.76)
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
            .clipped()
        }
        .ignoresSafeArea()
        .onAppear { loadBackdrop() }
        .onChange(of: track?.id) { _ in loadBackdrop() }
        .onChange(of: effectiveBlurEnabled) { _ in loadBackdrop() }
        .onChange(of: powerSavingModeEnabled) { _ in loadBackdrop() }
    }

    private func loadBackdrop() {
        guard let track = track else {
            backdropImage = nil
            loadedKey = ""
            onAccentColor?(PulseTheme.accent)
            return
        }
        guard effectiveBlurEnabled else {
            // Do not create or retain a blurred backdrop texture when playerBlurEnabled is off.
            backdropImage = nil
            loadedKey = ""
            onAccentColor?(PulseTheme.accent)
            return
        }
        let key = track.artworkFileName ?? track.id
        if key == loadedKey, backdropImage != nil { return }
        loadedKey = key
        let art = library.artworkImage(for: track)
        ArtworkBackdropCache.shared.backdrop(for: key, sourceImage: art) { result in
            guard self.loadedKey == key, self.effectiveBlurEnabled else { return }
            self.backdropImage = result?.image
            self.onAccentColor?(result?.accentColor ?? PulseTheme.accent)
        }
    }
}

struct ScanProgressCardView: View {
    let title: String
    let subtitle: String?
    let processedCount: Int
    let totalCount: Int

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                ProgressView()
                    .tint(PulseTheme.pulseAccent)
                    .scaleEffect(0.85)

                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.system(size: 14, weight: .bold).monospacedDigit())
                        .foregroundColor(.white)
                        .lineLimit(1)
                    if let subtitle = subtitle, !subtitle.isEmpty {
                        Text(subtitle)
                            .font(.system(size: 12, weight: .regular))
                            .foregroundColor(PulseTheme.secondaryText)
                            .lineLimit(1)
                    }
                }
                Spacer()
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)

            if totalCount > 0 {
                GeometryReader { geo in
                    let pct = min(1.0, max(0.0, Double(processedCount) / Double(totalCount)))
                    ZStack(alignment: .leading) {
                        Rectangle().fill(Color.white.opacity(0.10))
                        Rectangle()
                            .fill(PulseTheme.pulseAccent)
                            .frame(width: geo.size.width * pct)
                    }
                }
                .frame(height: 3)
            } else {
                ProgressView()
                    .progressViewStyle(.linear)
                    .tint(PulseTheme.pulseAccent)
                    .frame(height: 3)
            }
        }
        .background(PulseTheme.cardSurface.opacity(0.94))
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(Color.white.opacity(0.10), lineWidth: 0.5)
        )
    }
}

struct TrackRowView: View {
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue

    let track: Track
    let onTap: () -> Void
    var onEditLyrics: (() -> Void)? = nil
    var onOpenDSP: (() -> Void)? = nil

    private var isActive: Bool {
        playback.currentTrack?.id == track.id
    }

    private var strings: PulseStrings {
        PulseStrings(languageCode)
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
                    Label(strings.play, systemImage: "play.fill")
                }

                Button {
                    library.toggleFavorite(track)
                } label: {
                    Label(
                        library.isFavorite(track) ? strings.removeFromFavorites : strings.addToFavorites,
                        systemImage: library.isFavorite(track) ? "heart.slash" : "heart"
                    )
                }

                if let onEditLyrics = onEditLyrics {
                    Button {
                        onEditLyrics()
                    } label: {
                        Label(strings.lrcEditor, systemImage: "quote.bubble")
                    }
                }

                if let onOpenDSP = onOpenDSP {
                    Button {
                        onOpenDSP()
                    } label: {
                        Label(strings.dspSettings, systemImage: "slider.horizontal.3")
                    }
                }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundColor(.white.opacity(0.7))
                    .frame(width: 34, height: 34)
                    .contentShape(Rectangle())
            }
        }
        .padding(.vertical, 8)
        .contentShape(Rectangle())
        .onTapGesture {
            onTap()
        }
    }
}
