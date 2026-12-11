//
//  NativeAudioEnginePlugin.swift
//  PulseDSP — нативный аудио-движок iOS (AVAudioEngine) для Capacitor 8
//
//  ЭТО ЕДИНСТВЕННЫЙ ИСТОЧНИК ЗВУКА В ПРИЛОЖЕНИИ.
//  HTML <audio>, Web Audio API и navigator.mediaSession в www/index.html не используются
//  вообще: на iOS вся звуковая дорога идёт через этот плагин. Поэтому исчезают
//  «двоение звука при перемотке» и конфликт HTML-плеера с экраном блокировки.
//
//  Цепочка:
//    AVAudioPlayerNode → formatMixer → AVAudioUnitTimePitch
//      → AVAudioUnitEQ (10 полос + Preamp) → [AUv3 RoughRider3]
//        → outputMixer (AVAudioMixerNode: −18…0 dB)
//          → outputTrim (AVAudioUnitEQ: 0…+12 dB make-up)
//            → mainMixer → выход
//
//  • Перемотка (seek): player.stop() + player.reset() (очистка очереди буферов) +
//    scheduleSegment ровно с новой секунды. Все «старые» completionHandler'ы гасятся
//    счётчиком generation, поэтому после перемотки не запускается ни следующий трек,
//    ни второй поток звука.
//  • Экран блокировки: MPNowPlayingInfoCenter + MPMediaItemArtwork из UIImage обложки
//    (раскрывается на весь экран). MPRemoteCommandCenter: включены ТОЛЬКО
//    play, pause, nextTrack, previousTrack, changePlaybackPosition;
//    skipForward/skipBackward (±10/15 сек) принудительно выключены.
//  • AUv3 RoughRider3 ищется через AVAudioUnitComponentManager, встраивается в граф,
//    поддерживает Bypass и открывает своё родное окно (AUAudioUnit.requestViewController).
//  • Выбор любой папки: UIDocumentPickerViewController(forOpeningContentTypes: [.folder]),
//    security-scoped доступ, bookmark в UserDefaults, рекурсивный поиск аудио и .lrc.
//  • readMetadata/readText отдают JS теги, длительность, обложку конкретного файла и
//    текст .lrc — обложка каждого трека уникальна и хранится в его записи IndexedDB.
//

import Foundation
import AVFoundation
import AudioToolbox
import MediaPlayer
import UIKit
import UniformTypeIdentifiers
import Capacitor
import CoreAudioKit


// MARK: - Document Picker Proxy (исправляет зависание кнопки "Открыть" на iOS)

// Отдельный NSObject-потомок гарантирует, что Objective-C runtime найдёт
// селекторы documentPicker(_:didPickDocumentsAt:) и documentPickerWasCancelled(_:)
// даже если основной плагин — Swift-класс. Сильная ссылка в pickerProxy держит
// прокси живым до dismiss().
private final class DocumentPickerProxy: NSObject, UIDocumentPickerDelegate {
    weak var plugin: NativeAudioEnginePlugin?
    
    init(plugin: NativeAudioEnginePlugin) {
        self.plugin = plugin
        super.init()
    }
    
    @objc func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        // Принудительно закрываем пикер — иначе на iOS 16+ кнопка "Открыть" может зависнуть
        controller.dismiss(animated: true)
        plugin?.documentPicker(controller, didPickDocumentsAt: urls)
    }
    
    @objc func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        controller.dismiss(animated: true)
        plugin?.documentPickerWasCancelled(controller)
    }
}


// MARK: - Bridge view controller (регистрация локального плагина)

@objc(PulseBridgeViewController)
open class PulseBridgeViewController: CAPBridgeViewController {
    override open func capacitorDidLoad() {
        bridge?.registerPluginInstance(NativeAudioEnginePlugin())
    }
}

// MARK: - Элемент очереди

private struct QueueItem {
    let id: String
    let path: String
    var title: String
    var artist: String
    var album: String
}

// MARK: - Plugin

@objc(NativeAudioEnginePlugin)
public class NativeAudioEnginePlugin: CAPPlugin, CAPBridgedPlugin {

    public let identifier = "NativeAudioEnginePlugin"
    public let jsName = "NativeAudioEngine"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "setQueue", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "playTrack", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "play", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "pause", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "stop", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "next", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "previous", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "seek", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "getState", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "setVolume", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "setEQ", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "setRate", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "updateTrackInfo", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "setArtwork", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "readMetadata", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "readText", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "listAudioUnits", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "loadRoughRider", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "unloadRoughRider", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "setRoughRiderBypass", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "setRoughRiderOutput", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "getRoughRiderState", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "openRoughRiderUI", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "pickFolder", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "pickFiles", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "getSavedFolders", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "scanAppDocuments", returnType: CAPPluginReturnPromise)
    ]

    // MARK: Граф

    private let engine = AVAudioEngine()
    private let player = AVAudioPlayerNode()
    private let formatMixer = AVAudioMixerNode()
    private let timePitch = AVAudioUnitTimePitch()
    private let eq = AVAudioUnitEQ(numberOfBands: 10)
    /// Выходной уровень сразу после RoughRider3 (AVAudioMixerNode, 0…1 по линейной шкале).
    private let outputMixer = AVAudioMixerNode()
    /// Make-up усиление для положительных значений (−18…+12 dB целиком).
    /// AVAudioMixerNode.outputVolume физически ограничен 0 дБ, поэтому «плюс» делает
    /// прозрачный EQ с globalGain — звук при этом идёт строго через outputMixer.
    private let outputTrim = AVAudioUnitEQ(numberOfBands: 1)

    private var chainFormat: AVAudioFormat!
    private var playerFormat: AVAudioFormat?
    private static let eqFreqs: [Float] = [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000]
    private static let rrStateKey = "pulsedsp.roughrider.fullState"
    private static let outputDbKey = "pulsedsp.roughrider.outputDb"

    // MARK: AUv3 RoughRider3

    private var roughRider: AVAudioUnit?
    private var roughRiderName = ""
    private var roughRiderBypass = false
    private var outputDb: Double = {
        let v = UserDefaults.standard.object(forKey: NativeAudioEnginePlugin.outputDbKey) as? Double
        return max(-18, min(12, v ?? 0))
    }()

    // MARK: Воспроизведение

    private var file: AVAudioFile?
    private var fileSampleRate: Double = 44100
    private var fileLength: AVAudioFramePosition = 0
    private var segmentStartFrame: AVAudioFramePosition = 0
    private var pausedPosition: Double = 0
    private var isPlaying = false
    /// Трек доигран до конца при выключенном повторе: следующий play() начнёт его с нуля.
    private var endedNaturally = false
    /// Защита от «старых» completion-колбэков после stop/seek/смены трека.
    private var generation = 0
    private var volume: Float = 1

    // MARK: Очередь

    private var queue: [QueueItem] = []
    private var index = -1
    private var repeatMode = "all"       // off | all | one
    private var currentId: String?

    // MARK: Скорость

    private var rateEnabled = false
    private var rate: Float = 1
    private var preservePitch = true

    // MARK: Экран блокировки

    private var artworkImage: UIImage?
    private var artworkFromFile = false
    private var artworkToken = 0
    private lazy var placeholderImage: UIImage = NativeAudioEnginePlugin.makePlaceholder()

    // MARK: Папки (security-scoped + bookmark)

    private static let foldersKey = "pulsedsp.folderBookmarks"
    private static let audioExts: Set<String> = ["mp3", "m4a", "aac", "flac", "wav", "aif", "aiff", "alac", "ogg"]
    private static let lyricExts: Set<String> = ["lrc", "txt"]
    private var folderAccess: [String: URL] = [:]
    private var pickerCall: CAPPluginCall?
    private var pickerKind = "folder"
    private var pickerProxy: DocumentPickerProxy?   // удерживаем прокси до dismiss()

    // MARK: Lifecycle

    override public func load() {
        restoreFolderAccess()          // доступ к папкам, выбранным в прошлых запусках
        configureSession()
        buildGraph()
        setupRemoteCommands()

        let nc = NotificationCenter.default
        nc.addObserver(self, selector: #selector(onInterruption(_:)), name: AVAudioSession.interruptionNotification, object: nil)
        nc.addObserver(self, selector: #selector(onRouteChange(_:)), name: AVAudioSession.routeChangeNotification, object: nil)
        nc.addObserver(self, selector: #selector(onMediaReset(_:)), name: AVAudioSession.mediaServicesWereResetNotification, object: nil)
        nc.addObserver(self, selector: #selector(onEngineConfigChange(_:)), name: .AVAudioEngineConfigurationChange, object: engine)
        nc.addObserver(self, selector: #selector(onWillResignActive), name: UIApplication.willResignActiveNotification, object: nil)
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
        for (_, url) in folderAccess { url.stopAccessingSecurityScopedResource() }
    }

    private func configureSession() {
        let s = AVAudioSession.sharedInstance()
        do {
            try s.setCategory(.playback, mode: .default, options: [])
            try s.setActive(true)
        } catch {
            print("[NativeAudioEngine] AVAudioSession: \(error)")
        }
    }

    private func buildGraph() {
        let sr = engine.outputNode.outputFormat(forBus: 0).sampleRate
        chainFormat = AVAudioFormat(standardFormatWithSampleRate: sr > 0 ? sr : 48000, channels: 2)

        for (i, band) in eq.bands.enumerated() {
            band.filterType = .parametric
            band.frequency = NativeAudioEnginePlugin.eqFreqs[i]
            band.bandwidth = 1.0          // ≈ Q 1.41
            band.gain = 0
            band.bypass = false
        }
        eq.globalGain = 0
        eq.bypass = true

        timePitch.rate = 1
        timePitch.pitch = 0
        timePitch.bypass = true

        // выходной трим: одна «пустая» полоса, работает только globalGain
        if let band = outputTrim.bands.first {
            band.bypass = true
        }
        outputTrim.globalGain = 0
        outputTrim.bypass = false

        [player, formatMixer, timePitch, eq, outputMixer, outputTrim].forEach { engine.attach($0) }
        engine.connect(player, to: formatMixer, format: nil)
        engine.connect(formatMixer, to: timePitch, format: chainFormat)
        engine.connect(timePitch, to: eq, format: chainFormat)

        applyOutputDb()
        connectTail()
        engine.prepare()
    }

    /// eq → [RoughRider3] → outputMixer → outputTrim → mainMixer
    private func connectTail() {
        engine.disconnectNodeOutput(eq)
        if let rr = roughRider { engine.disconnectNodeOutput(rr) }
        engine.disconnectNodeOutput(outputMixer)
        engine.disconnectNodeOutput(outputTrim)

        if let rr = roughRider {
            engine.connect(eq, to: rr, format: chainFormat)
            engine.connect(rr, to: outputMixer, format: chainFormat)
        } else {
            engine.connect(eq, to: outputMixer, format: chainFormat)
        }
        engine.connect(outputMixer, to: outputTrim, format: chainFormat)
        engine.connect(outputTrim, to: engine.mainMixerNode, format: chainFormat)
    }

    private func startEngineIfNeeded() -> Bool {
        if engine.isRunning { return true }
        do {
            try AVAudioSession.sharedInstance().setActive(true)
            engine.prepare()
            try engine.start()
            return true
        } catch {
            print("[NativeAudioEngine] engine.start: \(error)")
            emitError("Не удалось запустить AVAudioEngine: \(error.localizedDescription)")
            return false
        }
    }

    // MARK: Позиция

    private func currentPosition() -> Double {
        guard isPlaying,
              let nodeTime = player.lastRenderTime,
              let pt = player.playerTime(forNodeTime: nodeTime),
              pt.sampleRate > 0 else { return pausedPosition }
        let pos = Double(segmentStartFrame + pt.sampleTime) / pt.sampleRate
        return max(0, min(pos, duration))
    }

    private var duration: Double { fileLength > 0 ? Double(fileLength) / fileSampleRate : 0 }

    private var effectiveRate: Float { rateEnabled ? rate : 1 }

    // MARK: Пути

    private func resolveURL(_ path: String) -> URL? {
        if path.hasPrefix("file://") { return URL(string: path) }
        if path.hasPrefix("/") { return URL(fileURLWithPath: path) }
        if let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first {
            return docs.appendingPathComponent(path)   // относительный путь внутри Documents
        }
        return nil
    }

    /// URL файла + восстановление security-scoped доступа к его корневой папке.
    private func accessibilityURL(for path: String) -> URL? {
        guard let url = resolveURL(path) else { return nil }
        let fm = FileManager.default
        if fm.isReadableFile(atPath: url.path) { return url }

        // возможно, система уже закрыла scope — открываем корень, которому принадлежит файл
        for (rootPath, rootURL) in folderAccess where url.path.hasPrefix(rootPath) {
            _ = rootURL.startAccessingSecurityScopedResource()
            if fm.isReadableFile(atPath: url.path) { return url }
        }
        restoreFolderAccess()
        return url
    }

    // MARK: Загрузка и планирование

    @discardableResult
    private func loadItem(at i: Int, autoplay: Bool, startAt: Double) -> Bool {
        guard queue.indices.contains(i) else { return false }
        let item = queue[i]
        guard let url = accessibilityURL(for: item.path) else {
            emitError("Неверный путь: \(item.path)", id: item.id)
            return false
        }

        // 1. Полная остановка предыдущего трека + очистка очереди планировщика
        generation += 1
        player.stop()
        player.reset()
        isPlaying = false
        endedNaturally = false

        let f: AVAudioFile
        do {
            f = try AVAudioFile(forReading: url)
        } catch {
            emitError("Не удалось открыть файл \(url.lastPathComponent): \(error.localizedDescription)", id: item.id)
            return false
        }

        file = f
        fileSampleRate = f.processingFormat.sampleRate
        fileLength = f.length
        index = i
        currentId = item.id

        // Формат входа плеера меняется вместе с файлом — переподключаем только player → formatMixer
        if playerFormat == nil || playerFormat! != f.processingFormat {
            engine.disconnectNodeOutput(player)
            engine.connect(player, to: formatMixer, format: f.processingFormat)
            playerFormat = f.processingFormat
        }

        pausedPosition = max(0, min(startAt, duration))
        scheduleFrom(seconds: pausedPosition)

        // Обложка: строго из этого файла (или заглушка)
        artworkImage = nil
        artworkFromFile = false
        loadArtworkFromFile(url: url, trackId: item.id)

        updateNowPlaying()
        notifyListeners("trackChanged", data: [
            "id": item.id,
            "index": i,
            "duration": duration,
            "title": item.title,
            "artist": item.artist,
            "album": item.album
        ])

        if autoplay { startPlayback() } else { emitState() }
        return true
    }

    /// Планирование воспроизведения ровно с указанной секунды.
    /// Вызывается только после player.stop()/player.reset().
    private func scheduleFrom(seconds: Double) {
        guard let f = file else { return }
        let startFrame = AVAudioFramePosition((max(0, seconds) * fileSampleRate).rounded())
        segmentStartFrame = max(0, min(startFrame, fileLength))
        let remaining = fileLength - segmentStartFrame
        let gen = generation

        guard remaining > 0 else {
            pausedPosition = duration
            DispatchQueue.main.async { [weak self] in self?.handleTrackEnd(gen: gen) }
            return
        }

        player.scheduleSegment(f,
                               startingFrame: segmentStartFrame,
                               frameCount: AVAudioFrameCount(remaining),
                               at: nil,
                               completionCallbackType: .dataPlayedBack) { [weak self] _ in
            // Колбэк приходит и после stop()/reset() — generation отсекает такие вызовы
            DispatchQueue.main.async { self?.handleTrackEnd(gen: gen) }
        }
    }

    private func handleTrackEnd(gen: Int) {
        guard gen == generation, file != nil else { return }   // stop/seek/смена трека — не конец
        isPlaying = false
        pausedPosition = duration
        endedNaturally = false

        if repeatMode == "one" {
            loadItem(at: index, autoplay: true, startAt: 0)
            return
        }

        var n = index + 1
        if n >= queue.count {
            if repeatMode == "all" && !queue.isEmpty {
                n = 0
            } else {
                pausedPosition = 0
                endedNaturally = true
                generation += 1
                player.stop()
                player.reset()
                scheduleFrom(seconds: 0)
                updateNowPlaying()
                emitState()
                notifyListeners("ended", data: ["id": currentId ?? ""])
                return
            }
        }
        loadItem(at: n, autoplay: true, startAt: 0)
    }

    private func startPlayback() {
        guard file != nil else { return }

        // Трек доиграл до конца, повтор выключен: play() дал бы тишину при «играет».
        if !player.isPlaying && endedNaturally {
            generation += 1
            player.stop()
            player.reset()
            pausedPosition = 0
            scheduleFrom(seconds: 0)
            endedNaturally = false
        }

        guard startEngineIfNeeded() else { return }
        if !player.isPlaying { player.play() }
        isPlaying = true
        updateNowPlaying()
        emitState()
    }

    private func pausePlayback() {
        guard isPlaying else { return }
        pausedPosition = currentPosition()
        player.pause()
        isPlaying = false
        updateNowPlaying()
        emitState()
    }

    /// ПЕРЕМОТКА.
    /// Жёстко останавливаем текущий буфер, чистим очередь планировщика, увеличиваем
    /// generation (старые completionHandler'ы больше ничего не запустят) и планируем
    /// воспроизведение заново строго с новой секунды.
    private func seekTo(_ seconds: Double) {
        guard file != nil else { return }
        let wasPlaying = isPlaying

        generation += 1
        player.stop()
        player.reset()
        isPlaying = false
        endedNaturally = false

        let target = max(0, min(seconds, duration))
        pausedPosition = target
        scheduleFrom(seconds: target)

        if wasPlaying {
            startPlayback()
        } else {
            updateNowPlaying()
            emitState()
        }
    }

    private func goNext() {
        guard !queue.isEmpty else { return }
        var n = index + 1
        if n >= queue.count { n = 0 }
        loadItem(at: n, autoplay: true, startAt: 0)
    }

    private func goPrevious() {
        guard !queue.isEmpty else { return }
        if currentPosition() > 3 { seekTo(0); return }
        var p = index - 1
        if p < 0 { p = queue.count - 1 }
        loadItem(at: p, autoplay: true, startAt: 0)
    }

    // MARK: События для JS

    private func emitState() {
        notifyListeners("state", data: [
            "id": currentId ?? "",
            "playing": isPlaying,
            "position": currentPosition(),
            "duration": duration,
            "rate": effectiveRate
        ])
    }

    private func emitError(_ message: String, id: String? = nil) {
        notifyListeners("error", data: ["message": message, "id": id ?? currentId ?? ""])
    }

    // MARK: Экран блокировки

    private func updateNowPlaying() {
        guard queue.indices.contains(index) else {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            return
        }
        let item = queue[index]
        let title = item.title.isEmpty ? (item.path as NSString).lastPathComponent : item.title

        var info: [String: Any] = [
            MPMediaItemPropertyTitle: title,
            MPMediaItemPropertyPlaybackDuration: duration,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: currentPosition(),
            MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? Double(effectiveRate) : 0.0,
            MPNowPlayingInfoPropertyDefaultPlaybackRate: 1.0,
            MPNowPlayingInfoPropertyMediaType: MPNowPlayingInfoMediaType.audio.rawValue,
            MPNowPlayingInfoPropertyIsLiveStream: false,
            MPNowPlayingInfoPropertyPlaybackQueueIndex: index,
            MPNowPlayingInfoPropertyPlaybackQueueCount: queue.count,
            MPNowPlayingInfoPropertyExternalContentIdentifier: item.id
        ]
        if !item.artist.isEmpty { info[MPMediaItemPropertyArtist] = item.artist }
        if !item.album.isEmpty { info[MPMediaItemPropertyAlbumTitle] = item.album }

        // Обложка: UIImage → MPMediaItemArtwork (на экране блокировки раскрывается целиком)
        let img = artworkImage ?? placeholderImage
        info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: img.size) { _ in img }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    /// Обложка прямо из тегов файла (ID3 APIC / MP4 covr и т. п.) — уникальна для каждого трека.
    private func loadArtworkFromFile(url: URL, trackId: String) {
        artworkToken += 1
        let token = artworkToken
        let asset = AVURLAsset(url: url)

        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            var image: UIImage?
            for item in AVMetadataItem.metadataItems(from: asset.commonMetadata,
                                                     filteredByIdentifier: .commonIdentifierArtwork) {
                if let data = item.dataValue, let img = UIImage(data: data) {
                    image = NativeAudioEnginePlugin.scaled(img, maxSide: 1200)
                    break
                }
            }
            DispatchQueue.main.async {
                guard let self = self, token == self.artworkToken, self.currentId == trackId else { return }
                if let image = image {
                    self.artworkImage = image
                    self.artworkFromFile = true
                    self.updateNowPlaying()
                }
                self.notifyListeners("artwork", data: ["id": trackId, "fromFile": image != nil])
            }
        }
    }

    // MARK: - Изображения

    private static func scaled(_ img: UIImage, maxSide: CGFloat) -> UIImage {
        let side = max(img.size.width, img.size.height)
        guard side > maxSide, side > 0 else { return img }
        let k = maxSide / side
        let size = CGSize(width: floor(img.size.width * k), height: floor(img.size.height * k))
        let fmt = UIGraphicsImageRendererFormat.default()
        fmt.scale = 1
        return UIGraphicsImageRenderer(size: size, format: fmt).image { _ in
            img.draw(in: CGRect(origin: .zero, size: size))
        }
    }

    private static func jpegDataURL(_ img: UIImage, maxSide: CGFloat, quality: CGFloat) -> String? {
        let resized = scaled(img, maxSide: maxSide)
        guard let data = resized.jpegData(compressionQuality: quality) else { return nil }
        return "data:image/jpeg;base64," + data.base64EncodedString()
    }

    private static func makePlaceholder() -> UIImage {
        let size = CGSize(width: 600, height: 600)
        let fmt = UIGraphicsImageRendererFormat.default()
        fmt.scale = 1
        return UIGraphicsImageRenderer(size: size, format: fmt).image { ctx in
            let colors = [UIColor(red: 0.16, green: 0.13, blue: 0.31, alpha: 1).cgColor,
                          UIColor(red: 0.07, green: 0.20, blue: 0.28, alpha: 1).cgColor] as CFArray
            if let g = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors, locations: [0, 1]) {
                ctx.cgContext.drawLinearGradient(g, start: .zero,
                                                 end: CGPoint(x: size.width, y: size.height), options: [])
            }
            let cfg = UIImage.SymbolConfiguration(pointSize: 220, weight: .regular)
            if let note = UIImage(systemName: "music.note", withConfiguration: cfg)?
                .withTintColor(UIColor.white.withAlphaComponent(0.45), renderingMode: .alwaysOriginal) {
                note.draw(at: CGPoint(x: (size.width - note.size.width) / 2,
                                      y: (size.height - note.size.height) / 2))
            }
        }
    }

    // MARK: - MPRemoteCommandCenter

    private func setupRemoteCommands() {
        DispatchQueue.main.async { UIApplication.shared.beginReceivingRemoteControlEvents() }
        let cc = MPRemoteCommandCenter.shared()

        // Всё лишнее — включая ±10/15 секунд — выключено и без обработчиков.
        [cc.skipForwardCommand, cc.skipBackwardCommand,
         cc.seekForwardCommand, cc.seekBackwardCommand,
         cc.changeRepeatModeCommand, cc.changeShuffleModeCommand,
         cc.changePlaybackRateCommand, cc.ratingCommand,
         cc.likeCommand, cc.dislikeCommand, cc.bookmarkCommand,
         cc.enableLanguageOptionCommand, cc.disableLanguageOptionCommand,
         cc.stopCommand, cc.togglePlayPauseCommand].forEach {
            $0.isEnabled = false
            $0.removeTarget(nil)
        }

        // Включены ровно пять команд.
        cc.playCommand.isEnabled = true
        cc.playCommand.removeTarget(nil)
        _ = cc.playCommand.addTarget { [weak self] _ in
            DispatchQueue.main.async { self?.startPlayback() }
            return .success
        }

        cc.pauseCommand.isEnabled = true
        cc.pauseCommand.removeTarget(nil)
        _ = cc.pauseCommand.addTarget { [weak self] _ in
            DispatchQueue.main.async { self?.pausePlayback() }
            return .success
        }

        cc.nextTrackCommand.isEnabled = true
        cc.nextTrackCommand.removeTarget(nil)
        _ = cc.nextTrackCommand.addTarget { [weak self] _ in
            DispatchQueue.main.async { self?.goNext() }
            return .success
        }

        cc.previousTrackCommand.isEnabled = true
        cc.previousTrackCommand.removeTarget(nil)
        _ = cc.previousTrackCommand.addTarget { [weak self] _ in
            DispatchQueue.main.async { self?.goPrevious() }
            return .success
        }

        cc.changePlaybackPositionCommand.isEnabled = true
        cc.changePlaybackPositionCommand.removeTarget(nil)
        _ = cc.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let e = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            DispatchQueue.main.async { self?.seekTo(e.positionTime) }
            return .success
        }
    }

    // MARK: Системные события

    @objc private func onInterruption(_ n: Notification) {
        guard let raw = n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
              let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
        DispatchQueue.main.async {
            if type == .began {
                if self.isPlaying {
                    self.pausedPosition = self.currentPosition()
                    self.player.pause()
                    self.isPlaying = false
                }
                self.updateNowPlaying()
                self.emitState()
            } else {
                let opt = (n.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt)
                    .map { AVAudioSession.InterruptionOptions(rawValue: $0) } ?? []
                if opt.contains(.shouldResume) {
                    self.seekTo(self.pausedPosition)
                    self.startPlayback()
                }
            }
        }
    }

    @objc private func onRouteChange(_ n: Notification) {
        guard let raw = n.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt,
              let reason = AVAudioSession.RouteChangeReason(rawValue: raw) else { return }
        if reason == .oldDeviceUnavailable {          // наушники выдернули — пауза, как в Музыке
            DispatchQueue.main.async { self.pausePlayback() }
        }
    }

    @objc private func onEngineConfigChange(_ n: Notification) {
        DispatchQueue.main.async {
            let pos = self.currentPosition()
            let was = self.isPlaying
            self.generation += 1
            self.player.stop()
            self.player.reset()
            self.isPlaying = false
            self.rebuildFormatIfNeeded()
            self.pausedPosition = pos
            self.scheduleFrom(seconds: pos)
            if was { self.startPlayback() } else { self.emitState() }
        }
    }

    @objc private func onMediaReset(_ n: Notification) {
        DispatchQueue.main.async {
            self.configureSession()
            if self.queue.indices.contains(self.index) {
                self.loadItem(at: self.index, autoplay: false, startAt: self.pausedPosition)
            }
        }
    }

    @objc private func onWillResignActive() { saveRoughRiderState() }

    /// Смена sample rate (Bluetooth-гарнитура, AirPlay) — пересобираем формат цепочки.
    private func rebuildFormatIfNeeded() {
        let sr = engine.outputNode.outputFormat(forBus: 0).sampleRate
        let target = AVAudioFormat(standardFormatWithSampleRate: sr > 0 ? sr : 48000, channels: 2)
        if let cur = chainFormat, let tgt = target, abs(cur.sampleRate - tgt.sampleRate) < 0.5 {
            connectTail()
            return
        }
        chainFormat = target
        engine.disconnectNodeOutput(formatMixer)
        engine.disconnectNodeOutput(timePitch)
        engine.disconnectNodeOutput(eq)
        if let pf = playerFormat {
            engine.disconnectNodeOutput(player)
            engine.connect(player, to: formatMixer, format: pf)
        }
        engine.connect(formatMixer, to: timePitch, format: chainFormat)
        engine.connect(timePitch, to: eq, format: chainFormat)
        if let au = roughRider?.auAudioUnit {
            if au.inputBusses.count > 0 { try? au.inputBusses[0].setFormat(chainFormat) }
            if au.outputBusses.count > 0 { try? au.outputBusses[0].setFormat(chainFormat) }
        }
        connectTail()
    }

    // MARK: - JS API: выбор любой папки с музыкой (UIDocumentPicker)

    /// Открывает системный пикер папок поверх WebView.
    /// Результат: { canceled, folderName, rootPath, rootUri, audioCount, lrcCount, tracks: [...] }
    /// Самый верхний видимый контроллер: проходим цепочку presentedViewController
    /// (внутри неё могут быть и UINavigationController/UITabBarController).
    /// Представлять пикер с корневого контроллера нельзя, если поверх него уже
    /// что-то открыто — iOS молча откажет в показе окна.
    private func topViewController() -> UIViewController? {
        guard let root = bridge?.viewController else { return nil }
        var top = root
        var seen = Set<ObjectIdentifier>()
        while let presented = top.presentedViewController {
            let oid = ObjectIdentifier(presented)
            if seen.contains(oid) { break }
            seen.insert(oid)
            top = presented
            if let nav = top as? UINavigationController, let visible = nav.visibleViewController {
                top = visible
            } else if let tab = top as? UITabBarController, let selected = tab.selectedViewController {
                top = selected
            }
        }
        return top
    }

    /// Показывает пикер с самого верхнего контроллера. Если топ-контроллер —
    /// сам пикер (повторный вызов), честно реджектится, а не падает молча.
    private func presentPicker(_ picker: UIDocumentPickerViewController, call: CAPPluginCall) -> Bool {
        guard let presenter = topViewController() else {
            call.reject("Нет активного контроллера экрана для открытия выбора файлов")
            return false
        }
        if presenter is UIDocumentPickerViewController {
            call.reject("Системный выбор файлов уже открыт")
            return false
        }
        guard presenter.viewIfLoaded?.window != nil else {
            call.reject("Контроллер экрана не находится в окне приложения")
            return false
        }
        
        // Создаём прокси для делегата — удерживаем сильную ссылку до dismiss()
        let proxy = DocumentPickerProxy(plugin: self)
        self.pickerProxy = proxy
        picker.delegate = proxy
        picker.modalPresentationStyle = .fullScreen
        self.pickerCall = call
        presenter.present(picker, animated: true)
        return true
    }

    @objc func pickFolder(_ call: CAPPluginCall) {
        call.keepAlive = true
        DispatchQueue.main.async { [weak self] in
            guard let self = self else { call.reject("Плагин недоступен"); return }
            guard self.pickerCall == nil else {
                call.reject("Системный выбор уже открыт — закройте его и повторите")
                return
            }

            let picker: UIDocumentPickerViewController
            if #available(iOS 14.0, *) {
                picker = UIDocumentPickerViewController(forOpeningContentTypes: [.folder], asCopy: false)
            } else {
                picker = UIDocumentPickerViewController(documentTypes: ["public.folder"], in: .open)
            }
            picker.allowsMultipleSelection = false
            self.pickerKind = "folder"
            _ = self.presentPicker(picker, call: call)
        }
    }

    /// Выбор отдельных файлов (нескольких сразу): UIDocumentPickerViewController
    /// с .audio/.item и allowsMultipleSelection = true. Так можно выделить все
    /// песни в папке 3uTools на iPhone, не выбирая папку целиком. В делегате
    /// каждый выбранный файл и каждую папку обрабатываем по фактическому типу.
    @objc func pickFiles(_ call: CAPPluginCall) {
        call.keepAlive = true
        DispatchQueue.main.async { [weak self] in
            guard let self = self else { call.reject("Плагин недоступен"); return }
            guard self.pickerCall == nil else {
                call.reject("Системный выбор уже открыт — закройте его и повторите")
                return
            }

            let picker: UIDocumentPickerViewController
            if #available(iOS 14.0, *) {
                // asCopy: true — требуется для бесплатного сертификата GBox, иначе кнопка "Открыть" зависает.
                // Файлы будут скопированы в tmp, мы их переместим в Documents/Imported/ и удалим временные.
                picker = UIDocumentPickerViewController(forOpeningContentTypes: [.audio, .mp3, .mpeg4Audio, .wav, .aiff], asCopy: true)
            } else {
                picker = UIDocumentPickerViewController(documentTypes: ["public.audio", "public.mp3", "public.mpeg-4-audio", "com.microsoft.waveform-audio", "public.aiff-audio"], in: .open)
            }
            picker.allowsMultipleSelection = true
            self.pickerKind = "files"
            _ = self.presentPicker(picker, call: call)
        }
    }

    /// Список папок, доступ к которым уже сохранён (bookmark восстановлен при запуске).
    @objc func getSavedFolders(_ call: CAPPluginCall) {
        let bookmarks = UserDefaults.standard.dictionary(forKey: NativeAudioEnginePlugin.foldersKey) as? [String: Data] ?? [:]
        let list: [JSObject] = bookmarks.keys.sorted().map { path in
            let url = folderAccess[path] ?? URL(fileURLWithPath: path)
            return [
                "path": path,
                "uri": url.absoluteString,
                "name": url.lastPathComponent,
                "active": folderAccess[path] != nil
            ]
        }
        call.resolve(["folders": list])
    }

    /// Мгновенное сканирование папки Documents приложения (видна в "Файлы -> На моем iPhone -> PulseDSP"
    /// и в 3uTools -> Приложения -> PulseDSP -> Общие файлы). Не требует системного пикера,
    /// работает мгновенно и не дублирует файлы (0 байт лишнего места).
    @objc func scanAppDocuments(_ call: CAPPluginCall) {
        call.keepAlive = true
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            guard let self = self else { call.reject("Плагин недоступен"); return }

            let docsURL = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
            let outcome = self.scanFolder(at: docsURL)

            let payload: [String: Any] = [
                "canceled": false,
                "kind": "appDocuments",
                "folderName": "PulseDSP",
                "rootPath": outcome.rootPath,
                "rootUri": outcome.rootUri,
                "path": outcome.rootPath,
                "uri": outcome.rootUri,
                "audioCount": outcome.tracks.count,
                "lrcCount": outcome.lrcCount,
                "count": outcome.tracks.count,
                "tracks": outcome.tracks,
                "lyrics": outcome.lyrics
            ]
            DispatchQueue.main.async { call.resolve(payload) }
        }
    }

    // MARK: - Security-scoped доступ и bookmark

    /// Восстанавливает доступ ко всем папкам, выбранным ранее (при запуске приложения).
    private func restoreFolderAccess() {
        guard let bookmarks = UserDefaults.standard.dictionary(forKey: NativeAudioEnginePlugin.foldersKey) as? [String: Data],
              !bookmarks.isEmpty else { return }
        for (path, data) in bookmarks {
            var stale = false
            let url: URL
            do {
                url = try URL(resolvingBookmarkData: data, options: [.withoutUI],
                              relativeTo: nil, bookmarkDataIsStale: &stale)
            } catch {
                print("[NativeAudioEngine] bookmark \(path): \(error.localizedDescription)")
                continue
            }
            if folderAccess[path] == nil {
                // startAccessing… возвращает false, если доступ уже есть (например, внутри контейнера)
                _ = url.startAccessingSecurityScopedResource()
                folderAccess[path] = url
            }
            if stale { saveBookmark(for: url) }
        }
        print("[NativeAudioEngine] восстановлен доступ к папкам: \(folderAccess.count)")
    }

    private func saveBookmark(for url: URL) {
        guard let data = try? url.bookmarkData(options: .minimalBookmark,
                                               includingResourceValuesForKeys: nil,
                                               relativeTo: nil) else {
            print("[NativeAudioEngine] не удалось создать bookmark для \(url.path)")
            return
        }
        var all = UserDefaults.standard.dictionary(forKey: NativeAudioEnginePlugin.foldersKey) as? [String: Data] ?? [:]
        all[url.path] = data
        UserDefaults.standard.set(all, forKey: NativeAudioEnginePlugin.foldersKey)
    }

    // MARK: - Рекурсивный обход выбранной папки

    private struct FolderScanOutcome {
        let folderName: String
        let rootPath: String
        let rootUri: String
        let tracks: [[String: Any]]
        let lyrics: [[String: Any]]
        let lrcCount: Int
    }

    private func scanFolder(at root: URL) -> FolderScanOutcome {
        let fm = FileManager.default
        let keys: [URLResourceKey] = [.isRegularFileKey, .isDirectoryKey, .fileSizeKey]
        var audio: [URL] = []
        var lyrics: [URL] = []
        var visited = 0

        // Access files inside NSFileCoordinator: the 3uTools folder lives at the root of "На моем iPhone"
        // and is not directly available via FileManager.enumerator (needs coordinated access + security scope).
        let coordinator = NSFileCoordinator(filePresenter: nil)
        var coordinatorError: NSError?
        var scannedURLs: [URL] = []
        
        coordinator.coordinate(readingItemAt: root, options: [], error: &coordinatorError) { url in
            let resolvedRoot = url.startAccessingSecurityScopedResource() ? url : root
            defer {
                if resolvedRoot != root {
                    resolvedRoot.stopAccessingSecurityScopedResource()
                }
            }
            if let en = fm.enumerator(at: resolvedRoot,
                                      includingPropertiesForKeys: keys,
                                      options: [.skipsHiddenFiles, .skipsPackageDescendants],
                                      errorHandler: { url, error in
                                          print("[NativeAudioEngine] scan \(url.lastPathComponent): \(error.localizedDescription)")
                                          return true
                                      }) {
                for case let fileURL as URL in en {
                    scannedURLs.append(fileURL)
                    visited += 1
                    let ext = fileURL.pathExtension.lowercased()
                    if NativeAudioEnginePlugin.audioExts.contains(ext) {
                        audio.append(fileURL)
                        if audio.count % 50 == 0 {
                            let n = audio.count
                            let seen = visited
                            DispatchQueue.main.async { [weak self] in
                                self?.notifyListeners("folderScan", data: ["count": n, "visited": seen])
                            }
                        }
                    } else if NativeAudioEnginePlugin.lyricExts.contains(ext) {
                        lyrics.append(fileURL)
                    }
                }
            }
        }
        if let err = coordinatorError {
            print("[NativeAudioEngine] NSFileCoordinator error: \(err.localizedDescription)")
            // Fallback to direct enumeration if coordinated access failed
            if audio.isEmpty && lyrics.isEmpty {
                if let en = fm.enumerator(at: root,
                                          includingPropertiesForKeys: keys,
                                          options: [.skipsHiddenFiles, .skipsPackageDescendants],
                                          errorHandler: { url, error in
                                              print("[NativeAudioEngine] scan fallback \(url.lastPathComponent): \(error.localizedDescription)")
                                              return true
                                          }) {
                    for case let fileURL as URL in en {
                        visited += 1
                        let ext = fileURL.pathExtension.lowercased()
                        if NativeAudioEnginePlugin.audioExts.contains(ext) {
                            audio.append(fileURL)
                        } else if NativeAudioEnginePlugin.lyricExts.contains(ext) {
                            lyrics.append(fileURL)
                        }
                    }
                }
            }
        }

        // .lrc/.txt рядом с треком: ключ — путь без расширения в нижнем регистре, .lrc важнее .txt
        var lrcMap: [String: URL] = [:]
        var lrcCount = 0
        for l in lyrics {
            let isLrc = l.pathExtension.lowercased() == "lrc"
            if isLrc { lrcCount += 1 }
            let key = (l.path as NSString).deletingPathExtension.lowercased()
            if let prev = lrcMap[key], prev.pathExtension.lowercased() == "lrc", !isLrc { continue }
            lrcMap[key] = l
        }

        let rootName = root.lastPathComponent.isEmpty ? "Папка" : root.lastPathComponent
        let rootPath = root.standardizedFileURL.path
        let rootUri = root.absoluteString
        var tracks: [[String: Any]] = []

        let lyricList: [[String: Any]] = lyrics
            .sorted { $0.path.localizedStandardCompare($1.path) == .orderedAscending }
            .map { l in
                ["path": l.path, "uri": l.absoluteString, "name": l.lastPathComponent,
                 "rel": relativePath(l, to: root)]
            }

        for a in audio {
            let rel = relativePath(a, to: root)
            let dirRel = (rel as NSString).deletingLastPathComponent
            let folder = dirRel.isEmpty ? rootName : rootName + "/" + dirRel
            var item: [String: Any] = [
                "id": "f:" + a.path,
                "path": a.path,
                "uri": a.absoluteString,
                "name": a.lastPathComponent,
                "rel": rel,
                "folder": folder,
                "size": fileSize(a),
                "rootPath": rootPath,
                "rootUri": rootUri,
                "rootName": rootName
            ]
            if let l = lrcMap[(a.path as NSString).deletingPathExtension.lowercased()] {
                item["lrcPath"] = l.path
                item["lrcUri"] = l.absoluteString
                item["lrcName"] = l.lastPathComponent
            }
            tracks.append(item)
        }
        tracks.sort {
            (($0["rel"] as? String) ?? "").localizedStandardCompare(($1["rel"] as? String) ?? "") == .orderedAscending
        }

        return FolderScanOutcome(folderName: rootName, rootPath: rootPath, rootUri: rootUri,
                                 tracks: tracks, lyrics: lyricList, lrcCount: lrcCount)
    }

    private func relativePath(_ url: URL, to root: URL) -> String {
        let base = root.standardizedFileURL.path.hasSuffix("/")
            ? root.standardizedFileURL.path
            : root.standardizedFileURL.path + "/"
        let full = url.standardizedFileURL.path
        return full.hasPrefix(base) ? String(full.dropFirst(base.count)) : url.lastPathComponent
    }

    private func fileSize(_ url: URL) -> Int64 {
        let values = try? url.resourceValues(forKeys: [.fileSizeKey])
        return Int64(values?.fileSize ?? 0)
    }

    /// Перемещает файл из tmp (asCopy: true) в Documents/Imported/ и возвращает постоянный URL.
    /// Если файл уже есть — возвращает существующий.
    private func moveImportedFileToDocuments(_ tmpURL: URL) -> URL {
        let docsURL = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        let importedDir = docsURL.appendingPathComponent("Imported", isDirectory: true)
        let fm = FileManager.default
        
        // Создаём папку Imported если её нет
        if !fm.fileExists(atPath: importedDir.path) {
            try? fm.createDirectory(at: importedDir, withIntermediateDirectories: true)
        }
        
        let destURL = importedDir.appendingPathComponent(tmpURL.lastPathComponent)
        
        // Если уже существует — удаляем tmp и возвращаем существующий
        if fm.fileExists(atPath: destURL.path) {
            try? fm.removeItem(at: tmpURL)
            return destURL
        }
        
        // Перемещаем (быстрее копирования, так как на том же томе)
        do {
            if tmpURL.startAccessingSecurityScopedResource() {
                defer { tmpURL.stopAccessingSecurityScopedResource() }
                try fm.moveItem(at: tmpURL, to: destURL)
                print("[NativeAudioEngine] Перемещён в Documents/Imported/: \(destURL.path)")
            } else {
                try fm.moveItem(at: tmpURL, to: destURL)
                print("[NativeAudioEngine] Перемещён в Documents/Imported/ (без scope): \(destURL.path)")
            }
        } catch {
            print("[NativeAudioEngine] Ошибка перемещения в Documents/Imported/: \(error)")
            return tmpURL // fallback
        }
        
        return destURL
    }

    // MARK: - JS API: очередь и транспорт

    @objc func setQueue(_ call: CAPPluginCall) {
        let raw = call.getArray("items", JSObject.self) ?? []
        let items: [QueueItem] = raw.compactMap { o in
            guard let id = o["id"] as? String, let path = o["path"] as? String else { return nil }
            return QueueItem(id: id, path: path,
                             title: o["title"] as? String ?? "",
                             artist: o["artist"] as? String ?? "",
                             album: o["album"] as? String ?? "")
        }
        if let r = call.getString("repeat") { repeatMode = r }
        DispatchQueue.main.async {
            self.queue = items
            if let cid = self.currentId, let i = items.firstIndex(where: { $0.id == cid }) {
                self.index = i
            } else if self.currentId != nil {
                self.index = -1
            }
            if self.index >= 0 { self.updateNowPlaying() }
            call.resolve(["count": items.count, "index": self.index])
        }
    }

    @objc func playTrack(_ call: CAPPluginCall) {
        guard let id = call.getString("id") else { call.reject("id required"); return }
        let autoplay = call.getBool("autoplay") ?? true
        let startAt = call.getDouble("position") ?? 0
        DispatchQueue.main.async {
            guard let i = self.queue.firstIndex(where: { $0.id == id }) else {
                call.reject("Трек не найден в очереди")
                return
            }
            if self.loadItem(at: i, autoplay: autoplay, startAt: startAt) {
                call.resolve(["duration": self.duration, "position": self.currentPosition()])
            } else {
                call.reject("Не удалось загрузить трек")
            }
        }
    }

    @objc func play(_ call: CAPPluginCall) {
        DispatchQueue.main.async { self.startPlayback(); call.resolve() }
    }

    @objc func pause(_ call: CAPPluginCall) {
        DispatchQueue.main.async { self.pausePlayback(); call.resolve() }
    }

    @objc func next(_ call: CAPPluginCall) {
        DispatchQueue.main.async { self.goNext(); call.resolve() }
    }

    @objc func previous(_ call: CAPPluginCall) {
        DispatchQueue.main.async { self.goPrevious(); call.resolve() }
    }

    @objc func stop(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            self.generation += 1
            self.player.stop()
            self.player.reset()
            self.isPlaying = false
            self.pausedPosition = 0
            self.endedNaturally = false
            self.file = nil
            self.fileLength = 0
            self.currentId = nil
            self.index = -1
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            self.emitState()
            call.resolve()
        }
    }

    @objc func seek(_ call: CAPPluginCall) {
        let pos = call.getDouble("position") ?? 0
        DispatchQueue.main.async {
            self.seekTo(pos)
            call.resolve(["position": self.currentPosition(), "playing": self.isPlaying])
        }
    }

    @objc func getState(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            call.resolve([
                "id": self.currentId ?? "",
                "index": self.index,
                "playing": self.isPlaying,
                "position": self.currentPosition(),
                "duration": self.duration,
                "rate": self.effectiveRate,
                "roughRiderLoaded": self.roughRider != nil,
                "roughRiderName": self.roughRiderName,
                "roughRiderBypass": self.roughRiderBypass,
                "outputDb": self.outputDb
            ])
        }
    }

    @objc func setVolume(_ call: CAPPluginCall) {
        volume = Float(max(0, min(1, call.getDouble("volume") ?? 1)))
        DispatchQueue.main.async {
            self.engine.mainMixerNode.outputVolume = self.volume
            call.resolve()
        }
    }

    // MARK: - JS API: DSP

    @objc func setEQ(_ call: CAPPluginCall) {
        let enabled = call.getBool("enabled") ?? false
        let bands: [Float] = (call.getArray("bands") ?? []).compactMap { v in
            if let n = v as? NSNumber { return n.floatValue }
            if let d = v as? Double { return Float(d) }
            if let i = v as? Int { return Float(i) }
            return nil
        }
        let preamp = Float(call.getDouble("preamp") ?? 0)
        DispatchQueue.main.async {
            for (i, band) in self.eq.bands.enumerated() {
                let g = i < bands.count ? max(-12, min(12, bands[i])) : 0
                band.gain = g
                band.bypass = (g == 0)                   // нулевые полосы не обрабатываются
            }
            self.eq.globalGain = max(-12, min(12, preamp))
            let flat = bands.allSatisfy { $0 == 0 } && preamp == 0
            self.eq.bypass = !enabled || flat
            call.resolve(["active": !self.eq.bypass])
        }
    }

    @objc func setRate(_ call: CAPPluginCall) {
        let enabled = call.getBool("enabled") ?? false
        let r = Float(max(0.5, min(2.0, call.getDouble("rate") ?? 1)))
        let keep = call.getBool("preservePitch") ?? true
        DispatchQueue.main.async {
            self.rateEnabled = enabled
            self.rate = r
            self.preservePitch = keep
            let eff = enabled ? r : 1
            self.timePitch.rate = eff
            // «Винил»: тон меняется вместе со скоростью (1200 центов = октава)
            self.timePitch.pitch = (enabled && !keep) ? 1200 * log2(eff) : 0
            self.timePitch.bypass = (eff == 1 && self.timePitch.pitch == 0)
            self.updateNowPlaying()
            self.emitState()
            call.resolve()
        }
    }

    // MARK: - JS API: метаданные / обложка / текст

    /// Теги + длительность + СВОЯ обложка файла (data:image/jpeg;base64).
    /// Вызывается из JS последовательно (for…of + await), результат кладётся
    /// в запись конкретного трека IndexedDB по его id.
    @objc func readMetadata(_ call: CAPPluginCall) {
        guard let path = call.getString("path") else { call.reject("path required"); return }
        guard let url = accessibilityURL(for: path) else { call.reject("Неверный путь: \(path)"); return }

        DispatchQueue.global(qos: .userInitiated).async {
            var out: [String: Any] = [:]
            let asset = AVURLAsset(url: url)
            let seconds = CMTimeGetSeconds(asset.duration)
            if seconds.isFinite && seconds > 0 { out["duration"] = seconds }

            var artworkData: Data?

            // 1. commonMetadata (и iTunes Metadata через неё тоже может придти)
            for item in asset.commonMetadata {
                guard let key = item.commonKey else { continue }
                if key == .commonKeyTitle {
                    if let v = item.stringValue?.pulseTrimmed, !v.isEmpty { out["title"] = v }
                } else if key == .commonKeyArtist {
                    if let v = item.stringValue?.pulseTrimmed, !v.isEmpty { out["artist"] = v }
                } else if key == .commonKeyAlbumName {
                    if let v = item.stringValue?.pulseTrimmed, !v.isEmpty { out["album"] = v }
                } else if key == .commonKeyArtwork {
                    if artworkData == nil { artworkData = item.dataValue }
                }
            }

            // 2. ID3 метаданные (APID artwork)
            if artworkData == nil {
                for item in asset.metadata(forFormat: .id3Metadata) {
                    let ident = (item.identifier?.rawValue ?? "").lowercased()
                    if ident.contains("apic") || ident.contains("covr") || ident.contains("artwork") {
                        artworkData = item.dataValue
                        break
                    }
                    if artworkData == nil, ident.contains("trck") || ident.contains("tracknumber") || ident.contains("trkn") {
                        if out["track"] == nil {
                            if let s = item.stringValue?.pulseTrimmed, let n = NativeAudioEnginePlugin.firstNumber(s) { out["track"] = n }
                            else if let n = item.numberValue?.intValue, n > 0 { out["track"] = n }
                        }
                    }
                }
            }

            // 3. iTunes Metadata
            if artworkData == nil {
                for item in asset.metadata(forFormat: .iTunesMetadata) {
                    let ident = (item.identifier?.rawValue ?? "").lowercased()
                    if ident.contains("apic") || ident.contains("covr") || ident.contains("artwork") {
                        artworkData = item.dataValue
                        break
                    }
                }
            }

            // Номер трека / диска, альбомный исполнитель, текст — по идентификаторам формата (из полного списка)
            for item in asset.metadata {
                let ident = (item.identifier?.rawValue ?? "").lowercased()
                if ident.isEmpty { continue }
                let string = item.stringValue?.pulseTrimmed
                if ident.contains("trck") || ident.contains("tracknumber") || ident.contains("trkn") {
                    if out["track"] == nil {
                        if let s = string, let n = NativeAudioEnginePlugin.firstNumber(s) { out["track"] = n }
                        else if let n = item.numberValue?.intValue, n > 0 { out["track"] = n }
                    }
                } else if ident.contains("tpos") || ident.contains("discnumber") || ident.contains("disk") {
                    if out["disc"] == nil {
                        if let s = string, let n = NativeAudioEnginePlugin.firstNumber(s) { out["disc"] = n }
                        else if let n = item.numberValue?.intValue, n > 0 { out["disc"] = n }
                    }
                } else if ident.contains("tpe2") || ident.contains("albumartist") {
                    if out["albumArtist"] == nil, let s = string, !s.isEmpty { out["albumArtist"] = s }
                } else if ident.contains("uslt") || ident.contains("unsyncedlyrics") || ident.contains("lyrics") {
                    if out["lyrics"] == nil, let s = string, !s.isEmpty { out["lyrics"] = s }
                }
            }

            if let data = artworkData, let img = UIImage(data: data) {
                if let big = NativeAudioEnginePlugin.jpegDataURL(img, maxSide: 600, quality: 0.85) {
                    out["coverImage"] = big
                    out["coverThumb"] = NativeAudioEnginePlugin.jpegDataURL(img, maxSide: 120, quality: 0.8)
                        ?? big
                }
            }

            out["path"] = path
            DispatchQueue.main.async { call.resolve(out) }
        }
    }

    /// Текст .lrc/.txt с определением кодировки (UTF-8 → Windows-1251 → Latin-1).
    @objc func readText(_ call: CAPPluginCall) {
        guard let path = call.getString("path") else { call.reject("path required"); return }
        guard let url = accessibilityURL(for: path) else { call.reject("Неверный путь: \(path)"); return }

        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let data = try Data(contentsOf: url)
                var text = String(data: data, encoding: .utf8)
                if text == nil { text = String(data: data, encoding: .windowsCP1251) }
                if text == nil { text = String(data: data, encoding: .isoLatin1) }
                DispatchQueue.main.async { call.resolve(["text": text ?? ""]) }
            } catch {
                DispatchQueue.main.async {
                    call.reject("Не удалось прочитать файл: \(error.localizedDescription)")
                }
            }
        }
    }

    @objc func updateTrackInfo(_ call: CAPPluginCall) {
        guard let id = call.getString("id") else { call.reject("id required"); return }
        let title = call.getString("title"), artist = call.getString("artist"), album = call.getString("album")
        DispatchQueue.main.async {
            if let i = self.queue.firstIndex(where: { $0.id == id }) {
                if let t = title { self.queue[i].title = t }
                if let a = artist { self.queue[i].artist = a }
                if let al = album { self.queue[i].album = al }
                if i == self.index { self.updateNowPlaying() }
            }
            call.resolve()
        }
    }

    /// Запасной путь: JS прислал обложку из IndexedDB (data:image/jpeg;base64,…).
    @objc func setArtwork(_ call: CAPPluginCall) {
        guard let id = call.getString("id") else { call.reject("id required"); return }
        let dataUrl = call.getString("dataUrl")
        DispatchQueue.main.async {
            guard id == self.currentId else { call.resolve(["applied": false]); return }
            if self.artworkFromFile { call.resolve(["applied": false]); return }   // картинка из файла важнее
            var img: UIImage?
            if let s = dataUrl, let comma = s.firstIndex(of: ","),
               let data = Data(base64Encoded: String(s[s.index(after: comma)...])) {
                img = UIImage(data: data)
            }
            self.artworkImage = img        // nil → заглушка
            self.updateNowPlaying()
            call.resolve(["applied": true])
        }
    }

    // MARK: - JS API: AUv3 (RoughRider3)

    private func effectComponents() -> [AVAudioUnitComponent] {
        let types: [OSType] = [kAudioUnitType_Effect, kAudioUnitType_MusicEffect]
        return types.flatMap { t -> [AVAudioUnitComponent] in
            let desc = AudioComponentDescription(componentType: t, componentSubType: 0,
                                                 componentManufacturer: 0, componentFlags: 0,
                                                 componentFlagsMask: 0)
            return AVAudioUnitComponentManager.shared().components(matching: desc)
        }
    }

    private static func fourCC(_ v: OSType) -> String {
        let bytes = [UInt8((v >> 24) & 0xff), UInt8((v >> 16) & 0xff),
                     UInt8((v >> 8) & 0xff), UInt8(v & 0xff)]
        return String(bytes: bytes, encoding: .ascii) ?? String(v)
    }

    private func installedUnitNames(limit: Int = 12) -> [String] {
        effectComponents().prefix(limit).map { "\($0.manufacturerName) — \($0.name)" }
    }

    @objc func listAudioUnits(_ call: CAPPluginCall) {
        let list: [JSObject] = effectComponents().map { c in
            let d = c.audioComponentDescription
            return [
                "name": c.name,
                "manufacturer": c.manufacturerName,
                "version": c.versionString,
                "type": NativeAudioEnginePlugin.fourCC(d.componentType),
                "subtype": NativeAudioEnginePlugin.fourCC(d.componentSubType),
                "manufacturerCode": NativeAudioEnginePlugin.fourCC(d.componentManufacturer)
            ]
        }
        call.resolve(["units": list])
    }

    private func findRoughRider(_ hint: String?) -> AVAudioUnitComponent? {
        let all = effectComponents()
        if let c = all.first(where: {
            let n = $0.name.lowercased()
            return n.contains("roughrider") || n.contains("rough rider") || n.contains("roughrider3")
        }) { return c }
        if let c = all.first(where: {
            $0.manufacturerName.lowercased().contains("audio damage")
        }) { return c }
        if let h = hint?.lowercased(), !h.isEmpty,
           let c = all.first(where: { $0.name.lowercased().contains(h) }) { return c }
        return nil
    }

    @objc func loadRoughRider(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            if let rr = self.roughRider {
                call.resolve([
                    "loaded": true,
                    "name": self.roughRiderName,
                    "bypass": rr.auAudioUnit.shouldBypassEffect,
                    "outputDb": self.outputDb
                ])
                return
            }
            guard let comp = self.findRoughRider(call.getString("name")) else {
                let installed = self.installedUnitNames()
                let list = installed.isEmpty ? "AUv3-эффекты не найдены" : installed.joined(separator: "; ")
                call.reject("RoughRider3 не найден среди установленных AUv3 (\(list)). Откройте приложение RoughRider3 один раз и повторите.")
                return
            }
            let bypass = call.getBool("bypass") ?? self.roughRiderBypass
            AVAudioUnit.instantiate(with: comp.audioComponentDescription, options: []) { [weak self] unit, error in
                DispatchQueue.main.async {
                    guard let self = self else { return }
                    guard let unit = unit else {
                        call.reject("Не удалось загрузить \(comp.name): \(error?.localizedDescription ?? "unknown")")
                        return
                    }
                    // Формат проверяем ДО подключения (иначе AVAudioEngine бросит исключение)
                    do {
                        let au = unit.auAudioUnit
                        if au.inputBusses.count > 0 { try au.inputBusses[0].setFormat(self.chainFormat) }
                        if au.outputBusses.count > 0 { try au.outputBusses[0].setFormat(self.chainFormat) }
                    } catch {
                        call.reject("\(comp.name) не поддерживает формат \(Int(self.chainFormat.sampleRate)) Гц стерео: \(error.localizedDescription)")
                        return
                    }

                    self.restoreRoughRiderState(unit.auAudioUnit)
                    self.insertRoughRider(unit, name: comp.name, bypass: bypass)
                    self.notifyListeners("roughRider", data: [
                        "loaded": true, "name": comp.name, "bypass": bypass, "outputDb": self.outputDb
                    ])
                    call.resolve(["loaded": true, "name": comp.name,
                                  "bypass": bypass, "outputDb": self.outputDb])
                }
            }
        }
    }

    /// Вставка AUv3 в граф с сохранением позиции и состояния воспроизведения.
    private func insertRoughRider(_ unit: AVAudioUnit, name: String, bypass: Bool) {
        let pos = currentPosition()
        let wasPlaying = isPlaying

        generation += 1
        player.stop()
        player.reset()
        isPlaying = false
        engine.stop()                 // полностью гасим рендер, чтобы безопасно менять граф

        engine.attach(unit)
        roughRider = unit
        roughRiderName = name
        connectTail()

        unit.auAudioUnit.shouldBypassEffect = bypass
        roughRiderBypass = bypass
        applyOutputDb()

        pausedPosition = pos
        scheduleFrom(seconds: pos)

        if startEngineIfNeeded(), wasPlaying {
            player.play()
            isPlaying = true
        }
        updateNowPlaying()
        emitState()
    }

    @objc func unloadRoughRider(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            guard let rr = self.roughRider else { call.resolve(["loaded": false]); return }
            self.saveRoughRiderState()

            let pos = self.currentPosition()
            let was = self.isPlaying
            self.generation += 1
            self.player.stop()
            self.player.reset()
            self.isPlaying = false
            self.engine.stop()        // полностью гасим рендер, чтобы безопасно менять граф

            self.engine.disconnectNodeOutput(rr)
            self.engine.detach(rr)
            self.roughRider = nil
            self.roughRiderName = ""
            self.connectTail()

            self.pausedPosition = pos
            self.scheduleFrom(seconds: pos)
            if self.startEngineIfNeeded(), was {
                self.player.play()
                self.isPlaying = true
            }
            self.updateNowPlaying()
            self.emitState()
            self.notifyListeners("roughRider", data: ["loaded": false, "name": "", "bypass": true])
            call.resolve(["loaded": false])
        }
    }

    @objc func setRoughRiderBypass(_ call: CAPPluginCall) {
        let bypass = call.getBool("bypass") ?? false
        DispatchQueue.main.async {
            self.roughRiderBypass = bypass
            self.roughRider?.auAudioUnit.shouldBypassEffect = bypass
            call.resolve(["loaded": self.roughRider != nil, "bypass": bypass])
        }
    }

    /// Output Level сразу после RoughRider3: −18…+12 dB, по умолчанию 0 dB.
    @objc func setRoughRiderOutput(_ call: CAPPluginCall) {
        let db = max(-18.0, min(12.0, call.getDouble("db") ?? 0))
        DispatchQueue.main.async {
            self.outputDb = db
            UserDefaults.standard.set(db, forKey: NativeAudioEnginePlugin.outputDbKey)
            self.applyOutputDb()
            self.notifyListeners("roughRiderOutput", data: ["db": db])
            call.resolve(["db": db])
        }
    }

    private func applyOutputDb() {
        let db = max(-18.0, min(12.0, outputDb))
        let linear = pow(10.0, db / 20.0)
        // AVAudioMixerNode.outputVolume — 0…1 (то есть 0…−∞ dB)
        outputMixer.outputVolume = Float(min(1.0, linear))
        // Положительная часть диапазона — прозрачный make-up на трим-узле
        outputTrim.globalGain = Float(max(0.0, db))
        if let band = outputTrim.bands.first { band.bypass = true }
    }

    @objc func getRoughRiderState(_ call: CAPPluginCall) {
        call.resolve([
            "loaded": roughRider != nil,
            "name": roughRiderName,
            "bypass": roughRiderBypass,
            "outputDb": outputDb,
            "available": findRoughRider(nil) != nil,
            "installed": installedUnitNames()
        ])
    }

    @objc func openRoughRiderUI(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            guard let rr = self.roughRider else { call.reject("RoughRider3 не загружен"); return }
            guard let presenter = self.bridge?.viewController else { call.reject("Нет корневого контроллера"); return }
            guard presenter.presentedViewController == nil else {
                call.reject("Закройте открытое нативное окно и повторите")
                return
            }

            rr.auAudioUnit.requestViewController { [weak self] (vc: UIViewController?) in
                DispatchQueue.main.async {
                    guard let self = self else { return }
                    guard let vc = vc else {
                        call.reject("RoughRider3 не предоставляет собственное окно (requestViewController = nil)")
                        return
                    }
                    let title = self.roughRiderName.isEmpty ? "RoughRider3" : self.roughRiderName
                    let host = AUHostViewController(content: vc, title: title, bypass: self.roughRiderBypass)
                    host.onBypass = { [weak self] b in
                        guard let self = self else { return }
                        self.roughRiderBypass = b
                        self.roughRider?.auAudioUnit.shouldBypassEffect = b
                        self.notifyListeners("roughRider", data: [
                            "loaded": true, "name": self.roughRiderName, "bypass": b,
                            "outputDb": self.outputDb
                        ])
                    }
                    host.onClose = { [weak self] in self?.saveRoughRiderState() }

                    let nav = UINavigationController(rootViewController: host)
                    nav.modalPresentationStyle = .fullScreen
                    nav.overrideUserInterfaceStyle = .dark
                    presenter.present(nav, animated: true)
                    call.resolve(["opened": true])
                }
            }
        }
    }

    // Пресет RoughRider3 переживает перезапуск приложения
    private func saveRoughRiderState() {
        guard let st = roughRider?.auAudioUnit.fullState else { return }
        if let data = try? PropertyListSerialization.data(fromPropertyList: st, format: .binary, options: 0) {
            UserDefaults.standard.set(data, forKey: NativeAudioEnginePlugin.rrStateKey)
        }
    }

    private func restoreRoughRiderState(_ au: AUAudioUnit) {
        guard let data = UserDefaults.standard.data(forKey: NativeAudioEnginePlugin.rrStateKey),
              let st = try? PropertyListSerialization.propertyList(from: data, options: [], format: nil) as? [String: Any]
        else { return }
        au.fullState = st
    }

    // MARK: - Утилиты

    private static func firstNumber(_ s: String) -> Int? {
        guard let m = s.range(of: "\\d+", options: .regularExpression) else { return nil }
        return Int(s[m])
    }
}

// MARK: - Окно AUv3 поверх плеера

private final class AUHostViewController: UIViewController {
    private let content: UIViewController
    private let bypassSwitch = UISwitch()
    var onBypass: ((Bool) -> Void)?
    var onClose: (() -> Void)?

    init(content: UIViewController, title: String, bypass: Bool) {
        self.content = content
        super.init(nibName: nil, bundle: nil)
        self.title = title
        bypassSwitch.isOn = bypass
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) not used") }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = UIColor(red: 0.03, green: 0.03, blue: 0.04, alpha: 1)

        addChild(content)
        content.view.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(content.view)
        NSLayoutConstraint.activate([
            content.view.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor),
            content.view.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor),
            content.view.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor),
            content.view.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor)
        ])
        content.didMove(toParent: self)

        let label = UILabel()
        label.text = "Bypass"
        label.font = .systemFont(ofSize: 15, weight: .semibold)
        label.textColor = .white
        bypassSwitch.addTarget(self, action: #selector(bypassChanged), for: .valueChanged)

        let stack = UIStackView(arrangedSubviews: [label, bypassSwitch])
        stack.spacing = 8
        stack.alignment = .center
        navigationItem.leftBarButtonItem = UIBarButtonItem(customView: stack)
        navigationItem.rightBarButtonItem = UIBarButtonItem(barButtonSystemItem: .done,
                                                            target: self, action: #selector(close))

        navigationController?.navigationBar.titleTextAttributes = [.foregroundColor: UIColor.white]
    }

    @objc private func bypassChanged() { onBypass?(bypassSwitch.isOn) }

    @objc private func close() {
        onClose?()
        dismiss(animated: true)
    }
}

// MARK: - UIDocumentPickerDelegate

extension NativeAudioEnginePlugin: UIDocumentPickerDelegate {

    public func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        // pickerProxy уже сделал dismiss(animated: true) перед вызовом сюда
        pickerProxy = nil
        guard let call = pickerCall else { return }   // не наш picker
        pickerCall = nil
        let kind = pickerKind

        guard !urls.isEmpty else {
            call.resolve(["canceled": true])
            return
        }

        // КРИТИЧНО: захват security-scoped доступа ДО ухода в фоновый поток.
        // В iOS разрешение действует только внутри текущего вызова делегата —
        // после выхода из didPickDocumentsAt iOS автоматически отзывает доступ.
        // Поэтому делаем startAccessingSecurityScopedResource() синхронно ЗДЕСЬ,
        // а дальше уже в DispatchQueue.global работаем с уже «захваченными» URL.
        var securedURLs: [URL] = []
        for url in urls {
            let ok = url.startAccessingSecurityScopedResource()
            if ok {
                securedURLs.append(url)
            } else {
                print("[NativeAudioEngine] Не удалось захватить security scope для: \(url.path)")
                // Всё равно сохраняем URL — возможно, доступ не нужен (asCopy=true для папок)
                securedURLs.append(url)
            }
            if folderAccess[url.path] == nil {
                folderAccess[url.path] = url
            }
            saveBookmark(for: url)
        }

        // 2. Фоновая обработка. Для папки — рекурсивный обход (scanFolder).
        //    Для файлов — каждый выбранный элемент классифицируем по факту:
        //    папку разворачиваем сканнером, аудио/текст добавляем как есть.
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            guard let self = self else { call.reject("Плагин недоступен"); return }
            defer {
                // Отпускаем security scope после завершения обработки
                for u in securedURLs { u.stopAccessingSecurityScopedResource() }
            }

            var allTracks: [[String: Any]] = []
            var allLyrics: [[String: Any]] = []
            var lrcCount = 0

            if securedURLs.count == 1, let first = securedURLs.first, self.isDirectory(first) {
                let outcome = self.scanFolder(at: first)
                allTracks = outcome.tracks
                allLyrics = outcome.lyrics
                lrcCount = outcome.lrcCount
                let payload: [String: Any] = [
                    "canceled": false,
                    "kind": kind,
                    "folderName": outcome.folderName,
                    "rootPath": outcome.rootPath,
                    "rootUri": outcome.rootUri,
                    "path": outcome.rootPath,
                    "uri": outcome.rootUri,
                    "audioCount": outcome.tracks.count,
                    "lrcCount": outcome.lrcCount,
                    "count": outcome.tracks.count,
                    "tracks": outcome.tracks,
                    "lyrics": outcome.lyrics
                ]
                DispatchQueue.main.async { call.resolve(payload) }
                return
            }

            // Файлы (pickFiles): папки среди выбранного тоже разворачиваем.
            for url in securedURLs {
                if self.isDirectory(url) {
                    let outcome = self.scanFolder(at: url)
                    allTracks.append(contentsOf: outcome.tracks)
                    allLyrics.append(contentsOf: outcome.lyrics)
                    lrcCount += outcome.lrcCount
                    continue
                }
                let ext = url.pathExtension.lowercased()
                if NativeAudioEnginePlugin.audioExts.contains(ext) {
                    let parent = url.deletingLastPathComponent()
                    let rootName = parent.lastPathComponent.isEmpty ? "Файлы" : parent.lastPathComponent
                    
                    // Если asCopy: true (pickFiles) — перемещаем файл в Documents/Imported/
                    let finalURL: URL
                    if kind == "files" {
                        finalURL = self.moveImportedFileToDocuments(url)
                    } else {
                        finalURL = url
                    }
                    
                    allTracks.append([
                        "id": "f:" + finalURL.path,
                        "path": finalURL.path,
                        "uri": finalURL.absoluteString,
                        "name": finalURL.lastPathComponent,
                        "rel": finalURL.lastPathComponent,
                        "folder": rootName,
                        "size": self.fileSize(finalURL),
                        "rootPath": parent.standardizedFileURL.path,
                        "rootUri": parent.absoluteString,
                        "rootName": rootName
                    ])
                } else if NativeAudioEnginePlugin.lyricExts.contains(ext) {
                    if ext == "lrc" { lrcCount += 1 }
                    allLyrics.append([
                        "path": url.path,
                        "uri": url.absoluteString,
                        "name": url.lastPathComponent,
                        "rel": url.lastPathComponent
                    ])
                }
            }

            // .lrc/.txt, выбранные вместе с аудио, привязываем по тому же
            // ключу «путь без расширения» (как в scanFolder).
            var lrcMap: [String: URL] = [:]
            for l in allLyrics {
                guard let p = l["path"] as? String, let u = URL(string: "file://" + p) else { continue }
                let key = (p as NSString).deletingPathExtension.lowercased()
                let isLrc = u.pathExtension.lowercased() == "lrc"
                if let prev = lrcMap[key], prev.pathExtension.lowercased() == "lrc", !isLrc { continue }
                lrcMap[key] = u
            }
            for i in allTracks.indices {
                guard let p = allTracks[i]["path"] as? String else { continue }
                let key = (p as NSString).deletingPathExtension.lowercased()
                if let l = lrcMap[key] {
                    allTracks[i]["lrcPath"] = l.path
                    allTracks[i]["lrcUri"] = l.absoluteString
                    allTracks[i]["lrcName"] = l.lastPathComponent
                }
            }

            let firstParent = securedURLs.first?.deletingLastPathComponent()
            let rootName = firstParent?.lastPathComponent ?? "Файлы"
            let payload: [String: Any] = [
                "canceled": false,
                "kind": kind,
                "folderName": rootName,
                "rootPath": firstParent?.standardizedFileURL.path ?? "",
                "rootUri": firstParent?.absoluteString ?? "",
                "path": firstParent?.standardizedFileURL.path ?? "",
                "uri": firstParent?.absoluteString ?? "",
                "audioCount": allTracks.count,
                "lrcCount": lrcCount,
                "count": allTracks.count,
                "tracks": allTracks,
                "lyrics": allLyrics
            ]
            DispatchQueue.main.async { call.resolve(payload) }
        }
    }

    private func isDirectory(_ url: URL) -> Bool {
        let values = try? url.resourceValues(forKeys: [.isDirectoryKey])
        if let isDir = values?.isDirectory { return isDir }
        var isDir: ObjCBool = false
        return FileManager.default.fileExists(atPath: url.path, isDirectory: &isDir) && isDir.boolValue
    }

    public func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        pickerProxy = nil
        pickerCall?.resolve(["canceled": true])
        pickerCall = nil
    }
}

// MARK: - Мелочи

private extension String {
    var pulseTrimmed: String {
        trimmingCharacters(in: .whitespacesAndNewlines.union(.controlCharacters))
            .replacingOccurrences(of: "\u{0}", with: "")
    }
}
