import GRDB
import SwiftUI
import WidgetKit

/// The home-screen widget: a door to the gate, never a display of the record. It reads the record
/// read-only from the app group's container, and the app asks for a redraw whenever what it reads
/// changes, so it never wakes on its own beyond an open session's day boundary, where it turns to the
/// face the app's close will leave. A stale face costs nothing, since the app routes the tap from the
/// rows at the tap.
struct CheckInWidget: Widget {

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: WidgetFace.kind, provider: FaceProvider()) { entry in
            FaceView(face: entry.face)
                .containerBackground(Palette.paper, for: .widget)
                .widgetURL(LinkKey.signed(WidgetFace.tap))
                .environment(\.locale, AppLocale.current)
        }
        .configurationDisplayName(Text(verbatim: "Sleeves Up"))
        .description("Check in or check out from your home screen")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

struct FaceEntry: TimelineEntry {
    let date: Date
    let face: WidgetFace
}

struct FaceProvider: TimelineProvider {

    func placeholder(in context: Context) -> FaceEntry { FaceEntry(date: .now, face: .checkIn) }

    func getSnapshot(in context: Context, completion: @escaping (FaceEntry) -> Void) {
        completion(FaceEntry(date: .now, face: context.isPreview ? .checkIn : Self.read(now: .now).face))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<FaceEntry>) -> Void) {
        let read = Self.read(now: .now)
        var entries = [FaceEntry(date: .now, face: read.face)]
        if let boundary = read.boundary { entries.append(FaceEntry(date: boundary, face: read.afterBoundary)) }
        completion(Timeline(entries: entries, policy: .never))
    }

    /// The face now and, while an open session's day has yet to end, the boundary and the face from
    /// then on.
    struct FaceRead {
        let face: WidgetFace
        let boundary: Date?
        let afterBoundary: WidgetFace
    }

    /// The faces from the record, or "Check In" when it cannot be read (never opened, or mid-write):
    /// a tap still opens the app, which decides. A session past its day boundary is drawn closed.
    static func read(now: Date) -> FaceRead {
        let unread = FaceRead(face: .checkIn, boundary: nil, afterBoundary: .checkIn)
        guard let folder = recorded("CheckInWidget.folder", { try RecordLocation.folder() }) else { return unread }
        let path = folder.appendingPathComponent(RecordLocation.fileName).path
        guard FileManager.default.fileExists(atPath: path) else { return unread }
        var configuration = Configuration()
        configuration.readonly = true
        configuration.busyMode = .timeout(RecordLocation.busyTimeout)
        do {
            let queue = try DatabaseQueue(path: path, configuration: configuration)
            let (names, open) = try queue.read { db in
                let names = try String?.fetchAll(
                    db, sql: "SELECT name FROM habits WHERE status = 'active' ORDER BY created_at, id"
                )
                let open = try Row.fetchOne(db, sql: """
                    SELECT sessions.id AS id, habits.name AS name FROM sessions
                    JOIN habits ON habits.id = sessions.habit_id
                    WHERE sessions.ended_at IS NULL LIMIT 1
                    """)
                return (names, open)
            }
            let closed = WidgetFace.of(activeNames: names, openSession: nil)
            guard let open else { return FaceRead(face: closed, boundary: nil, afterBoundary: closed) }
            let boundary = OpenSessionBoundary.at(sessionId: open["id"])
            if let boundary, boundary <= now { return FaceRead(face: closed, boundary: nil, afterBoundary: closed) }
            let running = WidgetFace.of(activeNames: names, openSession: .some(open["name"] as String?))
            return FaceRead(face: running, boundary: boundary, afterBoundary: closed)
        } catch {
            Diagnostics.record("CheckInWidget.read", error)
            return unread
        }
    }
}

private struct FaceView: View {
    let face: WidgetFace

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            // The mark at rest is the ink at the widget's rest alpha, at full colour while a session is open.
            Image("Mark")
                .renderingMode(.template)
                .resizable()
                .frame(width: 32, height: 32)
                .foregroundStyle(Palette.ink.opacity(face.sessionOpen ? 1 : Palette.widgetRestAlpha))
                .accessibilityHidden(true)
            Spacer(minLength: 0)
            Text(face.text)
                .font(.headline)
                .foregroundStyle(Palette.ink)
                .lineLimit(2)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }
}
