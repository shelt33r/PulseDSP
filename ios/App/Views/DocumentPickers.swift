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

    func presentJsonFilePicker(onPick: @escaping (URL) -> Void) {
        guard let host = Self.topMostViewController() else { return }
        onPickURLs = { urls in
            if let first = urls.first {
                onPick(first)
            }
        }
        let picker = UIDocumentPickerViewController(
            forOpeningContentTypes: [.json],
            asCopy: true
        )
        picker.delegate = self
        picker.allowsMultipleSelection = false
        picker.modalPresentationStyle = .formSheet
        host.present(picker, animated: true)
    }

    /// Presents folder picker directly via UIKit (avoids SwiftUI .sheet dismantleUIViewController race).
    func presentFolderPicker(onPick: @escaping (URL) -> Void) {
        guard let host = Self.topMostViewController() else { return }
        onPickURLs = { urls in
            if let first = urls.first {
                onPick(first)
            }
        }
        let picker = UIDocumentPickerViewController(
            forOpeningContentTypes: [.folder],
            asCopy: false
        )
        picker.delegate = self
        picker.allowsMultipleSelection = false
        picker.modalPresentationStyle = .formSheet
        host.present(picker, animated: true)
    }

    func presentShareSheet(for url: URL) {
        guard let host = Self.topMostViewController() else { return }
        let activity = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        if let popover = activity.popoverPresentationController {
            popover.sourceView = host.view
            popover.sourceRect = CGRect(x: host.view.bounds.midX, y: host.view.bounds.midY, width: 0, height: 0)
            popover.permittedArrowDirections = []
        }
        host.present(activity, animated: true)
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

/// SwiftUI wrapper around `UIDocumentPickerViewController` configured for selecting a folder
/// (`[.folder]`, `asCopy: false`) so iOS grants a security-scoped URL suitable for bookmarking.
struct FolderDocumentPicker: UIViewControllerRepresentable {
    @Binding var isPresented: Bool
    let onPick: (URL) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(isPresented: $isPresented, onPick: onPick)
    }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.folder], asCopy: false)
        picker.delegate = context.coordinator
        picker.allowsMultipleSelection = false
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        @Binding var isPresented: Bool
        let onPick: (URL) -> Void

        init(isPresented: Binding<Bool>, onPick: @escaping (URL) -> Void) {
            _isPresented = isPresented
            self.onPick = onPick
        }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            isPresented = false
            if let folderURL = urls.first {
                onPick(folderURL)
            }
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            isPresented = false
        }
    }
}
