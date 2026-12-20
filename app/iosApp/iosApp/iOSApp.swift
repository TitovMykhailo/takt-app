import SwiftUI
import UserNotifications
import Shared

/// Entry point: one Compose view controller with the Swift bridges for Speech, Vision, the pickers and the on-device model.
@main
struct iOSApp: App {
    init() {
        // Set before launch finishes, so a tap on a notification that started the app is not lost.
        UNUserNotificationCenter.current().delegate = NotificationDelegate.shared
        // Control Center buttons and Shortcuts («Запись встречи», «Сказать дело») land here.
        TaktOpen.handler = { Bridges.links.open($0) }
        if let p = TaktOpen.pending { TaktOpen.pending = nil; Bridges.links.open(p) }
    }

    var body: some Scene {
        WindowGroup {
            ComposeView().ignoresSafeArea()
                .onOpenURL { Bridges.links.handle($0) }
        }
    }
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        IosKt.MainViewController(
            speech: Bridges.speech,
            ocr: Bridges.ocr,
            files: Bridges.files,
            model: Bridges.model,
            security: Bridges.security,
            calendar: Bridges.calendar,
            links: Bridges.links,
            live: Bridges.live,
            store: Bridges.store,
            meeting: Bridges.meeting,
            pencil: Bridges.pencil,
            phoneAi: Bridges.phoneAi,
            cloud: Bridges.cloud,
            demo: ProcessInfo.processInfo.arguments.contains("--demo")
        )
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

enum Bridges {
    static let speech = SpeechBridge()
    static let live = LiveBridge()
    static let store = StoreBridge()
    static let ocr = OcrBridge()
    static let files = FilesBridge()
    static let model = ModelBridge()
    static let security = SecurityBridge()
    static let calendar = CalendarBridge()
    static let links = LinkBridge()
    static let meeting = MeetingBridge()
    static let pencil = PencilBridge()
    static let phoneAi = LlamaBridge()
    static let cloud = CloudBridge()
}

/// The view controller to present system UI from.
func topViewController() -> UIViewController? {
    let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
    var vc = scene?.windows.first(where: { $0.isKeyWindow })?.rootViewController ?? scene?.windows.first?.rootViewController
    while let presented = vc?.presentedViewController { vc = presented }
    return vc
}
