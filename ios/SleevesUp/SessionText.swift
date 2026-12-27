import Foundation
import Shared

/// How sessions' times are written, on Check-In and History, with Android's unit letters per
/// language ("2h 5m", "2 س 5 د") and Latin digits. The figures are the shared `DurationParts`, so
/// both apps print the same ones.
enum SessionText {

    static func live(_ ms: Int64) -> String { fill(DurationParts.companion.live(ms: ms)) }

    static func short(_ ms: Int64) -> String { fill(DurationParts.companion.short(ms: ms)) }

    private static func fill(_ parts: DurationParts) -> String {
        let first = parts.first, second = parts.second
        return parts.hoursAndMinutes ? String(app: "\(first)h \(second)m") : String(app: "\(first)m \(second)s")
    }

    static func range(_ session: StoredSession) -> String {
        let start = AppLocale.clock(Clock.date(ms: session.startedAt))
        let end = session.stoppedAt.map { AppLocale.clock(Clock.date(ms: $0)) } ?? String(app: "ongoing")
        return String(app: "\(start) – \(end)")
    }
}
