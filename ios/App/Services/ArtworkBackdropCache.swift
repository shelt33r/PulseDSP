import UIKit
import SwiftUI
import CoreImage
import CoreImage.CIFilterBuiltins

final class BackdropResult: @unchecked Sendable {
    let image: UIImage
    let accentColor: Color

    init(image: UIImage, accentColor: Color) {
        self.image = image
        self.accentColor = accentColor
    }
}

/// Generates and caches a low-resolution static blurred artwork image with dark grading
/// once per track on a background queue, ensuring zero ongoing GPU cost during playback.
final class ArtworkBackdropCache: @unchecked Sendable {
    static let shared = ArtworkBackdropCache()

    private let cache = NSCache<NSString, BackdropResult>()
    private let ciContext = CIContext(options: [.useSoftwareRenderer: false])
    private let queue = DispatchQueue(label: "dev.shelt33r.PulseDSP.backdrop", qos: .userInitiated)

    private init() {
        cache.countLimit = 16
    }

    func cachedBackdrop(for key: String) -> BackdropResult? {
        cache.object(forKey: key as NSString)
    }

    func backdrop(for key: String, sourceImage: UIImage?, completion: @escaping (BackdropResult?) -> Void) {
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
            if let cached = self.cache.object(forKey: nsKey) {
                DispatchQueue.main.async {
                    completion(cached)
                }
                return
            }
            let generated = self.renderBlurredBackdrop(from: source)
            if let res = generated {
                self.cache.setObject(res, forKey: nsKey)
            }
            DispatchQueue.main.async {
                completion(generated)
            }
        }
    }

    func clearCache() {
        cache.removeAllObjects()
    }

    private func renderBlurredBackdrop(from image: UIImage) -> BackdropResult? {
        // Downscale to 160x160 (matching Android ArtworkBackdropCache.kt) for fast, low-power blur
        let targetSize = CGSize(width: 160, height: 160)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: targetSize, format: format)
        let smallImg = renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: targetSize))
        }

        let accent = extractVibrantAccentColor(from: smallImg)

        guard let ciInput = CIImage(image: smallImg) else { return nil }
        let targetExtent = CGRect(origin: .zero, size: targetSize)

        // Core Image chain: clampedToExtent() -> CIColorControls -> CIGaussianBlur -> crop(extent)
        let clamped = ciInput.clampedToExtent()

        let colorControls = CIFilter.colorControls()
        colorControls.inputImage = clamped
        colorControls.saturation = 1.15
        colorControls.brightness = -0.18
        colorControls.contrast = 1.05

        guard let graded = colorControls.outputImage else { return nil }

        let blurFilter = CIFilter.gaussianBlur()
        blurFilter.inputImage = graded
        blurFilter.radius = 22.0

        guard let blurred = blurFilter.outputImage?.cropped(to: targetExtent),
              let cgImage = ciContext.createCGImage(blurred, from: targetExtent) else {
            return nil
        }

        return BackdropResult(image: UIImage(cgImage: cgImage), accentColor: accent)
    }

    private func extractVibrantAccentColor(from smallImage: UIImage) -> Color {
        guard let cg = smallImage.cgImage else { return PulseTheme.accent }
        let width = cg.width
        let height = cg.height
        let bytesPerPixel = 4
        let bytesPerRow = width * bytesPerPixel
        var pixels = [UInt8](repeating: 0, count: height * bytesPerRow)

        guard let ctx = CGContext(
            data: &pixels,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: bytesPerRow,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        ) else {
            return PulseTheme.accent
        }

        ctx.draw(cg, in: CGRect(x: 0, y: 0, width: width, height: height))

        var bestScore: Double = 0
        var bestR: Double = 233.0 / 255.0
        var bestG: Double = 30.0 / 255.0
        var bestB: Double = 90.0 / 255.0

        let step = 4
        for y in stride(from: 0, to: height, by: step) {
            for x in stride(from: 0, to: width, by: step) {
                let offset = y * bytesPerRow + x * bytesPerPixel
                let r = Double(pixels[offset]) / 255.0
                let g = Double(pixels[offset + 1]) / 255.0
                let b = Double(pixels[offset + 2]) / 255.0

                let maxC = max(r, max(g, b))
                let minC = min(r, min(g, b))
                let delta = maxC - minC
                let lum = 0.5 * (maxC + minC)
                let sat = delta == 0 ? 0 : delta / (1.0 - abs(2.0 * lum - 1.0))

                // Favor vibrant colors with comfortable luminance so progress fill stays legible
                guard sat > 0.22, lum > 0.22, lum < 0.80 else { continue }
                let score = sat * 2.0 + (1.0 - abs(lum - 0.52))
                if score > bestScore {
                    bestScore = score
                    bestR = r
                    bestG = g
                    bestB = b
                }
            }
        }

        if bestScore > 0 {
            return Color(red: bestR, green: bestG, blue: bestB)
        }
        return PulseTheme.accent
    }
}
