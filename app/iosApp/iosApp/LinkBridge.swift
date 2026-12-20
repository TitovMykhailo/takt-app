import Foundation
import UserNotifications
import Shared

/// Phrases from outside: Siri, Shortcuts and links like takt://add?text=Завтра%20в%209%20зарядка.
/// One phrase waits here until the Kotlin side listens (the app may still be starting).
final class LinkBridge: NSObject, IosLinkBridge {
    private var listener: ((String) -> Void)?
    private var pending: String?
    private var fileListener: ((String, Data) -> Void)?
    private var pendingFile: (String, Data)?

    func listenFiles(onFile_ onFile: @escaping (String, Data) -> Void) {
        fileListener = onFile
        if let f = pendingFile { pendingFile = nil; onFile(f.0, f.1) }
    }

    private var openListener: ((String) -> Void)?
    private var pendingOpen: String?

    func listenOpen(onTarget: @escaping (String) -> Void) {
        openListener = onTarget
        if let p = pendingOpen { pendingOpen = nil; onTarget(p) }
    }

    /// Opens what a notification was about; waits if the Kotlin side is not listening yet.
    func open(_ target: String) {
        guard !target.isEmpty else { return }
        DispatchQueue.main.async {
            if let l = self.openListener { l(target) } else { self.pendingOpen = target }
        }
    }

    func listen(onText: @escaping (String) -> Void) {
        listener = onText
        if let p = pending { pending = nil; onText(p) }
    }

    func deliver(_ text: String) {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty else { return }
        DispatchQueue.main.async {
            if let l = self.listener { l(t) } else { self.pending = t }
        }
    }

    func handle(_ url: URL) {
        // An .ics shared to Takt («Открыть в Такт») arrives as a file URL.
        if url.isFileURL {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            // Calendars are small; a sound file (a voice memo to turn into text) may be long.
            let ext = url.pathExtension.lowercased()
            let limit = ext == "ics" ? 5 * 1024 * 1024 : 300 * 1024 * 1024
            guard let data = try? Data(contentsOf: url), data.count <= limit else { return }
            let name = url.lastPathComponent
            DispatchQueue.main.async {
                if let l = self.fileListener { l(name, data) } else { self.pendingFile = (name, data) }
            }
            return
        }
        // The «Сказать дело» widget.
        if url.scheme == "takt", url.host == "voice" { open("voice"); return }
        if url.scheme == "takt", url.host == "open",
           let target = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name == "target" })?.value {
            open(target)
            return
        }
        guard url.scheme == "takt", url.host == "add",
              let text = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name == "text" })?.value
        else { return }
        deliver(text)
    }
}

/// Taps on Takt's notifications open the event, the day or the journal page; in the foreground they still show.
final class NotificationDelegate: NSObject, UNUserNotificationCenterDelegate {
    static let shared = NotificationDelegate()

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                withCompletionHandler completionHandler: @escaping () -> Void) {
        if let target = response.notification.request.content.userInfo["target"] as? String {
            Bridges.links.open(target)
        }
        completionHandler()
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .list, .sound])
    }
}
