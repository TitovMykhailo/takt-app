import ActivityKit
import Foundation
import Shared
import WidgetKit

/// One Live Activity at a time: started, updated and ended by Kotlin (AppModel.refreshLive) while the app runs.
/// The timers on the Lock Screen count by themselves after that. Needs iOS 16.2; earlier systems simply have none.
final class LiveBridge: NSObject, IosLiveBridge {
    func isAvailable() -> Bool {
        if #available(iOS 16.2, *) { return ActivityAuthorizationInfo().areActivitiesEnabled }
        return false
    }

    func show(title: String, symbol: String, start: Double, end: Double, color: Int64, next: String, recording: Bool) {
        guard #available(iOS 16.2, *) else { return }
        let state = NowAttributes.ContentState(
            title: title,
            symbol: symbol,
            start: Date(timeIntervalSince1970: start),
            end: Date(timeIntervalSince1970: end),
            color: Int(color),
            next: next,
            recording: recording
        )
        // A recording has no end of its own: it must not go stale while it runs.
        let content = ActivityContent(state: state, staleDate: recording ? nil : state.end)
        let running = Activity<NowAttributes>.activities
        if let first = running.first {
            Task {
                await first.update(content)
                for extra in running.dropFirst() { await extra.end(nil, dismissalPolicy: .immediate) }
            }
        } else {
            _ = try? Activity<NowAttributes>.request(attributes: NowAttributes(), content: content, pushType: nil)
        }
    }

    /// «Последняя встреча» on the Home Screen (only with the App Group of a paid build).
    func showLastMeeting(title: String, date: String, line: String, tasks: String, eventId: String) {
        guard SharedGlance.isOn else { return }
        let g = LastMeetingGlance(title: title, date: date, line: line, tasks: tasks, eventId: eventId)
        guard SharedGlance.load() != g else { return }
        SharedGlance.save(g)
        WidgetCenter.shared.reloadTimelines(ofKind: "TaktLastMeeting")
    }

    func clearLastMeeting() {
        guard SharedGlance.isOn, SharedGlance.load() != nil else { return }
        SharedGlance.save(nil)
        WidgetCenter.shared.reloadTimelines(ofKind: "TaktLastMeeting")
    }

    func end() {
        guard #available(iOS 16.2, *) else { return }
        let running = Activity<NowAttributes>.activities
        Task {
            for activity in running { await activity.end(nil, dismissalPolicy: .immediate) }
        }
    }
}
