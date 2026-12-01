import Foundation

/// The open session's day boundary, written by the app for the widget, which links no shared code
/// and cannot work it out. Past it the session is one the app closes the next time it runs (iOS
/// rule 2), so the widget draws it closed rather than offering its check-out.
enum OpenSessionBoundary {

    private static let sessionKey = "boundary_session_id"
    private static let atKey = "boundary_at_ms"
    private static var defaults: UserDefaults? { UserDefaults(suiteName: RecordLocation.appGroup) }

    static func record(sessionId: Int64, atMs: Int64) {
        defaults?.set(sessionId, forKey: sessionKey)
        defaults?.set(atMs, forKey: atKey)
    }

    static func clear() {
        defaults?.removeObject(forKey: sessionKey)
        defaults?.removeObject(forKey: atKey)
    }

    /// When `sessionId`'s day ends, or nil when the app has recorded none for it.
    static func at(sessionId: Int64) -> Date? {
        guard let defaults, defaults.object(forKey: sessionKey) as? Int64 == sessionId,
              let ms = defaults.object(forKey: atKey) as? Int64
        else { return nil }
        return Date(timeIntervalSince1970: Double(ms) / 1000)
    }
}
