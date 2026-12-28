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
    private let queue = DispatchQueue(label: "dev.shelt33r.PulseDSP.backdrop", qos: .utility)

    private init() {
        cache.countLimit = 16
    }

    static func quantizeRadius(for intensity: Double) -> Int {
        let clamped = max(0.0, min(1.0, intensity))
        let raw = Int((clamped * 30.0).rounded())
        return max(0, min(30, (raw / 2) * 2))
    }

    func cachedBackdrop(for key: String, blurIntensity: Double = 0.67) -> BackdropResult? {
        let radius = Self.quantizeRadius(for: blurIntensity)
        let cacheKey = "\(key)_r\(radius)" as NSString
        return cache.object(forKey: cacheKey)
    }

    func backdrop(
        for key: String,
        sourceImage: UIImage?,
        blurIntensity: Double = 0.67,
        completion: @escaping (BackdropResult?) -> Void
    ) {
        let radius = Self.quantizeRadius(for: blurIntensity)
        let nsKey = "\(key)_r\(radius)" as NSString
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
            let generated = self.renderBlurredBackdrop(from: source, radius: radius)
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

    private func renderBlurredBackdrop(from image: UIImage, radius: Int) -> BackdropResult? {
        // Downscale to 160x160 (matching Android ArtworkBackdropCache.kt) for fast, low-power blur
        let targetSize = CGSize(width: 160, height: 160)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: targetSize, format: format)
        let smallImg = renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: targetSize))
        }

               guard let ciInput = CIImage(image: smallImg) else { return nil }
        let targetExtent = CGRect(origin: .zero, size: targetSize)

        // Срезаем 12% по краям, чтобы чёрная рамка обложки не заливала весь фон
        let insetExtent = targetExtent.insetBy(dx: 20, dy: 20)
        let croppedCenter = ciInput
            .cropped(to: insetExtent)
            .transformed(by: CGAffineTransform(
                translationX: -insetExtent.origin.x,
                y: -insetExtent.origin.y
            ))
            .transformed(by: CGAffineTransform(
                scaleX: targetExtent.width / insetExtent.width,
                y: targetExtent.height / insetExtent.height
            ))

        let colorControls = CIFilter.colorControls()
        colorControls.inputImage = croppedCenter.clampedToExtent()
        colorControls.saturation = 1.45
        colorControls.brightness = -0.04
        colorControls.contrast = 1.04

        guard let graded = colorControls.outputImage else { return nil }

        let outputImage: CIImage
        if radius > 0 {
            let blurFilter = CIFilter.gaussianBlur()
            blurFilter.inputImage = graded
            blurFilter.radius = Float(radius)
            guard let blurred = blurFilter.outputImage else { return nil }
            outputImage = blurred
        } else {
            outputImage = graded
        }

        guard let cgImage = ciContext.createCGImage(outputImage.cropped(to: targetExtent), from: targetExtent) else {
            return nil
        }

        let backdropUIImage = UIImage(cgImage: cgImage)
        let accent = extractBackdropMatchedAccentColor(from: backdropUIImage)
        return BackdropResult(image: backdropUIImage, accentColor: accent)
    }

    private func extractBackdropMatchedAccentColor(from backdropImage: UIImage) -> Color {
        guard let cg = backdropImage.cgImage else { return PulseTheme.accent }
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

        var sumR: Double = 0
        var sumG: Double = 0
        var sumB: Double = 0
        var totalWeight: Double = 0

        let step = 4
        for y in stride(from: 0, to: height, by: step) {
            for x in stride(from: 0, to: width, by: step) {
                let offset = y * bytesPerRow + x * bytesPerPixel
                let r = Double(pixels[offset]) / 255.0
                let g = Double(pixels[offset + 1]) / 255.0
                let b = Double(pixels[offset + 2]) / 255.0

                let maxC = max(r, max(g, b))
                let minC = min(r, min(g, b))
                let sat = maxC > 0 ? (maxC - minC) / maxC : 0
                let weight = 0.35 + sat * 1.65

                sumR += r * weight
                sumG += g * weight
                sumB += b * weight
                totalWeight += weight
            }
        }

        guard totalWeight > 0 else { return PulseTheme.accent }
        let uiColor = UIColor(
            red: sumR / totalWeight,
            green: sumG / totalWeight,
            blue: sumB / totalWeight,
            alpha: 1.0
        )

        var hue: CGFloat = 0
        var saturation: CGFloat = 0
        var brightness: CGFloat = 0
        var alpha: CGFloat = 0
        if uiColor.getHue(&hue, saturation: &saturation, brightness: &brightness, alpha: &alpha) {
            let isNeutral = saturation < 0.14
            let tunedSat: CGFloat = isNeutral ? 0.0 : min(0.82, max(0.28, saturation * 1.25))
            let tunedBri: CGFloat = isNeutral ? 0.85 : min(0.92, max(0.62, brightness * 1.45))
            return Color(UIColor(hue: hue, saturation: tunedSat, brightness: tunedBri, alpha: 1.0))
        }
        return Color(uiColor)
    }
}

