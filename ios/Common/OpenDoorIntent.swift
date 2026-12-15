import AppIntents

/// What the Control Center control runs: it opens the app and hands it the home-screen widget's tap,
/// so the app routes it from the rows at the tap by the shared `TapRouting.forWidget` (the open
/// session's check-out, recorded as `ClosedBy.widget`; the gate for the one habit; or the picker).
/// A door to the gate, never a writer: it decides and records nothing itself.
///
/// Compiled into the app and the extension, as an intent that opens its app must be: the extension
/// names it, and the system runs `perform` in the app. Not discoverable, so neither Shortcuts nor
/// Spotlight offers it; the app never offers the control either.
struct OpenDoorIntent: AppIntent {
    static let title: LocalizedStringResource = "Check In"
    static let isDiscoverable = false
    static let openAppWhenRun = true

    @MainActor
    func perform() async throws -> some IntentResult {
        DoorTaps.tapped()
        return .result()
    }
}

/// Carries a control's tap to the app's tap routing, which the app delegate connects at launch. A
/// tap that arrives first, on a cold launch, waits here until it does.
@MainActor
enum DoorTaps {
    private static var pending = false

    static var receive: (() -> Void)? {
        didSet {
            guard pending, let receive else { return }
            pending = false
            receive()
        }
    }

    static func tapped() {
        if let receive { receive() } else { pending = true }
    }
}
