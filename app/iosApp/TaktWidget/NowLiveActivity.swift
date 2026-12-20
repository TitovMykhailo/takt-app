import ActivityKit
import SwiftUI
import WidgetKit

/// The event going on now: on the Lock Screen as a tile in its own colour with a progress line and the time left,
/// in the Dynamic Island as its symbol and a countdown. Tapping opens Takt on that day.
@available(iOS 16.1, *)
struct NowLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: NowAttributes.self) { context in
            NowLockView(state: context.state)
                .activityBackgroundTint(NowStyle.fill(context.state.color))
                .activitySystemActionForegroundColor(NowStyle.ink)
                .widgetURL(URL(string: context.state.recording ? "takt://open?target=meeting:current" : "takt://open?target=day:today"))
        } dynamicIsland: { context in
            let s = context.state
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    NowBadge(state: s, size: 40)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text(timerInterval: s.start...s.end, countsDown: !s.recording)
                        .monospacedDigit()
                        .font(.title3.weight(.semibold))
                        .multilineTextAlignment(.trailing)
                        .frame(maxWidth: 80)
                }
                DynamicIslandExpandedRegion(.center) {
                    Text(s.title).font(.headline).lineLimit(1)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 6) {
                        if !s.recording {
                            ProgressView(timerInterval: s.start...s.end, countsDown: false) { EmptyView() } currentValueLabel: { EmptyView() }
                                .tint(NowStyle.fill(s.color))
                        }
                        if !s.next.isEmpty {
                            Text(s.next).font(.caption).foregroundColor(.secondary).lineLimit(1)
                        }
                    }
                }
            } compactLeading: {
                Image(systemName: s.symbol).foregroundColor(NowStyle.fill(s.color))
            } compactTrailing: {
                Text(timerInterval: s.start...s.end, countsDown: !s.recording)
                    .monospacedDigit()
                    .frame(maxWidth: 44)
                    .foregroundColor(NowStyle.fill(s.color))
            } minimal: {
                Image(systemName: s.symbol).foregroundColor(NowStyle.fill(s.color))
            }
            .widgetURL(URL(string: context.state.recording ? "takt://open?target=meeting:current" : "takt://open?target=day:today"))
        }
    }
}

enum NowStyle {
    static let ink = Color(red: 0.12, green: 0.16, blue: 0.23)

    static func fill(_ rgb: Int) -> Color {
        Color(
            red: Double((rgb >> 16) & 0xFF) / 255,
            green: Double((rgb >> 8) & 0xFF) / 255,
            blue: Double(rgb & 0xFF) / 255
        )
    }

    static func time(_ d: Date) -> String {
        let f = DateFormatter()
        f.dateStyle = .none
        f.timeStyle = .short
        return f.string(from: d)
    }
}

@available(iOS 16.1, *)
struct NowBadge: View {
    let state: NowAttributes.ContentState
    let size: CGFloat

    var body: some View {
        ZStack {
            Circle().fill(Color.white.opacity(0.9))
            Image(systemName: state.symbol)
                .font(.system(size: size * 0.45, weight: .semibold))
                .foregroundColor(NowStyle.ink)
        }
        .frame(width: size, height: size)
    }
}

@available(iOS 16.1, *)
struct NowLockView: View {
    let state: NowAttributes.ContentState

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                NowBadge(state: state, size: 44)
                VStack(alignment: .leading, spacing: 2) {
                    Text(state.title).font(.headline).lineLimit(1)
                    if state.recording {
                        Text(state.next).font(.subheadline).opacity(0.75)
                    } else {
                        Text("\(NowStyle.time(state.start))–\(NowStyle.time(state.end))")
                            .font(.subheadline).opacity(0.75)
                    }
                }
                Spacer(minLength: 8)
                Text(timerInterval: state.start...state.end, countsDown: !state.recording)
                    .monospacedDigit()
                    .font(.title2.weight(.semibold))
                    .multilineTextAlignment(.trailing)
                    .frame(maxWidth: 96, alignment: .trailing)
            }
            if !state.recording {
                ProgressView(timerInterval: state.start...state.end, countsDown: false) { EmptyView() } currentValueLabel: { EmptyView() }
                    .tint(NowStyle.ink)
            }
            if !state.recording && !state.next.isEmpty {
                Text(state.next).font(.caption).opacity(0.75).lineLimit(1)
            }
        }
        .foregroundColor(NowStyle.ink)
        .padding(16)
        .accessibilityElement(children: .combine)
    }
}
