import AppIntents
import SwiftUI
import WidgetKit

/// Buttons for Control Center, the Lock Screen and the Action button (iOS 18).
@available(iOS 18.0, *)
struct MeetingControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "app.takt.control.meeting") {
            ControlWidgetButton(action: StartMeetingIntent()) {
                Label("Запись встречи", systemImage: "waveform")
            }
        }
        .displayName("Запись встречи")
        .description("Такт откроется и сразу начнёт запись.")
    }
}

@available(iOS 18.0, *)
struct VoiceControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "app.takt.control.voice") {
            ControlWidgetButton(action: SayTaskIntent()) {
                Label("Сказать дело", systemImage: "mic.fill")
            }
        }
        .displayName("Сказать дело")
        .description("Такт откроется и сразу будет слушать.")
    }
}
