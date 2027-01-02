import GRDB
import Shared
import XCTest
@testable import SleevesUp

/// The record's writes on iOS: one open session, a check-out that closes once, and a forgotten
/// session closed at its own midnight in the zone it was checked in under (iOS rule 2). Instants are
/// epoch millis computed with java.time, the same reading the shared tests pin.
@MainActor
final class SessionStoreTests: XCTestCase {

    // 2026-06-15 09:00 and 2026-06-16 00:00 in UTC.
    private let utcJun15At0900: Int64 = 1_781_514_000_000
    private let utcJun16Midnight: Int64 = 1_781_568_000_000
    // 2026-06-15 23:00 and 2026-06-16 00:00 in Asia/Kolkata.
    private let kolkataJun15At2300: Int64 = 1_781_544_600_000
    private let kolkataJun16Midnight: Int64 = 1_781_548_200_000
    private let hour: Int64 = 3_600_000

    private var nowMs: Int64 = 0
    private var zone = TimeZone(identifier: "UTC")!

    private var stores: RecordStores!

    override func setUp() async throws {
        stores = try RecordStores.inMemory(now: { [unowned self] in Clock.date(ms: self.nowMs) })
    }

    private var seedId: String {
        get throws { try XCTUnwrap(try stores.database.read(Habits.all).first?.id) }
    }

    private func makeStore(shown: String? = nil) throws -> SessionStore {
        SessionStore(
            stores: stores,
            now: { [unowned self] in Clock.date(ms: self.nowMs) },
            zone: { [unowned self] in self.zone },
            habitId: try shown ?? seedId
        )
    }

    func testCheckInOpensOneSessionKeyedToTodayInTheZone() throws {
        nowMs = kolkataJun15At2300
        zone = TimeZone(identifier: "Asia/Kolkata")!
        let store = try makeStore()

        XCTAssertEqual(try store.checkIn(), .opened)
        XCTAssertEqual(store.openSession?.startedAt, kolkataJun15At2300)
        // 17:30 UTC, but the 15th in Kolkata, where it was checked in.
        XCTAssertEqual(store.openSession?.dateKey, "2026-06-15")
        XCTAssertEqual(store.openSession?.habitId, try seedId)
    }

    /// The id is the session's identity on every device: a UUIDv7 minted once, never rewritten.
    func testEachCheckInMintsItsOwnIdAndCheckOutKeepsIt() throws {
        nowMs = utcJun15At0900
        let store = try makeStore()

        XCTAssertEqual(try store.checkIn(), .opened)
        let first = try XCTUnwrap(store.openSession?.id)
        nowMs += hour
        XCTAssertNotNil(try store.checkOut())
        XCTAssertEqual(try store.checkIn(), .opened)
        let second = try XCTUnwrap(store.openSession?.id)

        let stored = try stores.database.read { try String.fetchAll($0, sql: "SELECT id FROM sessions ORDER BY id") }
        XCTAssertEqual(stored, [first, second], "ids sort by the instant they were minted")
        let v7 = /[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}/
        XCTAssertNotNil(try v7.wholeMatch(in: first), first)
    }

    /// Where a check-in and a check-out came from, and the device that made each.
    func testASessionRecordsWhereItBeganAndEnded() throws {
        nowMs = utcJun15At0900
        let store = try makeStore()
        XCTAssertEqual(try store.checkIn(from: .widget), .opened)
        nowMs += hour
        let closed = try XCTUnwrap(try store.checkOut(closedBy: .timerNotification))

        XCTAssertEqual(closed.startSource, StartSource.widget.key)
        XCTAssertEqual(closed.startDeviceId, stores.device.deviceId)
        XCTAssertEqual(closed.endReason, EndReason.checkedOut.key)
        XCTAssertEqual(closed.endSource, EndSource.timerNotification.key)
        XCTAssertEqual(closed.endDeviceId, stores.device.deviceId)
        XCTAssertEqual(try stores.database.read { try Sessions.byId($0, closed.id) }, closed)
        XCTAssertTrue(try store.hasUserCheckOut())
    }

    func testADayBoundaryIsNoUserCheckOut() throws {
        nowMs = utcJun15At0900
        let store = try makeStore()
        _ = try store.checkIn()
        nowMs = utcJun16Midnight + hour
        try store.refresh()
        XCTAssertFalse(try store.hasUserCheckOut())
    }

    /// The row is written once the write returns; a re-read failing after it (the widget holding
    /// the file past the busy timeout) is a read failure, never a failed save.
    func testACheckInWhoseReReadFailsStillReportsTheWrite() throws {
        nowMs = utcJun15At0900
        let store = try makeStore()
        try stores.database.write { try $0.execute(sql: "ALTER TABLE habits RENAME TO habits_hidden") }

        XCTAssertEqual(try store.checkIn(), .opened)
        XCTAssertTrue(store.readFailed)
        let id = try XCTUnwrap(try stores.database.read(Sessions.open)?.id)
        XCTAssertEqual(OpenSessionBoundary.at(sessionId: id), Clock.date(ms: utcJun16Midnight))

        XCTAssertNotNil(try store.checkOut())
        XCTAssertNil(OpenSessionBoundary.at(sessionId: id))
    }

    func testHasEverTrackedFollowsTheShownHabitsSessions() throws {
        nowMs = utcJun15At0900
        let store = try makeStore()
        XCTAssertFalse(store.hasEverTracked, "a fresh record has tracked nothing")

        _ = try store.checkIn()
        XCTAssertTrue(store.hasEverTracked, "an open session counts")

        try store.show(habitId: "another")
        XCTAssertFalse(store.hasEverTracked, "another habit's sessions do not")
    }

    func testASecondCheckInWritesNothing() throws {
        nowMs = utcJun15At0900
        let store = try makeStore()
        _ = try store.checkIn()

        nowMs += hour
        XCTAssertEqual(try store.checkIn(), .alreadyOpen)
        XCTAssertEqual(store.todaySessions.count, 1)
    }

    func testCheckOutClosesOnceWithExactDuration() throws {
        nowMs = utcJun15At0900
        let store = try makeStore()
        _ = try store.checkIn()

        nowMs += 45 * 60_000
        let closed = try store.checkOut()
        XCTAssertEqual(closed?.duration, 45 * 60_000)
        XCTAssertEqual(closed?.closedBy, .inApp)
        XCTAssertNil(store.openSession)
        XCTAssertNil(try store.checkOut())
    }

    func testAClockMovedBackClosesWithZeroDuration() throws {
        nowMs = utcJun15At0900
        let store = try makeStore()
        _ = try store.checkIn()

        nowMs -= hour
        XCTAssertEqual(try store.checkOut()?.duration, 0)
    }

    func testAForgottenSessionClosesAtItsMidnightNotWhenTheAppReturns() throws {
        nowMs = utcJun15At0900
        let store = try makeStore()
        _ = try store.checkIn()

        nowMs = utcJun16Midnight + 9 * hour
        try store.refresh()

        XCTAssertNil(store.openSession)
        let closed = try XCTUnwrap(try sessionsOnDay(at: utcJun15At0900, of: store).first)
        XCTAssertEqual(closed.stoppedAt, utcJun16Midnight)
        XCTAssertEqual(closed.duration, utcJun16Midnight - utcJun15At0900)
        XCTAssertEqual(closed.closedBy, .dayBoundary)
    }

    func testASessionBeforeItsMidnightStaysOpen() throws {
        nowMs = utcJun15At0900
        let store = try makeStore()
        _ = try store.checkIn()

        nowMs = utcJun16Midnight - 1
        try store.refresh()
        XCTAssertNotNil(store.openSession)
    }

    /// Checked in at 23:00 in Kolkata and reopened in Los Angeles: Kolkata's midnight, one hour later,
    /// not Los Angeles's, which would stamp many hours nobody worked.
    func testTheCloseReadsTheZoneOfTheCheckIn() throws {
        nowMs = kolkataJun15At2300
        zone = TimeZone(identifier: "Asia/Kolkata")!
        let store = try makeStore()
        _ = try store.checkIn()

        zone = TimeZone(identifier: "America/Los_Angeles")!
        nowMs = kolkataJun16Midnight + 2 * hour
        try store.refresh()

        zone = TimeZone(identifier: "Asia/Kolkata")!
        let closed = try XCTUnwrap(try sessionsOnDay(at: kolkataJun15At2300, of: store).first)
        XCTAssertEqual(closed.stoppedAt, kolkataJun16Midnight)
        XCTAssertEqual(closed.duration, hour)
    }

    /// The sessions of the day holding `instant`, read as the screen reads them: by moving the clock
    /// back to that day and refreshing. Nothing is open by then, so the refresh closes nothing.
    private func sessionsOnDay(at instant: Int64, of store: SessionStore) throws -> [SleevesUp.StoredSession] {
        nowMs = instant
        try store.refresh()
        return store.todaySessions
    }
}
