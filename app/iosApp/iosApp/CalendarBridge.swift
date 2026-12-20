import EventKit
import Foundation
import Shared
import UIKit

/// EventKit: every calendar account on the phone (iCloud, Google, Exchange) without any sign-in inside Takt.
final class CalendarBridge: NSObject, IosCalendarBridge {
    private let store = EKEventStore()

    func hasAccess() -> Bool {
        let status = EKEventStore.authorizationStatus(for: .event)
        if #available(iOS 17.0, *) { return status == .fullAccess }
        return status == .authorized
    }

    func requestAccess(done: @escaping (KotlinBoolean) -> Void) {
        let finish: (Bool, Error?) -> Void = { ok, _ in DispatchQueue.main.async { done(KotlinBoolean(bool: ok)) } }
        if #available(iOS 17.0, *) {
            store.requestFullAccessToEvents(completion: finish)
        } else {
            store.requestAccess(to: .event, completion: finish)
        }
    }

    func events(from: Double, to: Double) -> [IosCalEvent] {
        guard hasAccess() else { return [] }
        let predicate = store.predicateForEvents(
            withStart: Date(timeIntervalSince1970: from), end: Date(timeIntervalSince1970: to), calendars: nil
        )
        let own = UserDefaults.standard.string(forKey: CalendarBridge.taktKey)
        return store.events(matching: predicate).filter { $0.calendar?.calendarIdentifier != own }.map { e in
            IosCalEvent(
                title: e.title ?? "",
                start: e.startDate.timeIntervalSince1970,
                end: e.endDate.timeIntervalSince1970,
                allDay: e.isAllDay,
                calendar: e.calendar?.title ?? "",
                color: CalendarBridge.rgb(e.calendar?.cgColor)
            )
        }
    }

    /// 0xRRGGBB of a calendar colour.
    private static func rgb(_ color: CGColor?) -> Int64 {
        var r: CGFloat = 0.54, g: CGFloat = 0.58, b: CGFloat = 0.65, a: CGFloat = 1
        if let color { UIColor(cgColor: color).getRed(&r, green: &g, blue: &b, alpha: &a) }
        func byte(_ v: CGFloat) -> Int64 { Int64(max(0, min(255, (v * 255).rounded()))) }
        return (byte(r) << 16) | (byte(g) << 8) | byte(b)
    }

    func add(title: String, start: Double, end: Double, allDay: Bool, notes: String, done: @escaping (String?, String?) -> Void) {
        guard let calendar = store.defaultCalendarForNewEvents else {
            done(nil, "На iPhone нет календаря для новых событий.")
            return
        }
        let event = EKEvent(eventStore: store)
        event.title = title
        event.startDate = Date(timeIntervalSince1970: start)
        event.endDate = Date(timeIntervalSince1970: end)
        event.isAllDay = allDay
        event.notes = notes.isEmpty ? nil : notes
        event.calendar = calendar
        do {
            try store.save(event, span: .thisEvent)
            done(calendar.title, nil)
        } catch {
            done(nil, "Не получилось добавить в календарь.")
        }
    }

    // MARK: two-way sync with the «Такт» calendar

    private static let taktKey = "taktCalendarId"

    func taktCalendar(name: String) -> String? {
        guard hasAccess() else { return nil }
        if let id = UserDefaults.standard.string(forKey: CalendarBridge.taktKey), store.calendar(withIdentifier: id) != nil {
            return id
        }
        // Made again if it was removed: in the account new events go to, else iCloud, else «On My iPhone».
        let sources = store.sources
        let source = store.defaultCalendarForNewEvents?.source
            ?? sources.first { $0.sourceType == .calDAV && $0.title.lowercased().contains("icloud") }
            ?? sources.first { $0.sourceType == .local }
        guard let source else { return nil }
        let calendar = EKCalendar(for: .event, eventStore: store)
        calendar.title = name
        calendar.source = source
        calendar.cgColor = UIColor(red: 0.20, green: 0.55, blue: 0.96, alpha: 1).cgColor
        do {
            try store.saveCalendar(calendar, commit: true)
        } catch {
            return nil
        }
        UserDefaults.standard.set(calendar.calendarIdentifier, forKey: CalendarBridge.taktKey)
        return calendar.calendarIdentifier
    }

    private static func item(_ e: EKEvent) -> IosSysItem {
        IosSysItem(
            id: e.calendarItemIdentifier,
            title: e.title ?? "",
            start: e.startDate.timeIntervalSince1970,
            end: e.endDate.timeIntervalSince1970,
            allDay: e.isAllDay,
            notes: e.notes ?? ""
        )
    }

    func items(calendarId: String, from: Double, to: Double) -> [IosSysItem] {
        guard hasAccess(), let calendar = store.calendar(withIdentifier: calendarId) else { return [] }
        let predicate = store.predicateForEvents(
            withStart: Date(timeIntervalSince1970: from), end: Date(timeIntervalSince1970: to), calendars: [calendar]
        )
        // A repeating series shares one id across its days: such items stay in the phone calendar only.
        return store.events(matching: predicate).filter { !$0.hasRecurrenceRules }.map(CalendarBridge.item)
    }

    func item(id: String) -> IosSysItem? {
        guard hasAccess(), let e = store.calendarItem(withIdentifier: id) as? EKEvent else { return nil }
        return CalendarBridge.item(e)
    }

    func saveItem(calendarId: String, id: String, title: String, start: Double, end: Double, allDay: Bool, notes: String) -> String? {
        guard hasAccess(), let calendar = store.calendar(withIdentifier: calendarId) else { return nil }
        let event = (id.isEmpty ? nil : store.calendarItem(withIdentifier: id) as? EKEvent) ?? EKEvent(eventStore: store)
        event.title = title
        event.startDate = Date(timeIntervalSince1970: start)
        event.endDate = Date(timeIntervalSince1970: end)
        event.isAllDay = allDay
        event.notes = notes.isEmpty ? nil : notes
        if event.calendar == nil { event.calendar = calendar }
        do {
            try store.save(event, span: .thisEvent, commit: true)
            return event.calendarItemIdentifier
        } catch {
            return nil
        }
    }

    func removeItem(id: String) {
        guard hasAccess(), let e = store.calendarItem(withIdentifier: id) as? EKEvent else { return }
        try? store.remove(e, span: .thisEvent, commit: true)
    }
}
