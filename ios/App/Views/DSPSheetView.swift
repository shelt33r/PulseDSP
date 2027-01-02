import SwiftUI

struct DSPSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @EnvironmentObject private var playback: PlaybackController

    @AppStorage(PulseSettingsKeys.oledModeEnabled) private var oledModeEnabled: Bool = false
    @AppStorage(PulseSettingsKeys.language) private var languageCode: String = AppLanguage.ru.rawValue

    private var isEnglish: Bool {
        AppLanguage.from(code: languageCode) == .en
    }

    @State private var showAUv3Window = false
    @State private var showCompDetails = false
    @State private var showEQDetails = false

    var body: some View {
        ZStack {
            PulseTheme.sheetBackground(oled: oledModeEnabled).ignoresSafeArea()

            VStack(spacing: 0) {
                Capsule()
                    .fill(Color.white.opacity(0.28))
                    .frame(width: 40, height: 5)
                    .padding(.top, 10)

                headerView

                Divider()
                    .background(PulseTheme.dividerColor)

                ScrollView {
                    VStack(alignment: .leading, spacing: 20) {
                        speedSection
                        compressorSection
                        equalizerSection
                        postEqOutputSection
                        stereoStageSection
                        clippingProtectionSection
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 14)
                    .padding(.bottom, 28)
                }
            }
        }
        .fullScreenCover(isPresented: $showAUv3Window) {
            if let unit = playback.auv3AudioUnit {
                AUv3LandscapeModal(audioUnit: unit) {
                    playback.saveAUv3StateSnapshot()
                    showAUv3Window = false
                }
                .ignoresSafeArea()
            }
        }
        .onAppear {
            playback.refreshAUv3Status()
        }
    }

    private var headerView: some View {
        HStack {
            Text(isEnglish ? "DSP & RoughRider3" : "DSP и RoughRider3")
                .font(.system(size: 18, weight: .bold))
                .foregroundColor(.white)

            Spacer()

            Button {
                playback.dspSettings.globalBypass.toggle()
            } label: {
                Text(playback.dspSettings.globalBypass ? "BYPASS" : "DSP ON")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor(playback.dspSettings.globalBypass ? .black : .white)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(playback.dspSettings.globalBypass ? Color.white : PulseTheme.accent)
                    .clipShape(Capsule())
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 12)
        .padding(.bottom, 12)
    }

    private var speedSection: some View {
                        // Section 1: Скорость воспроизведения
                        VStack(alignment: .leading, spacing: 8) {
                            Text(isEnglish ? "Playback Speed" : "Скорость воспроизведения")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(PulseTheme.secondaryText)
                                .padding(.horizontal, 4)

                            VStack(spacing: 0) {
                                HStack {
                                    Text(isEnglish ? "Speed" : "Скорость")
                                        .font(.system(size: 16, weight: .medium))
                                        .foregroundColor(.white)
                                    Spacer()
                                    Text(String(format: "%.2fx", playback.dspSettings.speed))
                                        .font(.system(size: 16, weight: .medium).monospacedDigit())
                                        .foregroundColor(PulseTheme.secondaryText)
                                }
                                .padding(.horizontal, 16)
                                .padding(.top, 14)

                                HStack(spacing: 12) {
                                    Button {
                                        let next = max(0.50, (playback.dspSettings.speed - 0.01))
                                        playback.dspSettings.speed = (next * 100).rounded() / 100
                                    } label: {
                                        Text("-0.01")
                                            .font(.system(size: 13.5, weight: .semibold).monospacedDigit())
                                            .foregroundColor(PulseTheme.accent)
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 6)
                                            .background(PulseTheme.accent.opacity(0.16))
                                            .clipShape(Capsule())
                                    }

                                    Slider(
                                        value: Binding(
                                            get: { Double(playback.dspSettings.speed) },
                                            set: { playback.dspSettings.speed = Float(($0 * 100).rounded() / 100) }
                                        ),
                                        in: 0.50...2.00,
                                        step: 0.01
                                    )
                                    .tint(PulseTheme.accent)

                                    Button {
                                        let next = min(2.00, (playback.dspSettings.speed + 0.01))
                                        playback.dspSettings.speed = (next * 100).rounded() / 100
                                    } label: {
                                        Text("+0.01")
                                            .font(.system(size: 13.5, weight: .semibold).monospacedDigit())
                                            .foregroundColor(PulseTheme.accent)
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 6)
                                            .background(PulseTheme.accent.opacity(0.16))
                                            .clipShape(Capsule())
                                    }
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)

                                Divider().background(Color.white.opacity(0.08)).padding(.leading, 16)

                                Button {
                                    playback.dspSettings.speed = 1.00
                                } label: {
                                    HStack(spacing: 10) {
                                        Image(systemName: "arrow.counterclockwise")
                                            .font(.system(size: 16, weight: .medium))
                                        Text(isEnglish ? "Reset 1.0x" : "Сбросить 1.0x")
                                            .font(.system(size: 16, weight: .medium))
                                        Spacer()
                                    }
                                    .foregroundColor(PulseTheme.accent)
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 13)
                                }
                            }
                            .pulseCardStyle(
                                oled: oledModeEnabled,
                                cornerRadius: 16,
                                surface: PulseTheme.settingsCardSurface(oled: oledModeEnabled)
                            )

                            Text(isEnglish ? "Pure resampling (Speed + Pitch). Zero-CPU bypass at 1.00x." : "Чистый ресемплинг (Speed + Pitch). Zero-CPU Bypass на 1.00x.")
                                .font(.system(size: 12.5))
                                .foregroundColor(PulseTheme.tertiaryText)
                                .padding(.horizontal, 6)
                        }
    }

    private var compressorSection: some View {
                        // Section 2: Audio Damage RoughRider3 (AUv3 primary) / Built-in C++ (Fallback)
                        VStack(alignment: .leading, spacing: 8) {
                            Text("Audio Damage RoughRider3 (AUv3)")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(PulseTheme.secondaryText)
                                .padding(.horizontal, 4)

                            VStack(spacing: 0) {
                                Picker(isEnglish ? "Compressor mode" : "Режим компрессора", selection: $playback.dspSettings.compressorMode) {
                                    ForEach(CompressorModeOption.allCases) { mode in
                                        Text(mode.title).tag(mode)
                                    }
                                }
                                .pickerStyle(.segmented)
                                .padding(12)

                                Divider().background(Color.white.opacity(0.08)).padding(.leading, 16)

                                HStack {
                                    Text(isEnglish ? "Plugin status" : "Статус плагина")
                                        .font(.system(size: 16, weight: .medium))
                                        .foregroundColor(.white)
                                    Spacer()
                                    statusBadge
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 13)

                                Divider().background(Color.white.opacity(0.08)).padding(.leading, 16)

                                Toggle(isOn: $playback.dspSettings.compressorBypass) {
                                    Text(isEnglish ? "Bypass" : "Обход")
                                        .font(.system(size: 16, weight: .medium))
                                        .foregroundColor(.white)
                                }
                                .tint(PulseTheme.accent)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 11)

                                Divider().background(Color.white.opacity(0.08)).padding(.leading, 16)

                                VStack(spacing: 8) {
                                    HStack {
                                        Text(isEnglish ? "Output Level" : "Уровень выхода")
                                            .font(.system(size: 16, weight: .medium))
                                            .foregroundColor(.white)
                                        Spacer()
                                        Text(String(format: "%+.1f dB", playback.dspSettings.compressorOutputDb))
                                            .font(.system(size: 16, weight: .medium).monospacedDigit())
                                            .foregroundColor(PulseTheme.secondaryText)
                                    }

                                    Slider(
                                        value: Binding(
                                            get: { Double(playback.dspSettings.compressorOutputDb) },
                                            set: { playback.dspSettings.compressorOutputDb = Float(($0 * 2).rounded() / 2) }
                                        ),
                                        in: -18.0...12.0,
                                        step: 0.5
                                    )
                                    .tint(PulseTheme.accent)
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)

                                if playback.dspSettings.compressorMode == .auv3 && playback.auv3Status == .available {
                                    Divider().background(Color.white.opacity(0.08)).padding(.leading, 16)

                                    Button {
                                        OrientationLock.shared.setLandscape(true)
                                        showAUv3Window = true
                                    } label: {
                                        HStack(spacing: 10) {
                                            Image(systemName: "macwindow")
                                                .font(.system(size: 16, weight: .medium))
                                            Text(isEnglish ? "Open RoughRider3 window" : "Открыть окно RoughRider3")
                                                .font(.system(size: 16, weight: .medium))
                                            Spacer()
                                        }
                                        .foregroundColor(PulseTheme.accent)
                                        .padding(.horizontal, 16)
                                        .padding(.vertical, 13)
                                    }
                                }

                                if playback.dspSettings.compressorMode == .builtIn || playback.auv3Status != .available {
                                    Divider().background(Color.white.opacity(0.08)).padding(.leading, 16)

                                    HStack(spacing: 8) {
                                        Text(isEnglish ? "C++ Profile" : "Профиль C++")
                                            .font(.system(size: 16, weight: .medium))
                                            .foregroundColor(.white)
                                            .lineLimit(1)
                                        Spacer(minLength: 8)
                                        Picker("", selection: Binding(
                                            get: { playback.dspSettings.compressorPreset },
                                            set: { preset in
                                                let defaults = preset.defaultParams()
                                                var next = playback.dspSettings
                                                next.compressorPreset = preset
                                                next.compressorThresholdDb = defaults.thresholdDb
                                                next.compressorRatio = defaults.ratio
                                                next.compressorAttackMs = defaults.attackMs
                                                next.compressorReleaseMs = defaults.releaseMs
                                                next.compressorMix = defaults.mix
                                                playback.dspSettings = next
                                            }
                                        )) {
                                            ForEach(BuiltInCompressorPreset.allCases) { preset in
                                                Text(preset.title)
                                                    .lineLimit(1)
                                                    .tag(preset)
                                            }
                                        }
                                        .labelsHidden()
                                        .tint(PulseTheme.accent)
                                        .fixedSize(horizontal: true, vertical: false)
                                    }
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 8)

                                    Divider().background(Color.white.opacity(0.08)).padding(.leading, 16)

                                    Button {
                                        withAnimation(.easeInOut(duration: 0.2)) {
                                            showCompDetails.toggle()
                                        }
                                    } label: {
                                        HStack {
                                            Text(showCompDetails ? (isEnglish ? "Hide C++ parameters" : "Скрыть параметры C++") : (isEnglish ? "C++ compressor parameters" : "Параметры C++ компрессора"))
                                                .font(.system(size: 15.5, weight: .medium))
                                                .foregroundColor(PulseTheme.accent)
                                            Spacer()
                                            Image(systemName: showCompDetails ? "chevron.up" : "chevron.down")
                                                .font(.system(size: 13, weight: .semibold))
                                                .foregroundColor(PulseTheme.accent)
                                        }
                                        .padding(.horizontal, 16)
                                        .padding(.vertical, 13)
                                    }

                                    if showCompDetails {
                                        Divider().background(Color.white.opacity(0.08))

                                        VStack(spacing: 12) {
                                            CompressorGainReductionMeterView(
                                                active: scenePhase == .active
                                                    && playback.isPlaying
                                                    && !playback.dspSettings.compressorBypass
                                                    && !playback.dspSettings.globalBypass
                                                    && playback.dspSettings.compressorMode == .builtIn,
                                                label: isEnglish ? "Gain Reduction" : "Снижение усиления",
                                                readGrDb: { playback.compressorGainReductionDb }
                                            )

                                            compParamSlider(
                                                label: "Threshold",
                                                valueText: String(format: "%.1f dB", playback.dspSettings.compressorThresholdDb),
                                                value: Binding(
                                                    get: { Double(playback.dspSettings.compressorThresholdDb) },
                                                    set: { playback.dspSettings.compressorThresholdDb = Float(($0 * 2).rounded() / 2) }
                                                ),
                                                range: -40.0...0.0,
                                                step: 0.5
                                            )

                                            compParamSlider(
                                                label: "Ratio",
                                                valueText: String(format: "%.1f:1", playback.dspSettings.compressorRatio),
                                                value: Binding(
                                                    get: { Double(playback.dspSettings.compressorRatio) },
                                                    set: { playback.dspSettings.compressorRatio = Float(($0 * 2).rounded() / 2) }
                                                ),
                                                range: 1.0...20.0,
                                                step: 0.5
                                            )

                                            compParamSlider(
                                                label: "Attack",
                                                valueText: "\(Int(playback.dspSettings.compressorAttackMs.rounded())) \(isEnglish ? "ms" : "мс")",
                                                value: Binding(
                                                    get: { Double(playback.dspSettings.compressorAttackMs) },
                                                    set: { playback.dspSettings.compressorAttackMs = Float($0.rounded()) }
                                                ),
                                                range: 1.0...100.0,
                                                step: 1.0
                                            )

                                            compParamSlider(
                                                label: "Release",
                                                valueText: "\(Int(playback.dspSettings.compressorReleaseMs.rounded())) \(isEnglish ? "ms" : "мс")",
                                                value: Binding(
                                                    get: { Double(playback.dspSettings.compressorReleaseMs) },
                                                    set: { playback.dspSettings.compressorReleaseMs = Float(($0 / 5.0).rounded() * 5.0) }
                                                ),
                                                range: 10.0...500.0,
                                                step: 5.0
                                            )

                                            compParamSlider(
                                                label: "Makeup",
                                                valueText: String(format: "%+.1f dB", playback.dspSettings.compressorMakeupDb),
                                                value: Binding(
                                                    get: { Double(playback.dspSettings.compressorMakeupDb) },
                                                    set: { playback.dspSettings.compressorMakeupDb = Float(($0 * 2).rounded() / 2) }
                                                ),
                                                range: -12.0...24.0,
                                                step: 0.5
                                            )

                                            compParamSlider(
                                                label: "Sidechain HPF",
                                                valueText: "\(Int(playback.dspSettings.compressorSidechainHpfHz.rounded())) Hz",
                                                value: Binding(
                                                    get: { Double(playback.dspSettings.compressorSidechainHpfHz) },
                                                    set: { playback.dspSettings.compressorSidechainHpfHz = Float(($0 / 5.0).rounded() * 5.0) }
                                                ),
                                                range: 20.0...500.0,
                                                step: 5.0
                                            )

                                            compParamSlider(
                                                label: "Mix",
                                                valueText: "\(Int((playback.dspSettings.compressorMix * 100).rounded()))%",
                                                value: Binding(
                                                    get: { Double(playback.dspSettings.compressorMix * 100) },
                                                    set: { playback.dspSettings.compressorMix = Float($0.rounded() / 100.0) }
                                                ),
                                                range: 0.0...100.0,
                                                step: 1.0
                                            )
                                        }
                                        .padding(.horizontal, 16)
                                        .padding(.vertical, 12)
                                    }
                                }
                            }
                            .pulseCardStyle(
                                oled: oledModeEnabled,
                                cornerRadius: 16,
                                surface: PulseTheme.settingsCardSurface(oled: oledModeEnabled)
                            )
                        }
    }

    private var equalizerSection: some View {
                        // Section 3: 10-band Parametric/Graphic EQ
                        VStack(alignment: .leading, spacing: 8) {
                            Text(isEnglish ? "Equalizer (10 bands)" : "Эквалайзер (10 полос)")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(PulseTheme.secondaryText)
                                .padding(.horizontal, 4)

                            VStack(spacing: 0) {
                                Toggle(isOn: $playback.dspSettings.eqBypass) {
                                    HStack(spacing: 8) {
                                        Text(isEnglish ? "EQ Bypass" : "Обход EQ")
                                            .font(.system(size: 16, weight: .medium))
                                            .foregroundColor(.white)
                                        if playback.dspSettings.eqBypass || playback.dspSettings.isEQFlat {
                                            Text(isEnglish ? "Zero-CPU" : "0% CPU")
                                                .font(.system(size: 11, weight: .semibold))
                                                .foregroundColor(.green)
                                                .padding(.horizontal, 7)
                                                .padding(.vertical, 2)
                                                .background(Color.green.opacity(0.15))
                                                .clipShape(Capsule())
                                        }
                                    }
                                }
                                .tint(PulseTheme.accent)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 11)

                                Divider().background(Color.white.opacity(0.08)).padding(.leading, 16)

                                Toggle(isOn: $playback.dspSettings.eqAutoPreamp) {
                                    HStack(spacing: 8) {
                                        Text(isEnglish ? "Auto-Preamp" : "Авто-преамп")
                                            .font(.system(size: 16, weight: .medium))
                                            .foregroundColor(.white)
                                        if playback.dspSettings.eqAutoPreamp && !playback.dspSettings.eqBypass && playback.dspSettings.eqAutoPreampDb < -0.05 {
                                            Text(String(format: "%.1f dB", playback.dspSettings.eqAutoPreampDb))
                                                .font(.system(size: 11, weight: .semibold).monospacedDigit())
                                                .foregroundColor(.orange)
                                                .padding(.horizontal, 7)
                                                .padding(.vertical, 2)
                                                .background(Color.orange.opacity(0.15))
                                                .clipShape(Capsule())
                                        }
                                    }
                                }
                                .tint(PulseTheme.accent)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 11)

                                Divider().background(Color.white.opacity(0.08)).padding(.leading, 16)

                                Button {
                                    withAnimation(.easeInOut(duration: 0.2)) {
                                        showEQDetails.toggle()
                                    }
                                } label: {
                                    HStack {
                                        Text(showEQDetails ? (isEnglish ? "Hide bands" : "Скрыть полосы") : (isEnglish ? "Adjust bands (32 Hz – 16 kHz)" : "Настроить полосы (32 Hz – 16 kHz)"))
                                            .font(.system(size: 15.5, weight: .medium))
                                            .foregroundColor(PulseTheme.accent)
                                        Spacer()
                                        Image(systemName: showEQDetails ? "chevron.up" : "chevron.down")
                                            .font(.system(size: 13, weight: .semibold))
                                            .foregroundColor(PulseTheme.accent)
                                    }
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 13)
                                }

                                if showEQDetails {
                                    Divider().background(Color.white.opacity(0.08))

                                    VStack(spacing: 10) {
                                        HStack(spacing: 8) {
                                            eqPresetButton("Flat", values: Array(repeating: 0, count: 10))
                                            eqPresetButton("Bass+", values: [5, 4, 2.5, 1, 0, 0, 0, 0, 0, 0])
                                            eqPresetButton("Vocal", values: [-2, -1, 0, 1.5, 3, 3.5, 2, 0.5, 0, 0])
                                            eqPresetButton("Club", values: [4, 3, 1, 0, -1, 0, 1.5, 2.5, 3, 2])
                                        }
                                        .padding(.top, 10)

                                        ForEach(0..<10, id: \.self) { idx in
                                            HStack(spacing: 10) {
                                                Text(DSPSettings.eqFrequencies[idx])
                                                    .font(.system(size: 12, weight: .medium).monospacedDigit())
                                                    .foregroundColor(PulseTheme.secondaryText)
                                                    .frame(width: 34, alignment: .leading)

                                                Slider(
                                                    value: Binding(
                                                        get: { Double(playback.dspSettings.eqBands[idx]) },
                                                        set: { playback.dspSettings.eqBands[idx] = Float(($0 * 2).rounded() / 2) }
                                                    ),
                                                    in: -12.0...12.0,
                                                    step: 0.5
                                                )
                                                .tint(PulseTheme.accent)

                                                Text(String(format: "%+.1f", playback.dspSettings.eqBands[idx]))
                                                    .font(.system(size: 12, weight: .medium).monospacedDigit())
                                                    .foregroundColor(.white.opacity(0.8))
                                                    .frame(width: 44, alignment: .trailing)
                                            }
                                        }
                                    }
                                    .padding(.horizontal, 16)
                                    .padding(.bottom, 14)
                                }
                            }
                            .pulseCardStyle(
                                oled: oledModeEnabled,
                                cornerRadius: 16,
                                surface: PulseTheme.settingsCardSurface(oled: oledModeEnabled)
                            )
                        }
    }

    private var postEqOutputSection: some View {
                        // Section 3.5: Выходной уровень (после EQ)
                        VStack(alignment: .leading, spacing: 8) {
                            Text(isEnglish ? "Output Level (Post-EQ)" : "Выходной уровень (после EQ)")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(PulseTheme.secondaryText)
                                .padding(.horizontal, 4)

                            VStack(spacing: 0) {
                                compParamSlider(
                                    label: isEnglish ? "Output Level" : "Уровень выхода",
                                    valueText: String(format: "%+.1f dB", playback.dspSettings.postEqOutputDb),
                                    value: Binding(
                                        get: { Double(playback.dspSettings.postEqOutputDb) },
                                        set: { playback.dspSettings.postEqOutputDb = Float(($0 * 2).rounded() / 2) }
                                    ),
                                    range: -18.0...12.0,
                                    step: 0.5
                                )
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)
                            }
                            .pulseCardStyle(
                                oled: oledModeEnabled,
                                cornerRadius: 16,
                                surface: PulseTheme.settingsCardSurface(oled: oledModeEnabled)
                            )
                        }
    }

    private var stereoStageSection: some View {
                        // Section 3.8: Стерео и сцена (Width, Bass Mono, Crossfeed, L/R Balance)
                        VStack(alignment: .leading, spacing: 8) {
                            Text(isEnglish ? "Stereo & Stage" : "Стерео и сцена")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(PulseTheme.secondaryText)
                                .padding(.horizontal, 4)

                            VStack(spacing: 12) {
                                // Stereo Width
                                VStack(spacing: 8) {
                                    HStack {
                                        Text(isEnglish ? "Stereo Width" : "Стерео ширина")
                                            .font(.system(size: 15, weight: .medium))
                                            .foregroundColor(.white)
                                        Spacer()
                                        Text(String(format: "%.2fx", playback.dspSettings.stereoWidth))
                                            .font(.system(size: 14, weight: .bold).monospacedDigit())
                                            .foregroundColor(PulseTheme.accent)
                                    }

                                    Slider(
                                        value: Binding(
                                            get: { Double(playback.dspSettings.stereoWidth) },
                                            set: { val in
                                                let snapped = (val * 100.0).rounded() / 100.0
                                                playback.dspSettings.stereoWidth = Float(min(2.0, max(0.0, snapped)))
                                            }
                                        ),
                                        in: 0.0...2.0
                                    )
                                    .tint(PulseTheme.accent)

                                    if abs(playback.dspSettings.stereoWidth - 1.0) > 0.005 {
                                        HStack {
                                            Spacer()
                                            Button(isEnglish ? "Reset to 1.00x" : "Сбросить на 1.00x") {
                                                playback.dspSettings.stereoWidth = 1.0
                                            }
                                            .font(.system(size: 13, weight: .semibold))
                                            .foregroundColor(PulseTheme.accent)
                                        }
                                    }
                                }

                                Divider().background(Color.white.opacity(0.08))

                                // Bass Mono
                                VStack(spacing: 8) {
                                    HStack {
                                        Text(isEnglish ? "Bass Mono" : "Bass Mono (саб-бас)")
                                            .font(.system(size: 15, weight: .medium))
                                            .foregroundColor(.white)
                                        Spacer()
                                        Text(
                                            playback.dspSettings.bassMonoHz < 20.0
                                                ? (isEnglish ? "Off" : "Выкл")
                                                : "\(Int(playback.dspSettings.bassMonoHz.rounded())) Hz"
                                        )
                                        .font(.system(size: 14, weight: .bold).monospacedDigit())
                                        .foregroundColor(PulseTheme.accent)
                                    }

                                    Slider(
                                        value: Binding(
                                            get: { playback.dspSettings.bassMonoHz < 20.0 ? 50.0 : Double(playback.dspSettings.bassMonoHz) },
                                            set: { val in
                                                let snapped: Float = val < 60.0 ? 0.0 : min(200.0, max(60.0, Float((val / 5.0).rounded() * 5.0)))
                                                playback.dspSettings.bassMonoHz = snapped
                                            }
                                        ),
                                        in: 50.0...200.0
                                    )
                                    .tint(PulseTheme.accent)

                                    if playback.dspSettings.bassMonoHz >= 20.0 {
                                        HStack {
                                            Spacer()
                                            Button(isEnglish ? "Reset" : "Сбросить") {
                                                playback.dspSettings.bassMonoHz = 0.0
                                            }
                                            .font(.system(size: 13, weight: .semibold))
                                            .foregroundColor(PulseTheme.accent)
                                        }
                                    }
                                }

                                Divider().background(Color.white.opacity(0.08))

                                // Crossfeed
                                VStack(spacing: 8) {
                                    HStack {
                                        Text(isEnglish ? "Crossfeed" : "Crossfeed (наушники)")
                                            .font(.system(size: 15, weight: .medium))
                                            .foregroundColor(.white)
                                        Spacer()
                                        Text(
                                            playback.dspSettings.crossfeedLevel < 0.005
                                                ? (isEnglish ? "Off" : "Выкл")
                                                : "\(Int((playback.dspSettings.crossfeedLevel * 100.0).rounded()))%"
                                        )
                                        .font(.system(size: 14, weight: .bold).monospacedDigit())
                                        .foregroundColor(PulseTheme.accent)
                                    }

                                    Slider(
                                        value: Binding(
                                            get: { Double(playback.dspSettings.crossfeedLevel) },
                                            set: { val in
                                                let snapped = (val * 20.0).rounded() / 20.0
                                                playback.dspSettings.crossfeedLevel = Float(min(1.0, max(0.0, snapped)))
                                            }
                                        ),
                                        in: 0.0...1.0
                                    )
                                    .tint(PulseTheme.accent)

                                    if playback.dspSettings.crossfeedLevel >= 0.005 {
                                        HStack {
                                            Spacer()
                                            Button(isEnglish ? "Reset" : "Сбросить") {
                                                playback.dspSettings.crossfeedLevel = 0.0
                                            }
                                            .font(.system(size: 13, weight: .semibold))
                                            .foregroundColor(PulseTheme.accent)
                                        }
                                    }
                                }

                                Divider().background(Color.white.opacity(0.08))

                                // L/R Balance
                                VStack(spacing: 8) {
                                    HStack {
                                        Text(isEnglish ? "L/R Balance" : "Баланс L/R")
                                            .font(.system(size: 15, weight: .medium))
                                            .foregroundColor(.white)
                                        Spacer()
                                        Text(
                                            abs(playback.dspSettings.balanceDb) < 0.05
                                                ? (isEnglish ? "Center" : "Центр")
                                                : (playback.dspSettings.balanceDb > 0
                                                    ? String(format: "L -%.1f dB", playback.dspSettings.balanceDb)
                                                    : String(format: "R -%.1f dB", -playback.dspSettings.balanceDb))
                                        )
                                        .font(.system(size: 14, weight: .bold).monospacedDigit())
                                        .foregroundColor(PulseTheme.accent)
                                    }

                                    Slider(
                                        value: Binding(
                                            get: { Double(playback.dspSettings.balanceDb) },
                                            set: { val in
                                                let snapped = Float(min(6.0, max(-6.0, (val * 2.0).rounded() / 2.0)))
                                                playback.dspSettings.balanceDb = abs(snapped) < 0.05 ? 0.0 : snapped
                                            }
                                        ),
                                        in: -6.0...6.0
                                    )
                                    .tint(PulseTheme.accent)

                                    if abs(playback.dspSettings.balanceDb) >= 0.05 {
                                        HStack {
                                            Spacer()
                                            Button(isEnglish ? "Reset" : "Сбросить") {
                                                playback.dspSettings.balanceDb = 0.0
                                            }
                                            .font(.system(size: 13, weight: .semibold))
                                            .foregroundColor(PulseTheme.accent)
                                        }
                                    }
                                }
                            }
                            .padding(.horizontal, 16)
                            .padding(.vertical, 12)
                            .pulseCardStyle(
                                oled: oledModeEnabled,
                                cornerRadius: 16,
                                surface: PulseTheme.settingsCardSurface(oled: oledModeEnabled)
                            )

                            Text(
                                isEnglish
                                    ? "All controls run in Zero-CPU Bypass at defaults (Width 1.00x, Bass Mono off, Crossfeed 0%, Balance center)."
                                    : "Все параметры работают в Zero-CPU Bypass при значениях по умолчанию (Width 1.00x, Bass Mono выкл, Crossfeed 0%, Balance центр)."
                            )
                            .font(.system(size: 12.5))
                            .foregroundColor(PulseTheme.tertiaryText)
                            .padding(.horizontal, 6)
                        }
    }

    private var clippingProtectionSection: some View {
                        // Section 4: Защита от клиппинга
                        VStack(alignment: .leading, spacing: 8) {
                            Text(isEnglish ? "Clipping Protection" : "Защита от клиппинга")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(PulseTheme.secondaryText)
                                .padding(.horizontal, 4)

                            VStack(spacing: 0) {
                                Toggle(isOn: $playback.dspSettings.limiterEnabled) {
                                    Text(isEnglish ? "Anti-Clip Limiter (-0.5 dB)" : "Анти-клип лимитер (-0.5 дБ)")
                                        .font(.system(size: 16, weight: .medium))
                                        .foregroundColor(.white)
                                }
                                .tint(PulseTheme.accent)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)

                                Divider().background(Color.white.opacity(0.08)).padding(.leading, 16)

                                Toggle(isOn: $playback.dspSettings.autoGainMatch) {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("Auto Gain Match (A/B)")
                                            .font(.system(size: 15, weight: .medium))
                                            .foregroundColor(.white)
                                        Text(
                                            isEnglish
                                                ? "Matches dry loudness when toggling BYPASS / DSP ON"
                                                : "Выравнивает громкость при сравнении BYPASS / DSP ON"
                                        )
                                        .font(.system(size: 12))
                                        .foregroundColor(PulseTheme.secondaryText)
                                    }
                                }
                                .tint(PulseTheme.accent)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)

                                Divider().background(Color.white.opacity(0.08)).padding(.leading, 16)

                                OutputPeakHeadroomMeterView(
                                    active: playback.isPlaying && !playback.dspSettings.globalBypass,
                                    label: isEnglish ? "Output Peak / Headroom" : "Пик выхода / Запас",
                                    setEnabled: { playback.setPeakMeterEnabled($0) },
                                    readPeakDb: { playback.outputPeakDb }
                                )
                                .padding(.horizontal, 16)
                                .padding(.vertical, 10)
                            }
                            .pulseCardStyle(
                                oled: oledModeEnabled,
                                cornerRadius: 16,
                                surface: PulseTheme.settingsCardSurface(oled: oledModeEnabled)
                            )

                            Text(isEnglish ? "Limits signal peaks at -0.5 dB after the mixer, preventing digital distortion." : "Ограничивает пики сигнала на уровне -0.5 dB после микшера, предотвращая цифровые искажения.")
                                .font(.system(size: 12.5))
                                .foregroundColor(PulseTheme.tertiaryText)
                                .padding(.horizontal, 6)
                        }
    }

    @ViewBuilder
    private var statusBadge: some View {
        switch playback.auv3Status {
        case .available:
            HStack(spacing: 6) {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundColor(.green)
                Text(isEnglish ? "Installed" : "Установлен")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundColor(.green)
            }
        case .notInstalled:
            HStack(spacing: 6) {
                Image(systemName: "info.circle.fill")
                    .foregroundColor(.orange)
                Text(isEnglish ? "Not installed (C++ Fallback)" : "Не установлен (Fallback C++)")
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(.orange)
            }
        case .loadFailed:
            HStack(spacing: 6) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .foregroundColor(.orange)
                Text(isEnglish ? "AUv3 Error (C++ Fallback)" : "Ошибка AUv3 (Fallback C++)")
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(.orange)
            }
        case .notChecked:
            ProgressView().tint(.white)
        @unknown default:
            EmptyView()
        }
    }

    private func compParamSlider(
        label: String,
        valueText: String,
        value: Binding<Double>,
        range: ClosedRange<Double>,
        step: Double
    ) -> some View {
        VStack(spacing: 4) {
            HStack {
                Text(label)
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(.white)
                Spacer()
                Text(valueText)
                    .font(.system(size: 13.5, weight: .medium).monospacedDigit())
                    .foregroundColor(PulseTheme.secondaryText)
            }
            Slider(value: value, in: range, step: step)
                .tint(PulseTheme.accent)
        }
    }

    private func eqPresetButton(_ title: String, values: [Float]) -> some View {
        Button {
            playback.dspSettings.eqBands = values
        } label: {
            Text(title)
                .font(.system(size: 12.5, weight: .semibold))
                .foregroundColor(.white)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 6)
                .background(Color.white.opacity(0.10))
                .clipShape(Capsule())
        }
    }
}

private struct OutputPeakHeadroomMeterView: View {
    @Environment(\.scenePhase) private var scenePhase
    let active: Bool
    let label: String
    let setEnabled: (Bool) -> Void
    let readPeakDb: () -> Float

    @State private var peakDb: Float = -96.0

    private var shouldPoll: Bool {
        active && scenePhase == .active
    }

    var body: some View {
        let fraction = CGFloat(min(1.0, max(0.0, (peakDb + 36.0) / 36.0)))
        let isClip = peakDb >= -0.1
        let barColor: Color = {
            if peakDb >= -0.5 { return .red }
            if peakDb >= -3.0 { return .orange }
            return .green
        }()

        VStack(alignment: .leading, spacing: 5) {
            HStack {
                Text(label)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(.white.opacity(0.72))
                Spacer()
                Text(peakDb <= -60.0 ? "—" : (isClip ? "CLIP" : String(format: "%+.1f dB", peakDb)))
                    .font(.system(size: 12.5, weight: .semibold).monospacedDigit())
                    .foregroundColor(isClip ? .red : (peakDb >= -3.0 ? .orange : .white.opacity(0.55)))
            }
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(Color.white.opacity(0.08))
                    Capsule()
                        .fill(barColor)
                        .frame(width: max(0, geo.size.width * fraction))
                }
                .drawingGroup()
            }
            .frame(height: 6)
        }
        .task(id: shouldPoll) {
            guard shouldPoll else {
                setEnabled(false)
                peakDb = -96.0
                return
            }
            setEnabled(true)
            defer { setEnabled(false) }
            while !Task.isCancelled {
                let next = min(12.0, max(-96.0, readPeakDb()))
                if abs(next - peakDb) >= 0.2 {
                    peakDb = next
                }
                try? await Task.sleep(nanoseconds: 150_000_000)
            }
        }
        .onDisappear {
            setEnabled(false)
        }
    }
}

private struct CompressorGainReductionMeterView: View {
    @Environment(\.scenePhase) private var scenePhase
    let active: Bool
    var label: String = "Gain Reduction"
    let readGrDb: () -> Float

    @State private var grDb: Float = 0.0

    private var shouldPoll: Bool {
        active && scenePhase == .active
    }

    var body: some View {
        let fraction = CGFloat(min(1.0, max(0.0, -grDb / 24.0)))
        VStack(alignment: .leading, spacing: 5) {
            HStack {
                Text(label)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(.white.opacity(0.72))
                Spacer()
                Text(String(format: "%.1f dB", grDb))
                    .font(.system(size: 12.5, weight: .semibold).monospacedDigit())
                    .foregroundColor(grDb <= -0.5 ? PulseTheme.accent : .white.opacity(0.5))
            }
            GeometryReader { geo in
                ZStack(alignment: .trailing) {
                    RoundedRectangle(cornerRadius: 3, style: .continuous)
                        .fill(Color.white.opacity(0.10))
                    if fraction > 0 {
                        RoundedRectangle(cornerRadius: 3, style: .continuous)
                            .fill(PulseTheme.accent)
                            .frame(width: geo.size.width * fraction)
                    }
                }
                .drawingGroup()
            }
            .frame(height: 6)
        }
        .padding(.vertical, 4)
        // Zero-idle-cost: only polls while sheet is open, params expanded, un-bypassed, playing & active.
        .task(id: shouldPoll) {
            guard shouldPoll else {
                grDb = 0.0
                return
            }
            while !Task.isCancelled {
                let next = min(0.0, max(-24.0, readGrDb()))
                if abs(next - grDb) >= 0.1 {
                    grDb = next
                }
                try? await Task.sleep(nanoseconds: 100_000_000)
            }
        }
    }
}
