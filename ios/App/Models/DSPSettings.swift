import Foundation

enum CompressorModeOption: Int, Codable, CaseIterable, Identifiable, Sendable {
    case auv3 = 1
    case builtIn = 0

    var id: Int { rawValue }

    var title: String {
        switch self {
        case .auv3:    return "AUv3 RoughRider3"
        case .builtIn: return "C++ (Fallback)"
        }
    }
}

enum ReplayGainMode: Int, Codable, CaseIterable, Identifiable, Sendable {
    case off = 0
    case track = 1
    case album = 2

    var id: Int { rawValue }

    func localizedTitle(isEnglish: Bool) -> String {
        switch self {
        case .off:   return isEnglish ? "Off" : "Выкл"
        case .track: return isEnglish ? "Track" : "Трек"
        case .album: return isEnglish ? "Album" : "Альбом"
        }
    }
}

struct CompressorPresetParams: Sendable, Equatable {
    let thresholdDb: Float
    let ratio: Float
    let attackMs: Float
    let releaseMs: Float
    let mix: Float
}

enum BuiltInCompressorPreset: Int, Codable, CaseIterable, Identifiable, Sendable {
    case roughRiderPunch = 0
    case warmGlue = 1
    case vocalPress = 2
    case heavySmash = 3

    var id: Int { rawValue }

    var title: String {
        switch self {
        case .roughRiderPunch: return "RoughRider Punch"
        case .warmGlue:        return "Warm Glue"
        case .vocalPress:      return "Vocal Press"
        case .heavySmash:      return "Heavy Smash"
        }
    }

    func defaultParams() -> CompressorPresetParams {
        switch self {
        case .roughRiderPunch: return CompressorPresetParams(thresholdDb: -16.0, ratio: 2.0, attackMs: 50.0, releaseMs: 80.0, mix: 0.50)
        case .warmGlue:        return CompressorPresetParams(thresholdDb: -14.0, ratio: 2.5, attackMs: 20.0, releaseMs: 140.0, mix: 0.80)
        case .vocalPress:      return CompressorPresetParams(thresholdDb: -18.0, ratio: 3.5, attackMs: 8.0, releaseMs: 100.0, mix: 0.90)
        case .heavySmash:      return CompressorPresetParams(thresholdDb: -22.0, ratio: 7.0, attackMs: 3.0, releaseMs: 60.0, mix: 0.90)
        }
    }
}

struct DSPSettings: Codable, Equatable, Sendable {
    var speed: Float = 1.00
    var compressorMode: CompressorModeOption = .auv3
    var compressorPreset: BuiltInCompressorPreset = .roughRiderPunch
    var compressorBypass: Bool = false
    var compressorThresholdDb: Float = -16.0
    var compressorRatio: Float = 2.0
    var compressorAttackMs: Float = 50.0
    var compressorReleaseMs: Float = 80.0
    var compressorMakeupDb: Float = 4.0
    var compressorSidechainHpfHz: Float = 160.0
    var compressorMix: Float = 0.50
    var compressorOutputDb: Float = -2.5
    var postEqOutputDb: Float = 0.0
    var eqBypass: Bool = false
    var eqAutoPreamp: Bool = false
    var eqBands: [Float] = Array(repeating: 0.0, count: 10)
    var limiterEnabled: Bool = false
    var stereoWidth: Float = 1.00
    var bassMonoHz: Float = 0.0
    var balanceDb: Float = 0.0
    var crossfeedLevel: Float = 0.0
    var autoGainMatch: Bool = false
    var replayGainMode: ReplayGainMode = .off
    var replayGainPreampDb: Float = 0.0
    var globalBypass: Bool = false

    static let eqFrequencies: [String] = [
        "32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"
    ]

    var isEQFlat: Bool {
        eqBands.allSatisfy { abs($0) < 0.05 }
    }

    var eqAutoPreampDb: Float {
        guard eqAutoPreamp && !eqBypass else { return 0.0 }
        return -(eqBands.max().map { max(0.0, $0) } ?? 0.0)
    }

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        speed = try c.decodeIfPresent(Float.self, forKey: .speed) ?? 1.00
        compressorMode = try c.decodeIfPresent(CompressorModeOption.self, forKey: .compressorMode) ?? .auv3
        compressorPreset = try c.decodeIfPresent(BuiltInCompressorPreset.self, forKey: .compressorPreset) ?? .roughRiderPunch
        let defaults = compressorPreset.defaultParams()
        compressorBypass = try c.decodeIfPresent(Bool.self, forKey: .compressorBypass) ?? false
        compressorThresholdDb = try c.decodeIfPresent(Float.self, forKey: .compressorThresholdDb) ?? defaults.thresholdDb
        compressorRatio = try c.decodeIfPresent(Float.self, forKey: .compressorRatio) ?? defaults.ratio
        compressorAttackMs = try c.decodeIfPresent(Float.self, forKey: .compressorAttackMs) ?? defaults.attackMs
        compressorReleaseMs = try c.decodeIfPresent(Float.self, forKey: .compressorReleaseMs) ?? defaults.releaseMs
        compressorMakeupDb = try c.decodeIfPresent(Float.self, forKey: .compressorMakeupDb) ?? 4.0
        compressorSidechainHpfHz = try c.decodeIfPresent(Float.self, forKey: .compressorSidechainHpfHz) ?? 160.0
        compressorMix = try c.decodeIfPresent(Float.self, forKey: .compressorMix) ?? defaults.mix
        compressorOutputDb = try c.decodeIfPresent(Float.self, forKey: .compressorOutputDb) ?? -2.5
        postEqOutputDb = try c.decodeIfPresent(Float.self, forKey: .postEqOutputDb) ?? 0.0
        eqBypass = try c.decodeIfPresent(Bool.self, forKey: .eqBypass) ?? false
        eqAutoPreamp = try c.decodeIfPresent(Bool.self, forKey: .eqAutoPreamp) ?? false
        let decodedBands = try c.decodeIfPresent([Float].self, forKey: .eqBands) ?? Array(repeating: 0.0, count: 10)
        eqBands = decodedBands.count == 10 ? decodedBands : Array(repeating: 0.0, count: 10)
        limiterEnabled = try c.decodeIfPresent(Bool.self, forKey: .limiterEnabled) ?? false
        let rawWidth = try c.decodeIfPresent(Float.self, forKey: .stereoWidth) ?? 1.00
        stereoWidth = rawWidth.isFinite ? min(2.0, max(0.0, rawWidth)) : 1.00
        let rawBassMono = try c.decodeIfPresent(Float.self, forKey: .bassMonoHz) ?? 0.0
        bassMonoHz = (!rawBassMono.isFinite || rawBassMono < 20.0) ? 0.0 : min(200.0, max(60.0, rawBassMono))
        let rawBalance = try c.decodeIfPresent(Float.self, forKey: .balanceDb) ?? 0.0
        balanceDb = rawBalance.isFinite ? min(6.0, max(-6.0, rawBalance)) : 0.0
        let rawCrossfeed = try c.decodeIfPresent(Float.self, forKey: .crossfeedLevel) ?? 0.0
        crossfeedLevel = rawCrossfeed.isFinite ? min(1.0, max(0.0, rawCrossfeed)) : 0.0
        autoGainMatch = try c.decodeIfPresent(Bool.self, forKey: .autoGainMatch) ?? false
        replayGainMode = try c.decodeIfPresent(ReplayGainMode.self, forKey: .replayGainMode) ?? .off
        let rawPreamp = try c.decodeIfPresent(Float.self, forKey: .replayGainPreampDb) ?? 0.0
        replayGainPreampDb = rawPreamp.isFinite ? min(12.0, max(-12.0, rawPreamp)) : 0.0
        globalBypass = try c.decodeIfPresent(Bool.self, forKey: .globalBypass) ?? false
    }

    private static let defaultsKey = "PulseDSP.DSPSettings.v1"

    static func load() -> DSPSettings {
        guard let data = UserDefaults.standard.data(forKey: defaultsKey),
              var decoded = try? JSONDecoder().decode(DSPSettings.self, from: data) else {
            return DSPSettings()
        }
        if decoded.eqBands.count != 10 {
            decoded.eqBands = Array(repeating: 0.0, count: 10)
        }
        return decoded
    }

    func save() {
        if let data = try? JSONEncoder().encode(self) {
            UserDefaults.standard.set(data, forKey: Self.defaultsKey)
        }
    }
}
