import Foundation
import PhotosUI
import QuickLook
import Shared
import UIKit
import UniformTypeIdentifiers

/// System pickers, the share sheet and Quick Look. kind: 0 photo (camera or library), 1 photos and videos,
/// 2 sticker image, 3 calendar (.ics), 4 audio, 5 backup (.json).
final class FilesBridge: NSObject, IosFilesBridge, PHPickerViewControllerDelegate, UIImagePickerControllerDelegate,
    UINavigationControllerDelegate, UIDocumentPickerDelegate, QLPreviewControllerDataSource {

    private var onPick: (([IosPickedFile]) -> Void)?
    private var previewURL: URL?

    func hasCamera() -> Bool { UIImagePickerController.isSourceTypeAvailable(.camera) }

    private var audioPick = false

    func pick(kind: Int32, multiple: Bool, onResult: @escaping ([IosPickedFile]) -> Void) {
        finish([])
        onPick = onResult
        switch kind {
        case 0:
            guard hasCamera() else { presentPhotoPicker(filter: .images, limit: 1); return }
            // One system choice between the camera and the library.
            let sheet = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
            sheet.addAction(UIAlertAction(title: String(localized: "Снять фото"), style: .default) { _ in self.presentCamera() })
            sheet.addAction(UIAlertAction(title: String(localized: "Выбрать из фото"), style: .default) { _ in self.presentPhotoPicker(filter: .images, limit: 1) })
            sheet.addAction(UIAlertAction(title: String(localized: "Отмена"), style: .cancel) { _ in self.finish([]) })
            present(sheet)
        case 1: presentPhotoPicker(filter: .any(of: [.images, .videos]), limit: multiple ? 20 : 1)
        case 2: presentPhotoPicker(filter: .images, limit: 1)
        case 5:
            // A Takt backup (.json) saved to Files.
            audioPick = false
            let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.json, .data], asCopy: true)
            picker.allowsMultipleSelection = false
            picker.delegate = self
            present(picker)
        case 4:
            // Voice memos, Telegram audio saved to Files, any recording.
            let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.audio, .mpeg4Audio, .mp3, .wav, .aiff, .movie], asCopy: true)
            picker.allowsMultipleSelection = false
            picker.delegate = self
            audioPick = true
            present(picker)
        default:
            audioPick = false
            let types = [UTType(filenameExtension: "ics"), UTType("public.calendar-event")].compactMap { $0 }
            let picker = UIDocumentPickerViewController(forOpeningContentTypes: types.isEmpty ? [.data] : types, asCopy: true)
            picker.allowsMultipleSelection = false
            picker.delegate = self
            present(picker)
        }
    }

    private func present(_ vc: UIViewController) {
        guard let top = topViewController() else { finish([]); return }
        if let pop = vc.popoverPresentationController {
            pop.sourceView = top.view
            pop.sourceRect = CGRect(x: top.view.bounds.midX, y: top.view.bounds.maxY - 80, width: 1, height: 1)
        }
        top.present(vc, animated: true)
    }

    private func finish(_ files: [IosPickedFile]) {
        let callback = onPick
        onPick = nil
        callback?(files)
    }

    // MARK: photos and videos

    private func presentPhotoPicker(filter: PHPickerFilter, limit: Int) {
        var config = PHPickerConfiguration()
        config.filter = filter
        config.selectionLimit = limit
        config.preferredAssetRepresentationMode = .compatible
        let picker = PHPickerViewController(configuration: config)
        picker.delegate = self
        present(picker)
    }

    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true)
        if results.isEmpty { finish([]); return }
        let group = DispatchGroup()
        var files = [Int: IosPickedFile]()
        let lock = NSLock()
        for (i, result) in results.enumerated() {
            let provider = result.itemProvider
            let type = [UTType.movie, UTType.image].first { provider.hasItemConformingToTypeIdentifier($0.identifier) }
            guard let type else { continue }
            group.enter()
            provider.loadFileRepresentation(forTypeIdentifier: type.identifier) { url, _ in
                defer { group.leave() }
                guard let url, let data = try? Data(contentsOf: url) else { return }
                let ut = UTType(filenameExtension: url.pathExtension) ?? type
                let file = IosPickedFile(name: url.lastPathComponent, mime: ut.preferredMIMEType ?? "", data: data)
                lock.lock(); files[i] = file; lock.unlock()
            }
        }
        group.notify(queue: .main) { self.finish(files.keys.sorted().compactMap { files[$0] }) }
    }

    private func presentCamera() {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.delegate = self
        present(picker)
    }

    func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
        picker.dismiss(animated: true)
        guard let image = info[.originalImage] as? UIImage, let data = image.jpegData(compressionQuality: 0.9) else { finish([]); return }
        finish([IosPickedFile(name: "note.jpg", mime: "image/jpeg", data: data)])
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        picker.dismiss(animated: true)
        finish([])
    }

    // MARK: .ics

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard let url = urls.first, let data = try? Data(contentsOf: url) else { finish([]); return }
        let mime = audioPick ? (UTType(filenameExtension: url.pathExtension)?.preferredMIMEType ?? "audio/mp4") : "text/calendar"
        finish([IosPickedFile(name: url.lastPathComponent, mime: mime, data: data)])
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) { finish([]) }

    // MARK: save and open

    private func tempFile(_ name: String, _ data: Data) -> URL? {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let safe = name.replacingOccurrences(of: "/", with: "_")
        let url = dir.appendingPathComponent(safe)
        return (try? data.write(to: url)) != nil ? url : nil
    }

    /// The share sheet: «Сохранить в Файлы», AirDrop or another calendar app.
    func save(name: String, mime: String, data: Data, onResult: @escaping (KotlinBoolean) -> Void) {
        guard let url = tempFile(name, data) else { onResult(KotlinBoolean(bool: false)); return }
        let share = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        share.completionWithItemsHandler = { _, completed, _, _ in onResult(KotlinBoolean(bool: completed)) }
        present(share)
    }

    /// An invitation: the message and the .ics together, for Messages, Telegram, WhatsApp, Mail.
    func share(text: String, name: String, data: Data, onResult: @escaping (KotlinBoolean) -> Void) {
        var items: [Any] = [text]
        if let url = tempFile(name, data) { items.append(url) }
        let share = UIActivityViewController(activityItems: items, applicationActivities: nil)
        share.completionWithItemsHandler = { _, completed, _, _ in onResult(KotlinBoolean(bool: completed)) }
        present(share)
    }

    /// Quick Look shows photos and plays videos with the standard controls.
    func open(name: String, mime: String, data: Data) {
        guard let url = tempFile(name, data) else { return }
        previewURL = url
        let ql = QLPreviewController()
        ql.dataSource = self
        present(ql)
    }

    func numberOfPreviewItems(in controller: QLPreviewController) -> Int { previewURL == nil ? 0 : 1 }
    func previewController(_ controller: QLPreviewController, previewItemAt index: Int) -> QLPreviewItem { previewURL! as NSURL }
}
