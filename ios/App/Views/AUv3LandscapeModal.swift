import SwiftUI
import AudioToolbox

struct AUv3LandscapeModal: UIViewControllerRepresentable {
    let audioUnit: AUAudioUnit
    let onDismiss: () -> Void

    func makeUIViewController(context: Context) -> AUv3HostViewController {
        OrientationLock.shared.isLandscape = true
        let vc = AUv3HostViewController(audioUnit: audioUnit)
        vc.onDismissRequested = {
            MainActor.assumeIsolated {
                OrientationLock.shared.isLandscape = false
                onDismiss()
            }
        }
        return vc
    }

    func updateUIViewController(_ uiViewController: AUv3HostViewController, context: Context) {}

    static func dismantleUIViewController(_ uiViewController: AUv3HostViewController, coordinator: ()) {
        OrientationLock.shared.isLandscape = false
    }
}
