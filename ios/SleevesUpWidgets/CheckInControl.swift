import AppIntents
import SwiftUI
import WidgetKit

/// The Control Center control (also the Lock Screen's and the Action button's): the home-screen
/// widget's door, by the widget's rules (iOS rule 5). It says what the widget says and never a figure,
/// and its tap is the widget's tap, routed in the app from the rows at the tap. The app never offers
/// it: it is there for whoever finds it in the controls gallery.
@available(iOS 18.0, *)
struct CheckInControl: ControlWidget {

    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: WidgetFace.controlKind, provider: FaceValue()) { face in
            ControlWidgetButton(action: OpenDoorIntent()) {
                // The Check-In button's doors: hinged left to check in, right to check out.
                Label(face.text, systemImage: face.sessionOpen ? "door.right.hand.open" : "door.left.hand.open")
            }
        }
        .displayName(LocalizedStringResource(stringLiteral: "Sleeves Up"))
    }
}

/// The control's face, read from the record as the widget reads it. The app asks for a reload
/// whenever what it reads changes (`WidgetRedraw`); a stale face costs nothing, since the tap is
/// routed from the rows.
@available(iOS 18.0, *)
struct FaceValue: ControlValueProvider {
    var previewValue: WidgetFace { .checkIn }

    func currentValue() async throws -> WidgetFace {
        FaceProvider.read(now: .now).face
    }
}
