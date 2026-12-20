import SwiftUI
import WidgetKit

/// «Сказать дело»: one tap from the Home Screen or the Lock Screen opens Takt straight on the voice screen
/// (takt://voice). The widget shows no calendar data, so it needs no App Group and works with a free Apple ID.
struct VoiceEntry: TimelineEntry {
    let date: Date
}

struct VoiceProvider: TimelineProvider {
    func placeholder(in context: Context) -> VoiceEntry { VoiceEntry(date: Date()) }
    func getSnapshot(in context: Context, completion: @escaping (VoiceEntry) -> Void) { completion(VoiceEntry(date: Date())) }
    func getTimeline(in context: Context, completion: @escaping (Timeline<VoiceEntry>) -> Void) {
        completion(Timeline(entries: [VoiceEntry(date: Date())], policy: .never))
    }
}

private let cobaltTop = Color(red: 0.36, green: 0.38, blue: 0.94)
private let cobaltBottom = Color(red: 0.20, green: 0.22, blue: 0.72)
private let lime = Color(red: 0.72, green: 0.93, blue: 0.42)
private let ink = Color(red: 0.12, green: 0.16, blue: 0.23)

struct VoiceWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: VoiceEntry

    var body: some View {
        content
            .widgetURL(URL(string: "takt://voice"))
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("Сказать дело в Такте")
    }

    @ViewBuilder private var content: some View {
        switch family {
        case .accessoryCircular:
            ZStack {
                AccessoryBackground()
                Image(systemName: "mic.fill").font(.system(size: 22, weight: .semibold))
            }
        case .accessoryRectangular:
            HStack(spacing: 8) {
                Image(systemName: "mic.fill").font(.system(size: 20, weight: .semibold))
                VStack(alignment: .leading, spacing: 0) {
                    Text("Такт").font(.headline)
                    Text("Сказать дело").font(.caption)
                }
                Spacer(minLength: 0)
            }
            .widgetBackground(Color.clear)
        case .accessoryInline:
            Label("Сказать дело", systemImage: "mic.fill")
        default:
            VStack(alignment: .leading, spacing: 0) {
                ZStack {
                    Circle().fill(lime)
                    Image(systemName: "mic.fill").font(.system(size: 26, weight: .bold)).foregroundColor(ink)
                }
                .frame(width: 56, height: 56)
                Spacer(minLength: 8)
                Text("Сказать\nдело").font(.system(size: 22, weight: .heavy, design: .rounded)).foregroundColor(.white)
                    .lineSpacing(-2).minimumScaleFactor(0.8)
                Text("Такт найдёт время").font(.system(size: 13, weight: .semibold)).foregroundColor(.white.opacity(0.8))
                    .lineLimit(1).minimumScaleFactor(0.8)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            .widgetBackground(LinearGradient(colors: [cobaltTop, cobaltBottom], startPoint: .top, endPoint: .bottom))
        }
    }
}

/// The round tinted plate of Lock Screen widgets (iOS 16 has AccessoryWidgetBackground).
private struct AccessoryBackground: View {
    var body: some View { AccessoryWidgetBackground() }
}

private extension View {
    /// iOS 17 wants the background as a container background; iOS 16 draws it behind the content.
    @ViewBuilder func widgetBackground<S: ShapeStyle>(_ style: S) -> some View {
        if #available(iOSApplicationExtension 17.0, *) {
            containerBackground(style, for: .widget)
        } else {
            padding().background(Rectangle().fill(style))
        }
    }
}

struct VoiceWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "TaktVoice", provider: VoiceProvider()) { entry in
            VoiceWidgetView(entry: entry)
        }
        .configurationDisplayName("Сказать дело")
        .description("Одно касание — и Такт слушает.")
        .supportedFamilies([.systemSmall, .accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}

@main
struct TaktWidgets: WidgetBundle {
    var body: some Widget {
        VoiceWidget()
        NowLiveActivity()
    }
}
