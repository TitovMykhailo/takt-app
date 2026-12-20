import AppIntents
import Foundation
import Shared

/// «Добавить в Такт»: Siri, Shortcuts and any app that can run a shortcut (the ChatGPT app's «Спросить ChatGPT»,
/// the share sheet) send a phrase; Takt opens with the review, nothing is added without the person.
@available(iOS 16.0, *)
struct AddToTaktIntent: AppIntent {
    static var title: LocalizedStringResource = "Добавить в Такт"
    static var description = IntentDescription("Разбирает фразу о делах и открывает проверку в Такте.")
    static var openAppWhenRun: Bool = true

    @Parameter(title: "Фраза", requestValueDialog: "Что добавить?")
    var text: String

    @MainActor
    func perform() async throws -> some IntentResult {
        Bridges.links.deliver(text)
        return .result()
    }
}

/// «План дня в Такте»: today and tomorrow as text, to read aloud or to pass to an AI assistant.
@available(iOS 16.0, *)
struct TaktPlanIntent: AppIntent {
    static var title: LocalizedStringResource = "План дня в Такте"
    static var description = IntentDescription("Дела на сегодня и завтра текстом — например, чтобы передать их ChatGPT.")

    func perform() async throws -> some IntentResult & ReturnsValue<String> & ProvidesDialog {
        let text = Connect_iosKt.planText()
        return .result(value: text, dialog: "\(text)")
    }
}

@available(iOS 16.0, *)
struct TaktShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: AddToTaktIntent(), phrases: ["Добавь в \(.applicationName)", "Запиши в \(.applicationName)"])
        AppShortcut(intent: TaktPlanIntent(), phrases: ["Что у меня в \(.applicationName)", "План дня в \(.applicationName)"])
        AppShortcut(intent: StartMeetingIntent(), phrases: ["Запиши встречу в \(.applicationName)", "Запись встречи в \(.applicationName)"])
    }
}
