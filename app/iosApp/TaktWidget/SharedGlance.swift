import Foundation

/// «Последняя встреча» for the Home Screen: the app writes it, the widget reads it, through an App Group.
/// An App Group needs a paid Apple Developer account, so it is on only with TAKT_ICLOUD = YES (like iCloud);
/// without it the widget is the «Записать встречу» button. The text comes ready from Kotlin, in the app's language.
struct LastMeetingGlance: Codable, Equatable {
    var title: String
    var date: String
    var line: String
    var tasks: String
    var eventId: String
}

enum SharedGlance {
    private static let key = "lastMeeting"

    private static var defaults: UserDefaults? {
        guard (Bundle.main.object(forInfoDictionaryKey: "TaktICloud") as? String) == "YES",
              let group = Bundle.main.object(forInfoDictionaryKey: "TaktAppGroup") as? String, !group.isEmpty else { return nil }
        return UserDefaults(suiteName: group)
    }

    static var isOn: Bool { defaults != nil }

    static func save(_ glance: LastMeetingGlance?) {
        guard let d = defaults else { return }
        if let glance, let data = try? JSONEncoder().encode(glance) { d.set(data, forKey: key) } else { d.removeObject(forKey: key) }
    }

    static func load() -> LastMeetingGlance? {
        guard let data = defaults?.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(LastMeetingGlance.self, from: data)
    }
}
