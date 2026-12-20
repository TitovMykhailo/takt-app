import Foundation
import Shared
#if canImport(FoundationModels)
import FoundationModels
#endif

/// Layer 2 of the phrase parser: Apple's on-device model (iOS 26, Apple Intelligence).
/// Kotlin asks it only when the rule-based parser is unsure, and checks every field of the answer.
/// Guided generation makes the model fill exactly the fields of `ModelAnswer` in Kotlin; this file
/// turns them into JSON with the same names.
final class ModelBridge: NSObject, IosModelBridge {
    func unavailableReason() -> String? {
        #if canImport(FoundationModels)
        if #available(iOS 26.0, *) {
            switch SystemLanguageModel.default.availability {
            case .available:
                return nil
            case .unavailable(.deviceNotEligible):
                return "Умный разбор работает на iPhone с Apple Intelligence (iPhone 15 Pro и новее)."
            case .unavailable(.appleIntelligenceNotEnabled):
                return "Включи Apple Intelligence в Настройках, чтобы разбирать сложные фразы."
            case .unavailable(.modelNotReady):
                return "Модель Apple ещё загружается. Пока фразы разбираются правилами."
            default:
                return "Модель Apple сейчас недоступна. Фразы разбираются правилами."
            }
        }
        #endif
        return "Умному разбору нужна iOS 26 с Apple Intelligence. Фразы разбираются правилами."
    }

    func respond(instructions: String, prompt: String, onDone: @escaping (String?, String?) -> Void) {
        #if canImport(FoundationModels)
        if #available(iOS 26.0, *) {
            Task {
                do {
                    let session = LanguageModelSession(instructions: instructions)
                    let response = try await session.respond(to: prompt, generating: TaktAnswer.self)
                    let data = try JSONEncoder().encode(PlainAnswer(response.content))
                    let json = String(data: data, encoding: .utf8)
                    await MainActor.run { onDone(json, nil) }
                } catch {
                    await MainActor.run { onDone(nil, String(describing: error)) }
                }
            }
            return
        }
        #endif
        onDone(nil, "unavailable")
    }
}

#if canImport(FoundationModels)
@available(iOS 26.0, *)
@Generable
struct TaktAnswer {
    @Guide(description: "create for new events, recolor to change the colour of an existing event, none if the phrase is not about the calendar", .anyOf(["create", "recolor", "none"]))
    var action: String

    @Guide(description: "New events in the order they are said; empty unless action is create")
    var events: [TaktEventAnswer]

    @Guide(description: "For recolor: the id of the existing event from the list; otherwise empty")
    var recolorId: String

    @Guide(description: "For recolor: the new colour; otherwise gray", .anyOf(["gray", "yellow", "lime", "sky", "pink", "orange", "aqua"]))
    var recolorColor: String

    @Guide(description: "For none: a short question in Russian; otherwise empty")
    var question: String
}

@available(iOS 26.0, *)
@Generable
struct TaktEventAnswer {
    @Guide(description: "Short title in Russian, first letter capital, without date, time, duration or colour words")
    var title: String

    @Guide(description: "Date as YYYY-MM-DD, taken from the list of dates in the instructions")
    var date: String

    @Guide(description: "Start as HH:MM in 24-hour time, or empty when no time is said")
    var start: String

    @Guide(description: "Duration in minutes when the phrase names it, otherwise 0", .range(0...1440))
    var minutes: Int

    @Guide(description: "Colour only when the phrase asks for it, otherwise gray", .anyOf(["gray", "yellow", "lime", "sky", "pink", "orange", "aqua"]))
    var color: String
}

/// The same fields as plain Codable values, so JSONEncoder writes what Kotlin's `ModelAnswer` reads.
@available(iOS 26.0, *)
private struct PlainAnswer: Encodable {
    struct Event: Encodable { let title, date, start: String; let minutes: Int; let color: String }
    let action: String
    let events: [Event]
    let recolorId, recolorColor, question: String

    init(_ a: TaktAnswer) {
        action = a.action
        events = a.events.map { Event(title: $0.title, date: $0.date, start: $0.start, minutes: $0.minutes, color: $0.color) }
        recolorId = a.recolorId
        recolorColor = a.recolorColor
        question = a.question
    }
}
#endif
