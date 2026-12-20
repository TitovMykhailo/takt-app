import SwiftUI
import WidgetKit

/// «Последняя встреча»: its main point and the tasks still open, on the Home Screen; a tap opens the meeting.
/// Without a shared App Group (free Apple ID) or before the first meeting, it offers to record one.
struct LastMeetingEntry: TimelineEntry {
    let date: Date
    let glance: LastMeetingGlance?
}

struct LastMeetingProvider: TimelineProvider {
    func placeholder(in context: Context) -> LastMeetingEntry {
        LastMeetingEntry(date: Date(), glance: LastMeetingGlance(title: "Планёрка", date: "18 декабря", line: "Релиз в марте, дизайн оставляем как есть.", tasks: "2 задачи", eventId: ""))
    }
    func getSnapshot(in context: Context, completion: @escaping (LastMeetingEntry) -> Void) {
        completion(SharedGlance.load().map { LastMeetingEntry(date: Date(), glance: $0) } ?? placeholder(in: context))
    }
    func getTimeline(in context: Context, completion: @escaping (Timeline<LastMeetingEntry>) -> Void) {
        // The app asks for a new timeline whenever the meeting changes.
        completion(Timeline(entries: [LastMeetingEntry(date: Date(), glance: SharedGlance.load())], policy: .never))
    }
}

private let paper = Color(red: 0.98, green: 0.98, blue: 0.99)
private let ink = Color(red: 0.12, green: 0.16, blue: 0.23)
private let muted = Color(red: 0.39, green: 0.45, blue: 0.55)
private let cobalt = Color(red: 0.31, green: 0.33, blue: 0.87)
private let sky = Color(red: 0.62, green: 0.77, blue: 1.0)

struct LastMeetingView: View {
    @Environment(\.widgetFamily) private var family
    let entry: LastMeetingEntry

    var body: some View {
        if let g = entry.glance {
            content(g)
                .widgetURL(URL(string: "takt://open?target=meeting:\(g.eventId)"))
                .accessibilityElement(children: .combine)
        } else {
            VoiceWidgetView(entry: VoiceEntry(date: entry.date), kind: .meeting)
        }
    }

    private func content(_ g: LastMeetingGlance) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                ZStack {
                    Circle().fill(sky)
                    Image(systemName: "waveform").font(.system(size: 11, weight: .bold)).foregroundColor(ink)
                }
                .frame(width: 22, height: 22)
                Text(g.date).font(.system(size: 12, weight: .semibold)).foregroundColor(muted).lineLimit(1)
            }
            Text(g.title).font(.system(size: 16, weight: .bold, design: .rounded)).foregroundColor(ink)
                .lineLimit(family == .systemSmall ? 2 : 1)
            Text(g.line).font(.system(size: 13)).foregroundColor(ink.opacity(0.85))
                .lineLimit(family == .systemSmall ? 2 : 3)
            Spacer(minLength: 0)
            if !g.tasks.isEmpty {
                Text(g.tasks).font(.system(size: 12, weight: .bold)).foregroundColor(cobalt).lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .lastMeetingBackground(paper)
    }
}

private extension View {
    @ViewBuilder func lastMeetingBackground(_ color: Color) -> some View {
        if #available(iOSApplicationExtension 17.0, *) {
            containerBackground(color, for: .widget)
        } else {
            padding().background(color)
        }
    }
}

struct LastMeetingWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "TaktLastMeeting", provider: LastMeetingProvider()) { entry in
            LastMeetingView(entry: entry)
        }
        .configurationDisplayName("Последняя встреча")
        .description("Главное и открытые задачи последней встречи.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
