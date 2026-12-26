import Shared
import XCTest
@testable import SleevesUp

/// The celebration's figures and its mark: the closed session's own day for its habit, open and
/// other habits' sessions left out, and the shared settle schedule.
@MainActor
final class CheckOutCelebrationTests: XCTestCase {

    // 2026-06-15 09:00 UTC.
    private let utcJun15At0900: Int64 = 1_781_514_000_000
    private let hour: Int64 = 3_600_000

    func testTheDaySummaryCountsCompletedSessionsOfThatHabitAndDay() throws {
        var nowMs = utcJun15At0900
        let now = { Clock.date(ms: nowMs) }
        let stores = try RecordStores.inMemory(now: now)
        let store = SessionStore(
            stores: stores, now: now, zone: { TimeZone(identifier: "UTC")! },
            habitId: try stores.database.read(Habits.all).first?.id
        )
        _ = try store.checkIn()
        nowMs += hour
        let first = try XCTUnwrap(try store.checkOut())
        nowMs += hour
        _ = try store.checkIn()
        nowMs += 2 * hour
        let second = try XCTUnwrap(try store.checkOut())
        nowMs += hour
        _ = try store.checkIn()

        let day = try store.daySummary(habitId: second.habitId, dateKey: second.dateKey)
        XCTAssertEqual(day.count, 2, "the open session counts for nothing")
        XCTAssertEqual(day.totalMs, (first.duration ?? 0) + (second.duration ?? 0))
        XCTAssertEqual(try store.daySummary(habitId: "another", dateKey: second.dateKey).count, 0)
    }

    /// The settle's schedule is the shared `BrandGridMotion`'s, tested in `:shared`; this pins that
    /// the mark reads it across the framework boundary.
    func testTheMarkReadsTheSharedSchedule() {
        let motion = BrandGridMotion.shared
        XCTAssertEqual(motion.FILLED_CELLS.count, 7)
        XCTAssertEqual(motion.SETTLED_MS, Float(6 * 70 + 260))
        XCTAssertEqual(motion.cellProgress(index: 6, elapsed: motion.SETTLED_MS), 1)
    }
}
