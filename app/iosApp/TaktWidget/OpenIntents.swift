import AppIntents
import Foundation

/// Where an intent asks the app to go: compiled into the app and into the widget extension (controls need the
/// intent type there), but it runs in the app, which opens first. The app sets [handler] at launch.
enum TaktOpen {
    // Touched only on the main thread: by the app at launch and by intents, which run on the main actor.
    static var handler: ((String) -> Void)?
    static var pending: String?

    static func go(_ target: String) {
        if let h = handler { h(target) } else { pending = target }
    }
}

/// «Запись встречи»: Control Center, the Lock Screen, the Action button, Shortcuts and Siri.
/// Takt opens and starts recording at once; the recording then shows on the Lock Screen.
@available(iOS 16.0, *)
struct StartMeetingIntent: AppIntent {
    static var title: LocalizedStringResource = "Запись встречи"
    static var description = IntentDescription("Открывает Такт и сразу начинает запись встречи.")
    static var openAppWhenRun: Bool = true

    @MainActor
    func perform() async throws -> some IntentResult {
        TaktOpen.go("meeting:new")
        return .result()
    }
}

/// «Сказать дело»: Takt opens on the voice screen and listens.
@available(iOS 16.0, *)
struct SayTaskIntent: AppIntent {
    static var title: LocalizedStringResource = "Сказать дело"
    static var description = IntentDescription("Открывает Такт и сразу слушает.")
    static var openAppWhenRun: Bool = true

    @MainActor
    func perform() async throws -> some IntentResult {
        TaktOpen.go("voice")
        return .result()
    }
}
