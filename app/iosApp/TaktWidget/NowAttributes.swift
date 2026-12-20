import ActivityKit
import Foundation

/// The Live Activity of the event going on now. Compiled into both the app (which starts it) and the widget
/// extension (which draws it). Nothing static: everything is in the state, so one activity follows the day.
@available(iOS 16.1, *)
struct NowAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        var title: String
        /// An SF Symbol name.
        var symbol: String
        var start: Date
        var end: Date
        /// 0xRRGGBB of the event's colour.
        var color: Int
        /// «Дальше: Обед в 13:00», or empty.
        var next: String
    }
}
