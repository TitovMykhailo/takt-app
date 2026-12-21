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
    @Guide(description: "create for new events, replan to change the whole day, recolor to change the colour of an existing event, none if the phrase holds nothing to plan", .anyOf(["create", "replan", "recolor", "none"]))
    var action: String

    @Guide(description: "New events in the order they are said; empty unless action is create")
    var events: [TaktEventAnswer]

    @Guide(description: "For recolor: the id of the existing event from the list; otherwise empty")
    var recolorId: String

    @Guide(description: "For recolor: the new colour; otherwise gray", .anyOf(["gray", "yellow", "lime", "sky", "pink", "orange", "aqua"]))
    var recolorColor: String

    @Guide(description: "For none: a short reply in the language of the phrase; otherwise empty")
    var question: String

    @Guide(description: "For replan: what changes; otherwise empty", .anyOf(["", "late", "break", "postpone_optional", "give_up_today", "ended_early", "free"]))
    var replanKind: String

    @Guide(description: "For replan: minutes of the delay, break or free time when said, otherwise 0", .range(0...600))
    var replanMinutes: Int

    @Guide(description: "For replan free: the part of the day, otherwise empty", .anyOf(["", "morning", "afternoon", "evening"]))
    var replanPart: String
}

@available(iOS 26.0, *)
@Generable
struct TaktEventAnswer {
    @Guide(description: "Short title in the language of the phrase, first letter capital, the person's own words, without date, time, duration, priority or colour words")
    var title: String

    @Guide(description: "Date as YYYY-MM-DD, taken from the list of dates in the instructions")
    var date: String

    @Guide(description: "Start as HH:MM in 24-hour time only when a clock time is said; empty for a part of the day or an hour that could be morning or evening")
    var start: String

    @Guide(description: "The part of the day when only it is said, otherwise empty", .anyOf(["", "morning", "afternoon", "evening", "night"]))
    var part: String

    @Guide(description: "Both possible starts as HH:MM when the hour could be morning or evening, otherwise empty")
    var choices: [String]

    @Guide(description: "Deadline day as YYYY-MM-DD for phrases like by Friday, otherwise empty")
    var deadline: String

    @Guide(description: "Deadline time as HH:MM for phrases like before 6 pm, otherwise empty")
    var deadlineTime: String

    @Guide(description: "True when it is said to be urgent or important")
    var important: Bool

    @Guide(description: "True when it is said to be done only if there is time")
    var optional: Bool

    @Guide(description: "True when it is said to come right after the previous event (then, after that)")
    var after: Bool

    @Guide(description: "Duration in minutes when the phrase names it, otherwise 0", .range(0...1440))
    var minutes: Int

    @Guide(description: "Colour only when the phrase asks for it, otherwise gray", .anyOf(["gray", "yellow", "lime", "sky", "pink", "orange", "aqua"]))
    var color: String
}

/// The same fields as plain Codable values, so JSONEncoder writes what Kotlin's `ModelAnswer` reads.
@available(iOS 26.0, *)
private struct PlainAnswer: Encodable {
    struct Event: Encodable {
        let title, date, start: String
        let minutes: Int
        let color, part: String
        let choices: [String]
        let deadline, deadlineTime: String
        let important, optional, after: Bool
    }
    let action: String
    let events: [Event]
    let recolorId, recolorColor, question: String
    let replanKind: String
    let replanMinutes: Int
    let replanPart: String

    init(_ a: TaktAnswer) {
        action = a.action
        events = a.events.map {
            Event(
                title: $0.title, date: $0.date, start: $0.start, minutes: $0.minutes, color: $0.color, part: $0.part,
                choices: $0.choices, deadline: $0.deadline, deadlineTime: $0.deadlineTime,
                important: $0.important, optional: $0.optional, after: $0.after
            )
        }
        recolorId = a.recolorId
        recolorColor = a.recolorColor
        question = a.question
        replanKind = a.replanKind
        replanMinutes = a.replanMinutes
        replanPart = a.replanPart
    }
}
#endif
