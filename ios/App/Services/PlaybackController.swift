import AVFoundation
import Foundation
import MediaPlayer
import UIKit

enum RepeatMode: Int, CaseIterable {
    case off = 0
    case all = 1
    case one = 2

    mutating func cycle() {
        self = RepeatMode(rawValue: (rawValue + 1) % 3) ?? .off
    }
}

private struct PersistedPlaybackState: Codable {
    let queueTrackIds: [String]
    let originalQueueTrackIds: [String]
    let currentTrackId: String?
    let currentIndex: Int
    let positionSeconds: TimeInterval
    let isShuffleEnabled: Bool
    let repeatModeRaw: Int
    let longTrackPositions: [String: TimeInterval]?
}

final class PlaybackProgressModel: ObservableObject {
    @Published var currentTime: TimeInterval = 0
    @Published var duration: TimeInterval = 0
}

@MainActor
final class PlaybackController: ObservableObject {
    @Published private(set) var queue: [Track] = []
    @Published private(set) var currentIndex: Int = -1
    @Published private(set) var currentTrack: Track?
    @Published private(set) var isPlaying: Bool = false
    let progress = PlaybackProgressModel()
    var currentTime: TimeInterval {
        get { progress.currentTime }
        set { progress.currentTime = newValue }
    }
    var duration: TimeInterval {
        get { progress.duration }
        set { progress.duration = newValue }
    }
    @Published var isShuffleEnabled: Bool = false
    @Published var repeatMode: RepeatMode = .off {
        didSet {
            if !isRestoringState {
                persistStateNow()
            }
        }
    }

    @Published var dspSettings: DSPSettings {
        didSet {
            scheduleDspSettingsSave()
            let oldRate: Float = oldValue.globalBypass ? 1.0 : oldValue.speed
            let newRate: Float = dspSettings.globalBypass ? 1.0 : dspSettings.speed
            applyDSPSettings(publishNowPlaying: oldRate != newRate)
        }
    }

    @Published private(set) var auv3Status: PulseAUv3Status = .notChecked
    @Published private(set) var actualIOBufferMs: Double = 23.0
    @Published private(set) var hardwareSampleRate: Double = 48000.0
    @Published private(set) var activeFormatLabel: String = "PCM"
    @Published private(set) var seekRevision: Int = 0
    @Published private(set) var sleepTimerEndDate: Date? = nil
    @Published private(set) var sleepTimerEndOfTrack: Bool = false

    var isSleepTimerActive: Bool {
        sleepTimerEndOfTrack || sleepTimerEndDate != nil
    }

    var sleepTimerRemainingSeconds: Int {
        guard let end = sleepTimerEndDate else { return 0 }
        return max(0, Int(ceil(end.timeIntervalSinceNow)))
    }

    var onTrackChangedForLyrics: ((Track?) -> Void)?

    static let longTrackPositionThresholdSec: TimeInterval = 600.0 // 10 minutes
    private static let sleepFadeDurationSec: TimeInterval = 6.0

    private let engine = PulseAudioEngine()
    let replayGainManager = ReplayGainManager()
    private weak var library: LibraryManager?
    private var uiTimer: Timer?
    private var dspSaveWorkItem: DispatchWorkItem?
    private var sleepDispatchTimer: DispatchSourceTimer?
    private var sleepFadeTask: Task<Void, Never>?
    private let statePersistQueue = DispatchQueue(label: "dev.shelt33r.PulseDSP.playbackState", qos: .utility)
    private var longTrackPositions: [String: TimeInterval] = [:]
    private var isForeground: Bool = true
    private var isHighFreqProgress: Bool = false
    private var originalQueueBeforeShuffle: [Track] = []
    private var isRestoringState: Bool = false

    // Event-driven play count tracking (zero polling timers).
    private static let minPlayCountThresholdSec: TimeInterval = 5.0
    private static let maxPlayCountThresholdSec: TimeInterval = 30.0
    private var playTrackingTrack: Track?
    private var playTrackingAccumSec: TimeInterval = 0.0
    private var playTrackingSegmentStart: TimeInterval?
    private var playTrackingRecorded: Bool = false
    private var hasUserPlaybackAction: Bool = false

    deinit {
        uiTimer?.invalidate()
        uiTimer = nil
        sleepDispatchTimer?.cancel()
        sleepDispatchTimer = nil
        sleepFadeTask?.cancel()
        sleepFadeTask = nil
        engine.shutdown()
    }

    private var playbackStateURL: URL {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let dir = appSupport.appendingPathComponent("PulseDSP", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("playback_state.json")
    }

    private static var remoteCommandsRegistered = false
    private static weak var activeRemoteTarget: PlaybackController?

    static func configureAudioSessionCategory() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default, options: [])
    }

    static func activateAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default, options: [])
        try? session.setActive(true)
    }

    static func bindRemoteCommands(to controller: PlaybackController) {
        activeRemoteTarget = controller
        registerRemoteCommandsIfNeeded()
    }

    static func registerRemoteCommandsIfNeeded() {
        let center = MPRemoteCommandCenter.shared()

        center.playCommand.isEnabled = true
        center.pauseCommand.isEnabled = true
        center.togglePlayPauseCommand.isEnabled = true
        center.nextTrackCommand.isEnabled = true
        center.previousTrackCommand.isEnabled = true
        center.changePlaybackPositionCommand.isEnabled = true
        center.changePlaybackRateCommand.isEnabled = true
        center.changePlaybackRateCommand.supportedPlaybackRates = [0.5, 0.75, 1.0, 1.25, 1.5, 2.0]

        guard !remoteCommandsRegistered else { return }
        remoteCommandsRegistered = true

        center.playCommand.addTarget { _ in
            Task { @MainActor in PlaybackController.activeRemoteTarget?.play() }
            return .success
        }

        center.pauseCommand.addTarget { _ in
            Task { @MainActor in PlaybackController.activeRemoteTarget?.pause() }
            return .success
        }

        center.togglePlayPauseCommand.addTarget { _ in
            Task { @MainActor in PlaybackController.activeRemoteTarget?.togglePlayPause() }
            return .success
        }

        center.nextTrackCommand.addTarget { _ in
            Task { @MainActor in PlaybackController.activeRemoteTarget?.nextTrack() }
            return .success
        }

        center.previousTrackCommand.addTarget { _ in
            Task { @MainActor in PlaybackController.activeRemoteTarget?.previousTrack() }
            return .success
        }

        center.changePlaybackPositionCommand.addTarget { event in
            guard let posEvent = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            Task { @MainActor in PlaybackController.activeRemoteTarget?.seek(to: posEvent.positionTime) }
            return .success
        }

        center.changePlaybackRateCommand.addTarget { event in
            guard let rateEvent = event as? MPChangePlaybackRateCommandEvent else { return .commandFailed }
            Task { @MainActor in
                PlaybackController.activeRemoteTarget?.dspSettings.speed = max(0.5, min(2.0, rateEvent.playbackRate))
            }
            return .success
        }
    }

    init(library: LibraryManager) {
        self.library = library
        self.dspSettings = DSPSettings.load()

        Self.configureAudioSessionCategory()
        setupEngineCallbacks()
        Self.bindRemoteCommands(to: self)
        applyDSPSettings()
        refreshDiagnostics()
    }

    var auv3AudioUnit: AUAudioUnit? {
        engine.auv3AudioUnit
    }

    var outputLatencySeconds: TimeInterval {
        let session = AVAudioSession.sharedInstance()
        return max(0.0, session.outputLatency + session.ioBufferDuration)
    }

    var precisePositionSeconds: TimeInterval {
        max(0.0, engine.currentPositionSeconds)
    }

    private func setupEngineCallbacks() {
        engine.onTrackFinished = { [weak self] in
            Task { @MainActor [weak self] in
                self?.handleTrackFinished()
            }
        }
        engine.onPlaybackStateChanged = { [weak self] playing in
            Task { @MainActor [weak self] in
                guard let self = self else { return }
                self.isPlaying = playing
                if playing {
                    self.startPlayTrackingSegment()
                } else {
                    self.flushPlayTracking(keepRunning: false)
                }
                self.updateTimerState()
                self.publishNowPlayingInfo()
            }
        }
        engine.onRoutePaused = { [weak self] in
            Task { @MainActor [weak self] in
                guard let self = self else { return }
                self.flushPlayTracking(keepRunning: false)
                self.isPlaying = false
                self.updateTimerState()
                self.publishNowPlayingInfo()
            }
        }
    }

    // MARK: - Scene Phase / Background Energy Optimization

    func handleScenePhaseChange(isActive: Bool) {
        guard isForeground != isActive else { return }
        isForeground = isActive
        engine.updateBufferDuration(forBackground: !isActive)
        refreshDiagnostics()
        updateTimerState()
        if isActive {
            if currentTrack != nil {
                publishNowPlayingInfo()
            }
        } else {
            flushPendingDspSettingsSave()
            persistStateNow(sync: true)
        }
    }

    private func scheduleDspSettingsSave() {
        dspSaveWorkItem?.cancel()
        let work = DispatchWorkItem { [weak self] in
            Task { @MainActor [weak self] in
                guard let self = self else { return }
                self.dspSaveWorkItem = nil
                self.dspSettings.save()
            }
        }
        dspSaveWorkItem = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35, execute: work)
    }

    private func flushPendingDspSettingsSave() {
        guard dspSaveWorkItem != nil else { return }
        dspSaveWorkItem?.cancel()
        dspSaveWorkItem = nil
        dspSettings.save()
    }

    func setHighFrequencyProgressEnabled(_ enabled: Bool) {
        guard isHighFreqProgress != enabled else { return }
        isHighFreqProgress = enabled
        if enabled && isForeground && isPlaying {
            currentTime = engine.currentPositionSeconds
        }
        updateTimerState()
    }

    func setPowerSavingMode(_ enabled: Bool) {
        engine.setPowerSavingMode(enabled)
        refreshDiagnostics()
    }

    private func refreshDiagnostics() {
        actualIOBufferMs = engine.actualIOBufferMs
        hardwareSampleRate = engine.hardwareSampleRate
        auv3Status = engine.auv3Status
    }

    func refreshAUv3Status() {
        engine.refreshAUv3Availability { [weak self] status in
            Task { @MainActor [weak self] in
                self?.auv3Status = status
            }
        }
    }

    func saveAUv3StateSnapshot() {
        engine.saveAUv3StateSnapshot()
    }

    // MARK: - Queue & Transport

    func playTrack(_ track: Track, in list: [Track], startShuffled: Bool = false) {
        hasUserPlaybackAction = true
        // Cancel sleep timer when the playback queue is replaced.
        cancelSleepTimer()
        if startShuffled {
            isShuffleEnabled = true
            originalQueueBeforeShuffle = list
            var shuffled = list.filter { $0.id != track.id }.shuffled()
            shuffled.insert(track, at: 0)
            queue = shuffled
            currentIndex = 0
        } else {
            originalQueueBeforeShuffle = list
            if isShuffleEnabled {
                var shuffled = list.filter { $0.id != track.id }.shuffled()
                shuffled.insert(track, at: 0)
                queue = shuffled
                currentIndex = 0
            } else {
                queue = list
                currentIndex = list.firstIndex(of: track) ?? 0
            }
        }
        loadAndPlayCurrent()
    }

    func jumpToQueueIndex(_ index: Int) {
        guard queue.indices.contains(index) else { return }
        hasUserPlaybackAction = true
        currentIndex = index
        loadAndPlayCurrent()
    }

    func moveQueueItems(from source: IndexSet, to destination: Int) {
        let activeID = currentTrack?.id
        queue.move(fromOffsets: source, toOffset: destination)
        if let activeID = activeID, let newIdx = queue.firstIndex(where: { $0.id == activeID }) {
            currentIndex = newIdx
        }
        persistStateNow()
    }

    func togglePlayPause() {
        if currentTrack == nil, let first = library?.tracks.first {
            playTrack(first, in: library?.tracks ?? [first])
            return
        }
        if isPlaying {
            pause()
        } else {
            play()
        }
    }

    func play() {
        guard currentTrack != nil else { return }
        Self.activateAudioSession()
        engine.play()
        isPlaying = true
        if playTrackingTrack?.id != currentTrack?.id {
            beginPlayTracking(for: currentTrack, playing: true)
        } else {
            startPlayTrackingSegment()
        }
        updateTimerState()
        publishNowPlayingInfo()
    }

    func pause() {
        // Cancel sleep timer on manual pause.
        cancelSleepTimer()
        flushPlayTracking(keepRunning: false)
        engine.pause()
        isPlaying = false
        if engine.durationSeconds > 0 {
            currentTime = engine.currentPositionSeconds
        }
        updateTimerState()
        publishNowPlayingInfo()
        persistStateNow()
    }

    // MARK: - Sleep Timer (single DispatchSourceTimer, zero polling)

    func startSleepTimer(minutes: Int) {
        cancelSleepTimer()
        let clampedMinutes = max(1, min(minutes, 720))
        let totalSec = TimeInterval(clampedMinutes * 60)
        sleepTimerEndOfTrack = false
        sleepTimerEndDate = Date().addingTimeInterval(totalSec)

        let waitSec = max(0.0, totalSec - Self.sleepFadeDurationSec)
        let timer = DispatchSource.makeTimerSource(queue: .main)
        timer.schedule(deadline: .now() + waitSec)
        timer.setEventHandler { [weak self] in
            Task { @MainActor [weak self] in
                self?.beginSleepFadeAndPause()
            }
        }
        sleepDispatchTimer = timer
        timer.resume()
    }

    func setSleepTimerEndOfTrack() {
        cancelSleepTimer()
        sleepTimerEndOfTrack = true
    }

    func cancelSleepTimer() {
        sleepDispatchTimer?.cancel()
        sleepDispatchTimer = nil
        sleepFadeTask?.cancel()
        sleepFadeTask = nil
        sleepTimerEndDate = nil
        sleepTimerEndOfTrack = false
        engine.setFadeMultiplier(1.0)
    }

    private func beginSleepFadeAndPause() {
        sleepDispatchTimer?.cancel()
        sleepDispatchTimer = nil
        sleepFadeTask?.cancel()
        sleepFadeTask = Task { @MainActor [weak self] in
            guard let self = self else { return }
            let steps = 20
            let stepNs = UInt64((Self.sleepFadeDurationSec / Double(steps)) * 1_000_000_000.0)
            for i in 1...steps {
                if Task.isCancelled {
                    self.engine.setFadeMultiplier(1.0)
                    return
                }
                let mul = Float(max(0.0, 1.0 - Double(i) / Double(steps)))
                self.engine.setFadeMultiplier(mul)
                try? await Task.sleep(nanoseconds: stepNs)
            }
            guard !Task.isCancelled else {
                self.engine.setFadeMultiplier(1.0)
                return
            }
            self.sleepTimerEndDate = nil
            self.sleepTimerEndOfTrack = false
            self.flushPlayTracking(keepRunning: false)
            self.engine.pause()
            self.isPlaying = false
            self.engine.setFadeMultiplier(1.0)
            self.updateTimerState()
            self.publishNowPlayingInfo()
            self.persistStateNow()
        }
    }

    func nextTrack() {
        guard !queue.isEmpty else { return }
        if repeatMode == .one {
            restartPlayTracking(playing: isPlaying)
            seek(to: 0)
            return
        }
        if currentIndex + 1 < queue.count {
            currentIndex += 1
            loadAndPlayCurrent()
        } else if repeatMode == .all {
            currentIndex = 0
            loadAndPlayCurrent()
        } else {
            pause()
            seek(to: 0)
        }
    }

    func previousTrackForce() {
        guard !queue.isEmpty else { return }
        if currentIndex - 1 >= 0 {
            currentIndex -= 1
            loadAndPlayCurrent()
        } else if repeatMode == .all {
            currentIndex = queue.count - 1
            loadAndPlayCurrent()
        } else {
            seek(to: 0)
        }
    }

    func previousTrack() {
        guard !queue.isEmpty else { return }
        if engine.currentPositionSeconds > 3.0 {
            seek(to: 0)
            if !isPlaying { play() }
            return
        }
        if currentIndex - 1 >= 0 {
            currentIndex -= 1
            loadAndPlayCurrent()
        } else if repeatMode == .all {
            currentIndex = queue.count - 1
            loadAndPlayCurrent()
        } else {
            seek(to: 0)
            if !isPlaying { play() }
        }
    }

    func seek(to seconds: TimeInterval) {
        flushPlayTracking(keepRunning: isPlaying)
        let clamped = duration > 0 ? max(0, min(seconds, duration)) : max(0, seconds)
        engine.seek(toSeconds: clamped)
        currentTime = clamped
        seekRevision &+= 1
        publishNowPlayingInfo(elapsedOverride: clamped)
        persistStateNow()
    }

    func toggleShuffle() {
        isShuffleEnabled.toggle()
        guard let active = currentTrack else {
            persistStateNow()
            return
        }
        if isShuffleEnabled {
            if originalQueueBeforeShuffle.isEmpty {
                originalQueueBeforeShuffle = queue
            }
            var rest = originalQueueBeforeShuffle.filter { $0.id != active.id }.shuffled()
            rest.insert(active, at: 0)
            queue = rest
            currentIndex = 0
        } else if !originalQueueBeforeShuffle.isEmpty {
            queue = originalQueueBeforeShuffle
            currentIndex = queue.firstIndex(of: active) ?? 0
        }
        persistStateNow()
    }

    private func handleTrackFinished() {
        flushPlayTracking(keepRunning: false)
        if let finished = currentTrack {
            longTrackPositions.removeValue(forKey: finished.id)
        }
        if sleepTimerEndOfTrack {
            sleepTimerEndOfTrack = false
            cancelSleepTimer()
            engine.pause()
            isPlaying = false
            currentTime = duration
            updateTimerState()
            publishNowPlayingInfo(elapsedOverride: duration)
            persistStateNow()
            return
        }
        if repeatMode == .one {
            Self.activateAudioSession()
            engine.play()
            isPlaying = true
            restartPlayTracking(playing: true)
            updateTimerState()
            seek(to: 0)
            return
        }
        if currentIndex + 1 < queue.count {
            currentIndex += 1
            loadAndPlayCurrent()
        } else if repeatMode == .all, !queue.isEmpty {
            currentIndex = 0
            loadAndPlayCurrent()
        } else {
            pause()
            seek(to: 0)
        }
    }

    private func loadAndPlayCurrent() {
        guard queue.indices.contains(currentIndex) else { return }
        let track = queue[currentIndex]
        if let prev = currentTrack, prev.id != track.id, prev.duration >= Self.longTrackPositionThresholdSec {
            let prevPos = engine.currentPositionSeconds
            if prevPos > 1.0 && prevPos < prev.duration - 2.0 {
                longTrackPositions[prev.id] = prevPos
            } else if prevPos >= prev.duration - 2.0 {
                longTrackPositions.removeValue(forKey: prev.id)
            }
        }
        let savedLongPos: TimeInterval = (track.duration >= Self.longTrackPositionThresholdSec)
            ? (longTrackPositions[track.id] ?? 0.0)
            : 0.0
        let initialPos = (savedLongPos > 1.0 && savedLongPos < track.duration - 2.0) ? savedLongPos : 0.0
        currentTrack = track
        currentTime = initialPos
        duration = track.duration
        activeFormatLabel = track.formatLabel
        seekRevision &+= 1
        onTrackChangedForLyrics?(track)
        applyCurrentReplayGain()
        prewarmBackdrop(for: track)

        Self.activateAudioSession()
        do {
            try engine.load(track.fileURL, initialPositionSeconds: initialPos, startPlaying: true)
            isPlaying = true
            beginPlayTracking(for: track, playing: true)
            Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: 150_000_000)
                guard let self = self, self.currentTrack?.id == track.id else { return }
                if self.engine.durationSeconds > 0 {
                    self.duration = self.engine.durationSeconds
                }
                self.activeFormatLabel = self.engine.sourceFormatLabel
                self.refreshDiagnostics()
                self.publishNowPlayingInfo()
            }
            updateTimerState()
            publishNowPlayingInfo(elapsedOverride: initialPos)
            persistStateNow()
        } catch {
            beginPlayTracking(for: nil, playing: false)
            isPlaying = false
            updateTimerState()
            publishNowPlayingInfo()
            persistStateNow()
        }
    }

    // MARK: - Queue & Playback State Persistence

    func persistStateNow(sync: Bool = false) {
        guard !isRestoringState else { return }
        let livePos: TimeInterval
        if let cur = currentTrack {
            let enginePos = engine.currentPositionSeconds
            livePos = (isPlaying || engine.durationSeconds > 0) ? max(0, enginePos) : max(0, currentTime)
            if cur.duration >= Self.longTrackPositionThresholdSec {
                if livePos > 1.0 && livePos < cur.duration - 2.0 {
                    longTrackPositions[cur.id] = livePos
                } else if livePos >= cur.duration - 2.0 {
                    longTrackPositions.removeValue(forKey: cur.id)
                }
            }
        } else {
            livePos = 0
        }

        let snapshot = PersistedPlaybackState(
            queueTrackIds: queue.map(\.id),
            originalQueueTrackIds: originalQueueBeforeShuffle.map(\.id),
            currentTrackId: currentTrack?.id,
            currentIndex: currentIndex,
            positionSeconds: livePos,
            isShuffleEnabled: isShuffleEnabled,
            repeatModeRaw: repeatMode.rawValue,
            longTrackPositions: longTrackPositions.isEmpty ? nil : longTrackPositions
        )
        let url = playbackStateURL
        let writeBlock = {
            if let data = try? JSONEncoder().encode(snapshot) {
                try? data.write(to: url, options: .atomic)
            }
        }
        if sync {
            statePersistQueue.sync(execute: writeBlock)
        } else {
            statePersistQueue.async(execute: writeBlock)
        }
    }

    func restorePersistedQueue() {
        guard !hasUserPlaybackAction, currentTrack == nil else { return }
        guard let data = try? Data(contentsOf: playbackStateURL),
              let saved = try? JSONDecoder().decode(PersistedPlaybackState.self, from: data),
              !saved.queueTrackIds.isEmpty else {
            return
        }

        let allTracks = library?.tracks ?? []
        guard !allTracks.isEmpty else { return }
        let byId = Dictionary(allTracks.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })

        let restoredQueue = saved.queueTrackIds.compactMap { byId[$0] }
        guard !restoredQueue.isEmpty else { return }

        let restoredOriginal = saved.originalQueueTrackIds.compactMap { byId[$0] }
        let matchedTrackIndex = saved.currentTrackId.flatMap { tid in
            restoredQueue.firstIndex(where: { $0.id == tid })
        }
        var resolvedIndex = matchedTrackIndex ?? max(0, min(saved.currentIndex, restoredQueue.count - 1))
        var track = restoredQueue[resolvedIndex]
        var restoredPos = (matchedTrackIndex != nil && saved.positionSeconds.isFinite)
            ? max(0.0, saved.positionSeconds)
            : 0.0

        // Silently fall back to queue start if the saved track file no longer exists.
        if !FileManager.default.fileExists(atPath: track.fileURL.path) {
            resolvedIndex = 0
            track = restoredQueue[0]
            restoredPos = 0.0
        }

        isRestoringState = true
        defer { isRestoringState = false }

        if let savedLong = saved.longTrackPositions {
            longTrackPositions = savedLong
        }
        isShuffleEnabled = saved.isShuffleEnabled
        repeatMode = RepeatMode(rawValue: saved.repeatModeRaw) ?? .off
        originalQueueBeforeShuffle = restoredOriginal.isEmpty ? restoredQueue : restoredOriginal
        queue = restoredQueue
        currentIndex = resolvedIndex
        currentTrack = track
        duration = track.duration
        let clampedPos = track.duration > 0 ? min(restoredPos, track.duration) : restoredPos
        currentTime = clampedPos
        activeFormatLabel = track.formatLabel
        isPlaying = false
        beginPlayTracking(for: track, playing: false)
        seekRevision &+= 1
        onTrackChangedForLyrics?(track)
        prewarmBackdrop(for: track)

        _ = try? engine.load(track.fileURL, initialPositionSeconds: clampedPos, startPlaying: false)
        publishNowPlayingInfo(elapsedOverride: clampedPos)

        Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 150_000_000)
            guard let self = self, !self.hasUserPlaybackAction, self.currentTrack?.id == track.id else { return }
            if self.engine.durationSeconds > 0 {
                self.duration = self.engine.durationSeconds
            }
            self.activeFormatLabel = self.engine.sourceFormatLabel
            self.refreshDiagnostics()
            self.publishNowPlayingInfo()
        }
    }

    // MARK: - DSP Application

    func playNext(_ track: Track) {
        if queue.isEmpty || currentTrack == nil {
            playTrack(track, in: [track], startShuffled: false)
            return
        }
        let insertIdx = min(currentIndex + 1, queue.count)
        queue.insert(track, at: insertIdx)
        if !originalQueueBeforeShuffle.isEmpty {
            if let active = currentTrack,
               let origIdx = originalQueueBeforeShuffle.firstIndex(of: active) {
                originalQueueBeforeShuffle.insert(track, at: min(origIdx + 1, originalQueueBeforeShuffle.count))
            } else {
                originalQueueBeforeShuffle.append(track)
            }
        }
        persistStateNow()
    }

    func addToQueue(_ track: Track) {
        if queue.isEmpty || currentTrack == nil {
            playTrack(track, in: [track], startShuffled: false)
            return
        }
        queue.append(track)
        if !originalQueueBeforeShuffle.isEmpty {
            originalQueueBeforeShuffle.append(track)
        }
        persistStateNow()
    }

    func applyDSPSettings(publishNowPlaying: Bool = true) {
        engine.setAutoGainMatch(dspSettings.autoGainMatch)
        engine.setGlobalBypass(dspSettings.globalBypass)
        if dspSettings.globalBypass {
            engine.setSpeed(1.0)
            engine.setCompressorBypass(true)
            engine.setCompressorOutputGainDb(0.0)
            engine.setEQBypass(true)
            engine.setPostEqOutputGainDb(0.0)
            engine.setStereoWidth(1.0)
            engine.setBassMonoHz(0.0)
            engine.setBalanceDb(0.0)
            engine.setCrossfeedLevel(0.0)
            engine.setLimiterEnabled(false)
            applyCurrentReplayGain()
            refreshDiagnostics()
            if publishNowPlaying {
                publishNowPlayingInfo()
            }
            return
        }
        engine.setSpeed(dspSettings.speed)
        let mode: PulseCompressorMode = (dspSettings.compressorMode == .auv3) ? .auv3 : .builtIn
        engine.setCompressorMode(mode)
        engine.setCompressorPreset(dspSettings.compressorPreset.rawValue)
        engine.setCompressorThresholdDb(
            dspSettings.compressorThresholdDb,
            ratio: dspSettings.compressorRatio,
            attackMs: dspSettings.compressorAttackMs,
            releaseMs: dspSettings.compressorReleaseMs,
            mix: dspSettings.compressorMix
        )
        engine.setCompressorBypass(dspSettings.compressorBypass)
        engine.setCompressorOutputGainDb(dspSettings.compressorOutputDb)
        engine.setCompressorMakeupDb(dspSettings.compressorMakeupDb)
        engine.setCompressorSidechainHpfHz(dspSettings.compressorSidechainHpfHz)
        engine.setPostEqOutputGainDb(min(12.0, max(-18.0, dspSettings.postEqOutputDb + dspSettings.eqAutoPreampDb)))
        engine.setEQBypass(dspSettings.eqBypass)
        for (idx, gain) in dspSettings.eqBands.enumerated() {
            engine.setEQBand(idx, gainDb: gain)
        }
        engine.setLimiterEnabled(dspSettings.limiterEnabled)
        engine.setStereoWidth(dspSettings.stereoWidth)
        engine.setBassMonoHz(dspSettings.bassMonoHz)
        engine.setBalanceDb(dspSettings.balanceDb)
        engine.setCrossfeedLevel(dspSettings.crossfeedLevel)
        applyCurrentReplayGain()
        refreshDiagnostics()
        if publishNowPlaying {
            publishNowPlayingInfo()
        }
    }

    func applyCurrentReplayGain() {
        let gainDb = replayGainManager.computeGainDb(for: currentTrack, settings: dspSettings)
        engine.setReplayGainDb(gainDb)
    }

    private func prewarmBackdrop(for track: Track) {
        let blurEnabled = UserDefaults.standard.object(forKey: PulseSettingsKeys.playerBlurEnabled) as? Bool ?? true
        guard blurEnabled, let library = library else { return }
        let intensity = UserDefaults.standard.object(forKey: PulseSettingsKeys.playerBackdropBlurIntensity) as? Double ?? 0.67
        let key = track.artworkFileName ?? track.id
        if ArtworkBackdropCache.shared.cachedBackdrop(for: key, blurIntensity: intensity) != nil { return }
        Task { @MainActor in
            guard let art = await library.loadArtworkAsync(for: track) else { return }
            ArtworkBackdropCache.shared.backdrop(for: key, sourceImage: art, blurIntensity: intensity) { _ in }
        }
    }

    var compressorGainReductionDb: Float {
        engine.compressorGainReductionDb()
    }

    func setPeakMeterEnabled(_ enabled: Bool) {
        engine.setPeakMeterEnabled(enabled)
    }

    var outputPeakDb: Float {
        engine.outputPeakDb()
    }

    // MARK: - Foreground UI Progress Timer (Disabled in background for zero wakeups)

    private func updateTimerState() {
        uiTimer?.invalidate()
        uiTimer = nil
        guard isForeground && isPlaying else { return }
        let interval: TimeInterval = isHighFreqProgress ? 0.25 : 1.0
        let timer = Timer.scheduledTimer(withTimeInterval: interval, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self = self else { return }
                self.currentTime = self.engine.currentPositionSeconds
                if self.engine.durationSeconds > 0, self.duration != self.engine.durationSeconds {
                    self.duration = self.engine.durationSeconds
                }
            }
        }
        timer.tolerance = interval * 0.25
        uiTimer = timer
    }

    // MARK: - Event-Driven Play Count Tracking

    private var effectivePlayRate: Double {
        let rate = dspSettings.globalBypass ? 1.0 : Double(dspSettings.speed)
        return rate > 0.0 && rate.isFinite ? rate : 1.0
    }

    private func playCountThreshold(for track: Track) -> TimeInterval {
        let trackDuration = (currentTrack?.id == track.id && duration > 0) ? duration : track.duration
        guard trackDuration > 0, trackDuration.isFinite else {
            return Self.maxPlayCountThresholdSec
        }
        return min(Self.maxPlayCountThresholdSec, max(Self.minPlayCountThresholdSec, trackDuration * 0.5))
    }

    private func startPlayTrackingSegment() {
        guard playTrackingTrack != nil, playTrackingSegmentStart == nil else { return }
        playTrackingSegmentStart = ProcessInfo.processInfo.systemUptime
    }

    private func flushPlayTracking(keepRunning: Bool) {
        let now = ProcessInfo.processInfo.systemUptime
        if let start = playTrackingSegmentStart {
            let wallDelta = max(0.0, now - start)
            playTrackingAccumSec += wallDelta * effectivePlayRate
            playTrackingSegmentStart = nil
        }
        if !playTrackingRecorded,
           let track = playTrackingTrack,
           playTrackingAccumSec >= playCountThreshold(for: track) {
            playTrackingRecorded = true
            library?.recordPlay(for: track)
        }
        if keepRunning, playTrackingTrack != nil {
            playTrackingSegmentStart = now
        }
    }

    private func beginPlayTracking(for track: Track?, playing: Bool) {
        flushPlayTracking(keepRunning: false)
        playTrackingTrack = track
        playTrackingAccumSec = 0.0
        playTrackingRecorded = false
        playTrackingSegmentStart = (track != nil && playing) ? ProcessInfo.processInfo.systemUptime : nil
    }

    private func restartPlayTracking(playing: Bool) {
        flushPlayTracking(keepRunning: false)
        playTrackingTrack = currentTrack
        playTrackingAccumSec = 0.0
        playTrackingRecorded = false
        playTrackingSegmentStart = (currentTrack != nil && playing) ? ProcessInfo.processInfo.systemUptime : nil
    }

    // MARK: - Event-Driven MPNowPlayingInfoCenter & MPRemoteCommandCenter

    private func publishNowPlayingInfo(elapsedOverride: TimeInterval? = nil) {
        let center = MPNowPlayingInfoCenter.default()
        guard let track = currentTrack else {
            center.nowPlayingInfo = nil
            center.playbackState = .stopped
            return
        }

        let trackId = track.id
        let effectiveDuration = max(0.0, duration > 0 ? duration : track.duration)
        let rawElapsed = elapsedOverride ?? engine.currentPositionSeconds
        let safeElapsed: TimeInterval = {
            guard rawElapsed.isFinite else { return 0.0 }
            return effectiveDuration > 0 ? max(0.0, min(rawElapsed, effectiveDuration)) : max(0.0, rawElapsed)
        }()
        let effectiveRate = isPlaying ? Double(dspSettings.globalBypass ? 1.0 : dspSettings.speed) : 0.0

        var info: [String: Any] = [
            MPMediaItemPropertyTitle: track.title,
            MPMediaItemPropertyArtist: track.artist,
            MPMediaItemPropertyAlbumTitle: track.album,
            MPMediaItemPropertyPlaybackDuration: effectiveDuration,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: safeElapsed,
            MPNowPlayingInfoPropertyPlaybackRate: effectiveRate,
            MPNowPlayingInfoPropertyDefaultPlaybackRate: 1.0,
            MPNowPlayingInfoPropertyMediaType: MPNowPlayingInfoMediaType.audio.rawValue
        ]

        let cachedArt = library?.cachedArtwork(for: track)
        if let art = cachedArt {
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: art.size) { _ in art }
        }

        center.nowPlayingInfo = info
        center.playbackState = isPlaying ? .playing : .paused

        if cachedArt == nil, let library = library {
            Task { @MainActor [weak self] in
                guard let art = await library.loadArtworkAsync(for: track),
                      let self = self,
                      self.currentTrack?.id == trackId else { return }
                var updated = MPNowPlayingInfoCenter.default().nowPlayingInfo ?? info
                let livePos = self.engine.currentPositionSeconds
                if livePos.isFinite {
                    let dur = max(0.0, self.duration > 0 ? self.duration : track.duration)
                    updated[MPNowPlayingInfoPropertyElapsedPlaybackTime] = dur > 0 ? max(0.0, min(livePos, dur)) : max(0.0, livePos)
                }
                updated[MPNowPlayingInfoPropertyPlaybackRate] = self.isPlaying ? Double(self.dspSettings.globalBypass ? 1.0 : self.dspSettings.speed) : 0.0
                updated[MPNowPlayingInfoPropertyMediaType] = MPNowPlayingInfoMediaType.audio.rawValue
                updated[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: art.size) { _ in art }
                MPNowPlayingInfoCenter.default().nowPlayingInfo = updated
                MPNowPlayingInfoCenter.default().playbackState = self.isPlaying ? .playing : .paused
            }
        }
    }
}
