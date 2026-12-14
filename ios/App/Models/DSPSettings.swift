import Foundation

enum CompressorModeOption: Int, Codable, CaseIterable, Identifiable, Sendable {
    case builtIn = 0
    case auv3 = 1

    var id: Int { rawValue }

    var title: String {
        switch self {
        case .builtIn: return "Встроенный C++"
        case .auv3:    return "AUv3 RoughRider3"
        }
    }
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
}

struct DSPSettings: Codable, Equatable, Sendable {
    var speed: Float = 1.00
    var compressorMode: CompressorModeOption = .auv3
    var compressorPreset: BuiltInCompressorPreset = .roughRiderPunch
    var compressorBypass: Bool = false
    var compressorOutputDb: Float = 0.0
    var eqBypass: Bool = false
    var eqBands: [Float] = Array(repeating: 0.0, count: 10)
    var limiterEnabled: Bool = true

    static let eqFrequencies: [String] = [
        "32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"
    ]

    var isEQFlat: Bool {
        eqBands.allSatisfy { abs($0) < 0.05 }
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
