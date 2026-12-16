import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// Presents `UIDocumentPickerViewController` directly on the topmost UIKit view controller
/// and retains the completion callback until `UIDocumentPickerDelegate` fires, avoiding
/// SwiftUI `.sheet` + `dismantleUIViewController` races that drop `didPickDocumentsAt`.
@MainActor
final class DocumentPickerPresenter: NSObject, UIDocumentPickerDelegate {
    static let shared = DocumentPickerPresenter()

    /// Strictly audio UTTypes so iOS greys out `.lrc`/`.txt` files and "Select All"
    /// picks only music files in one tap when external lyrics import is disabled.
    static let strictAudioContentTypes: [UTType] = {
        var types: [UTType] = [.audio, .mp3, .wav, .mpeg4Audio, .aiff]
        if let flac = UTType("org.xiph.flac") {
            types.append(flac)
        }
        return types
    }()

    private var onPickURLs: (([URL]) -> Void)?

    private override init() {
        super.init()
    }

    func presentFilePicker(includeLyrics: Bool, onPick: @escaping ([URL]) -> Void) {
        guard let host = Self.topMostViewController() else { return }
        onPickURLs = onPick

        let contentTypes: [UTType] = includeLyrics ? [.data] : Self.strictAudioContentTypes
        let picker = UIDocumentPickerViewController(
            forOpeningContentTypes: contentTypes,
            asCopy: true
        )
        picker.delegate = self
        picker.allowsMultipleSelection = true
        picker.modalPresentationStyle = .formSheet
        host.present(picker, animated: true)
    }

    func presentFolderPicker(onPick: @escaping (URL) -> Void) {
        guard let host = Self.topMostViewController() else { return }
        onPickURLs = { urls in
            if let folderURL = urls.first {
                onPick(folderURL)
            }
        }

        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.folder])
        picker.delegate = self
        picker.allowsMultipleSelection = false
        picker.modalPresentationStyle = .formSheet
        host.present(picker, animated: true)
    }

    nonisolated func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        Task { @MainActor in
            let callback = self.onPickURLs
            self.onPickURLs = nil
            callback?(urls)
        }
    }

    nonisolated func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        Task { @MainActor in
            self.onPickURLs = nil
        }
    }

    private static func topMostViewController() -> UIViewController? {
        let scenes = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .filter { $0.activationState == .foregroundActive || $0.activationState == .foregroundInactive }

        let keyWindow = scenes
            .flatMap(\.windows)
            .first(where: \.isKeyWindow)
            ?? scenes.flatMap(\.windows).first

        guard var top = keyWindow?.rootViewController else { return nil }
        while let presented = top.presentedViewController, !presented.isBeingDismissed {
            top = presented
        }
        return top
    }
}
