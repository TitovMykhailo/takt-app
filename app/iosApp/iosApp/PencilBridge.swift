import Foundation
import PencilKit
import Shared
import UIKit

/// A full-screen page for Apple Pencil (PencilKit). «Готово» gives a PNG of what was written; Kotlin keeps it in the
/// event's materials and turns the handwriting into text with Vision on the device.
final class PencilBridge: NSObject, IosPencilBridge {
    func isAvailable() -> Bool { UIDevice.current.userInterfaceIdiom == .pad }

    func open(title: String, onDone: @escaping (Data?) -> Void) {
        guard let root = UIApplication.shared.connectedScenes.compactMap({ ($0 as? UIWindowScene)?.keyWindow?.rootViewController }).first else {
            onDone(nil); return
        }
        var top = root
        while let p = top.presentedViewController { top = p }
        let page = PencilPage(title: title, onDone: onDone)
        let nav = UINavigationController(rootViewController: page)
        nav.modalPresentationStyle = .fullScreen
        top.present(nav, animated: true)
    }
}

private final class PencilPage: UIViewController, PKCanvasViewDelegate {
    private let canvas = PKCanvasView()
    private let picker = PKToolPicker()
    private let onDone: (Data?) -> Void
    private var answered = false

    init(title: String, onDone: @escaping (Data?) -> Void) {
        self.onDone = onDone
        super.init(nibName: nil, bundle: nil)
        self.title = title
    }
    required init?(coder: NSCoder) { fatalError() }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        canvas.frame = view.bounds
        canvas.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        canvas.backgroundColor = .systemBackground
        canvas.drawingPolicy = .anyInput
        canvas.alwaysBounceVertical = true
        canvas.contentSize = CGSize(width: view.bounds.width, height: view.bounds.height * 3)
        view.addSubview(canvas)
        navigationItem.leftBarButtonItem = UIBarButtonItem(barButtonSystemItem: .cancel, target: self, action: #selector(cancel))
        navigationItem.rightBarButtonItem = UIBarButtonItem(barButtonSystemItem: .done, target: self, action: #selector(done))
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        picker.setVisible(true, forFirstResponder: canvas)
        picker.addObserver(canvas)
        canvas.becomeFirstResponder()
    }

    @objc private func cancel() { finish(nil) }

    @objc private func done() {
        let drawing = canvas.drawing
        if drawing.bounds.isEmpty { finish(nil); return }
        let rect = drawing.bounds.insetBy(dx: -24, dy: -24)
        // Dark strokes on white whatever the appearance, so the text reads well for recognition.
        let light = UITraitCollection(userInterfaceStyle: .light)
        var image = UIImage()
        light.performAsCurrent { image = drawing.image(from: rect, scale: 2) }
        let renderer = UIGraphicsImageRenderer(size: image.size)
        let flat = renderer.image { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(origin: .zero, size: image.size))
            image.draw(at: .zero)
        }
        finish(flat.pngData())
    }

    private func finish(_ data: Data?) {
        guard !answered else { return }
        answered = true
        dismiss(animated: true) { self.onDone(data) }
    }
}
