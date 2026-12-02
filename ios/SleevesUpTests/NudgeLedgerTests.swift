import GRDB
import Shared
import XCTest
@testable import SleevesUp

/// The reminder ledger's schema and reads: the move to the ladder's schema keeps what a once-a-day
/// plan left, answers are pruned after a day, rings read oldest first, and the plan's cut is kept with
/// the plan it belongs to.
final class NudgeLedgerTests: XCTestCase {

    func testV1MigratesToV2KeepingPlannedRows() throws {
        let queue = try DatabaseQueue()
        try NudgeLedger.migrator.migrate(queue, upTo: "v1")
        try queue.write { db in
            try db.execute(
                sql: "INSERT INTO planned (identifier, habit_uuid, fire_at, title_key, body_key) VALUES (?, ?, ?, ?, ?)",
                arguments: ["nudge-a-2026-06-15", "a", 1_000, "steady.t1", "steady.b1"]
            )
        }
        let ledger = try NudgeLedger.open(queue)
        XCTAssertEqual(try ledger.plannedIdentifiers(), ["nudge-a-2026-06-15"])
        XCTAssertNil(try ledger.planCutMs())
        try ledger.recordResponse(habitUuid: "a", at: 2_000, response: .snooze)
        XCTAssertEqual(try ledger.lastResponse(habitUuid: "a", response: .snooze, sinceMs: 0), 2_000)
    }

    func testSettlePrunesOldResponses() throws {
        let ledger = try NudgeLedger.openInMemory()
        try ledger.recordResponse(habitUuid: "a", at: 1_000, response: .snooze)
        try ledger.recordResponse(habitUuid: "a", at: 5_000, response: .skip)
        try ledger.settle(nowMs: 6_000, keepSince: 0, keepResponsesSince: 2_000)
        XCTAssertNil(try ledger.lastResponse(habitUuid: "a", response: .snooze, sinceMs: 0))
        XCTAssertEqual(try ledger.lastResponse(habitUuid: "a", response: .skip, sinceMs: 0), 5_000)
    }

    func testRingsAreReadOldestFirst() throws {
        let ledger = try NudgeLedger.openInMemory()
        try ledger.replacePlan([
            NudgeLedger.Planned(identifier: "r2", habitUuid: "a", fireAt: 2_000, titleKey: "t2", bodyKey: "b2"),
            NudgeLedger.Planned(identifier: "r1", habitUuid: "a", fireAt: 1_000, titleKey: "t1", bodyKey: "b1"),
            NudgeLedger.Planned(identifier: "r3", habitUuid: "b", fireAt: 1_500, titleKey: "t3", bodyKey: "b3"),
            NudgeLedger.Planned(identifier: "r4", habitUuid: "a", fireAt: 9_000, titleKey: "t4", bodyKey: "b4"),
        ], cutMs: nil)
        try ledger.settle(nowMs: 3_000, keepSince: 0, keepResponsesSince: 0)
        XCTAssertEqual(try ledger.rings(habitUuid: "a", sinceMs: 0), [
            NudgeLedger.Ring(at: 1_000, titleKey: "t1", bodyKey: "b1"),
            NudgeLedger.Ring(at: 2_000, titleKey: "t2", bodyKey: "b2"),
        ])
        XCTAssertEqual(try ledger.shownRings(sinceMs: 0).map(\.habitUuid), ["a", "b", "a"])
        XCTAssertEqual(try ledger.plannedIdentifiers(), ["r4"])
    }

    func testLastResponseReadsToday() throws {
        let ledger = try NudgeLedger.openInMemory()
        try ledger.recordResponse(habitUuid: "a", at: 1_000, response: .snooze)
        try ledger.recordResponse(habitUuid: "a", at: 3_000, response: .snooze)
        try ledger.recordResponse(habitUuid: "a", at: 4_000, response: .skip)
        try ledger.recordResponse(habitUuid: "b", at: 5_000, response: .snooze)
        XCTAssertEqual(try ledger.lastResponse(habitUuid: "a", response: .snooze, sinceMs: 2_000), 3_000)
        XCTAssertNil(try ledger.lastResponse(habitUuid: "a", response: .snooze, sinceMs: 3_500))
        XCTAssertEqual(try ledger.lastResponse(habitUuid: "a", response: .skip, sinceMs: 2_000), 4_000)
    }

    func testThePlanCutIsKeptAcrossReplacePlanAndClearedWhenNull() throws {
        let ledger = try NudgeLedger.openInMemory()
        XCTAssertNil(try ledger.planCutMs())
        try ledger.replacePlan([], cutMs: 7_000)
        XCTAssertEqual(try ledger.planCutMs(), 7_000)
        try ledger.replacePlan([], cutMs: 8_000)
        XCTAssertEqual(try ledger.planCutMs(), 8_000)
        try ledger.replacePlan([], cutMs: nil)
        XCTAssertNil(try ledger.planCutMs())
    }
}
