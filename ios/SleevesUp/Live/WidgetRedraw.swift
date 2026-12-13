import WidgetKit

/// Asks the home-screen widget and the Control Center control to read the record again. Neither
/// wakes on its own, so whatever changes what they read asks here.
enum WidgetRedraw {
    static func ask() {
        WidgetCenter.shared.reloadTimelines(ofKind: WidgetFace.kind)
        if #available(iOS 18.0, *) {
            ControlCenter.shared.reloadControls(ofKind: WidgetFace.controlKind)
        }
    }
}
