import UIKit
import CoreImage
import CoreImage.CIFilterBuiltins

/// Generates and caches a low-resolution static blurred artwork image with a dark vignette
/// once per track on a background queue, ensuring zero ongoing GPU cost during playback.
final class ArtworkBackdropCache: @unchecked Sendable {
    static let shared = ArtworkBackdropCache()

    private let cache = NSCache<NSString, UIImage>()
    private let ciContext = CIContext(options: [.useSoftwareRenderer: false])
    private let queue = DispatchQueue(label: "dev.shelt33r.PulseDSP.backdrop", qos: .userInitiated)

    private init() {
        cache.countLimit = 16
    }

    func backdrop(for key: String, sourceImage: UIImage?, completion: @escaping (UIImage?) -> Void) {
        let nsKey = key as NSString
        if let cached = cache.object(forKey: nsKey) {
            completion(cached)
            return
        }

        guard let source = sourceImage else {
            completion(nil)
            return
        }

        queue.async { [weak self] in
            guard let self = self else { return }
            let generated = self.renderBlurredBackdrop(from: source)
            if let img = generated {
                self.cache.setObject(img, forKey: nsKey)
            }
            DispatchQueue.main.async {
                completion(generated)
            }
        }
    }

    private func renderBlurredBackdrop(from image: UIImage) -> UIImage? {
        // Downscale to 160x160 before blurring for fast, smooth, low-power blur
        let targetSize = CGSize(width: 160, height: 160)
        UIGraphicsBeginImageContextWithOptions(targetSize, true, 1.0)
        image.draw(in: CGRect(origin: .zero, size: targetSize))
        let small = UIGraphicsGetImageFromCurrentImageContext()
        UIGraphicsEndImageContext()

        guard let smallImg = small, let ciInput = CIImage(image: smallImg) else { return nil }

        let clamped = ciInput.clampedToExtent()
        let blurFilter = CIFilter.gaussianBlur()
        blurFilter.inputImage = clamped
        blurFilter.radius = 28.0

        guard let blurred = blurFilter.outputImage?.cropped(to: CGRect(origin: .zero, size: targetSize)) else {
            return nil
        }

        // Slightly darken so white SF Pro typography remains crisp
        let colorControls = CIFilter.colorControls()
        colorControls.inputImage = blurred
        colorControls.saturation = 1.15
        colorControls.brightness = -0.22
        colorControls.contrast = 1.05

        guard let output = colorControls.outputImage,
              let cgImage = ciContext.createCGImage(output, from: CGRect(origin: .zero, size: targetSize)) else {
            return nil
        }
        return UIImage(cgImage: cgImage)
    }
}
