import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct MusicFilePicker: UIViewControllerRepresentable {
    let onFilesPicked: ([URL]) -> Void

    // Use standard built-in UTType.data instead of custom UTTypes (like dev.shelt33r.lrc):
    // DOCRemoteViewController (out-of-process Files picker) can reject or drop the whole
    // multi-selection batch when a custom UTType (.lrc) is selected alongside audio files.
    // Folders do not conform to .data (they remain navigable), and LibraryManager filters
    // strictly by supported audio + .lrc/.txt extensions.
    static let audioContentTypes: [UTType] = [.data]

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        // asCopy: true copies/clones picked files into the app's own tmp/Inbox sandbox,
        // which works reliably in sideloaded / certificate-signed builds without external
        // security-scoped FileProvider extensions. LibraryManager.importFiles immediately
        // moves those tmp/Inbox files into Documents/ via O(1) APFS rename.
        let picker = UIDocumentPickerViewController(
            forOpeningContentTypes: Self.audioContentTypes,
            asCopy: true
        )
        picker.delegate = context.coordinator
        picker.allowsMultipleSelection = true
        picker.modalPresentationStyle = .formSheet
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    static func dismantleUIViewController(_ uiViewController: UIDocumentPickerViewController, coordinator: Coordinator) {
        uiViewController.delegate = nil
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(onFilesPicked: onFilesPicked)
    }

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onFilesPicked: ([URL]) -> Void

        init(onFilesPicked: @escaping ([URL]) -> Void) {
            self.onFilesPicked = onFilesPicked
        }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            controller.delegate = nil
            onFilesPicked(urls)
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            controller.delegate = nil
        }
    }
}

struct MusicFolderPicker: UIViewControllerRepresentable {
    let onPick: (URL) -> Void

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.folder])
        picker.delegate = context.coordinator
        picker.allowsMultipleSelection = false
        picker.modalPresentationStyle = .formSheet
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    static func dismantleUIViewController(_ uiViewController: UIDocumentPickerViewController, coordinator: Coordinator) {
        uiViewController.delegate = nil
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(onPick: onPick)
    }

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onPick: (URL) -> Void

        init(onPick: @escaping (URL) -> Void) {
            self.onPick = onPick
        }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            controller.delegate = nil
            if let url = urls.first {
                onPick(url)
            }
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            controller.delegate = nil
        }
    }
}
