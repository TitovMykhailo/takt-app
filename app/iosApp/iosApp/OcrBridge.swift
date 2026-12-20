import Foundation
import ImageIO
import Shared
import UIKit
import Vision

/// Vision text recognition for Russian (iOS 16+), on the device.
final class OcrBridge: NSObject, IosOcrBridge {
    func recognize(data: Data, onProgress: @escaping (KotlinDouble) -> Void, onDone: @escaping (String) -> Void, onError: @escaping (String) -> Void) {
        guard let image = UIImage(data: data), let cg = image.cgImage else {
            onError("Не получилось открыть снимок. Выбери другой или перепечатай текст вручную.")
            return
        }
        let request = VNRecognizeTextRequest { request, error in
            let lines = (request.results as? [VNRecognizedTextObservation])?.compactMap { $0.topCandidates(1).first?.string } ?? []
            DispatchQueue.main.async {
                if error != nil { onError("Не удалось распознать текст. Можно перепечатать его вручную.") }
                else { onDone(lines.joined(separator: "\n")) }
            }
        }
        // The app's language first; Russian, Ukrainian and English are all recognised (typed and handwritten text).
        let first = String(Locale.preferredLanguages.first?.prefix(2) ?? "ru")
        let all = ["ru-RU", "uk-UA", "en-US"]
        request.recognitionLanguages = all.sorted { a, _ in a.hasPrefix(first) }
        request.automaticallyDetectsLanguage = false
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = true
        request.progressHandler = { _, progress, _ in
            DispatchQueue.main.async { onProgress(KotlinDouble(double: progress)) }
        }
        let orientation = CGImagePropertyOrientation(image.imageOrientation)
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                try VNImageRequestHandler(cgImage: cg, orientation: orientation, options: [:]).perform([request])
            } catch {
                DispatchQueue.main.async { onError("Не удалось распознать текст. Можно перепечатать его вручную.") }
            }
        }
    }
}

extension CGImagePropertyOrientation {
    init(_ o: UIImage.Orientation) {
        switch o {
        case .up: self = .up
        case .upMirrored: self = .upMirrored
        case .down: self = .down
        case .downMirrored: self = .downMirrored
        case .left: self = .left
        case .leftMirrored: self = .leftMirrored
        case .right: self = .right
        case .rightMirrored: self = .rightMirrored
        @unknown default: self = .up
        }
    }
}
