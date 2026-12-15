import SwiftUI
import WidgetKit

/// The app's widget extension: the home-screen widget, the open session's Live Activity and, from
/// iOS 18, the Control Center control.
@main
struct SleevesUpWidgets: WidgetBundle {
    var body: some Widget {
        CheckInWidget()
        SessionLiveActivity()
        if #available(iOS 18.0, *) {
            CheckInControl()
        }
    }
}
