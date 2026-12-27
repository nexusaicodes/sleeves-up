import GRDB
import os
import Shared
import XCTest
@testable import SleevesUp

/// The shared runner as Swift meets it: what the screens observe of a round, and how a failure of this
/// app's own crosses Kotlin and back.
@MainActor
final class SyncRoundsTests: XCTestCase {

    // 2026-06-15 09:00 UTC.
    private let clock = TestClock(1_781_514_000_000)
    private var server: FakeSyncServer!
    private var phone: SyncDevice!

    override func setUp() async throws {
        server = FakeSyncServer(nowMs: clock.nowMs)
        phone = try SyncDevice(server, clock: clock)
        await phone.turnOn()
    }

    func testTheScreensSeeARoundRunAndEndWhoeverStartedIt() async throws {
        let rounds = phone.sync.rounds
        let before = rounds.ended
        var ranDuring = false
        server.intercept = { _ in
            await Task.yield()
            ranDuring = ranDuring || rounds.running
            return nil
        }

        phone.runner.requestRound()
        while rounds.ended == before { await Task.yield() }

        XCTAssertTrue(ranDuring)
        XCTAssertFalse(rounds.running)
        XCTAssertEqual(rounds.ended, before + 1)
    }

    func testADatabaseFailureEndsTheRoundAndIsRecordedAsItself() async throws {
        let kept = OSAllocatedUnfairLock(initialState: [Diagnostics.Failure]())
        Diagnostics.install { failure in kept.withLock { $0.append(failure) } }
        defer { Diagnostics.install(FailureStore.shared.keep) }
        try await phone.stores.database.write { db in try db.execute(sql: "DROP TABLE outbox") }

        let outcome = await phone.round()

        XCTAssertEqual(outcome, RoundOutcome.Failed.shared)
        let failure = try XCTUnwrap(kept.withLock { $0 }.first { $0.place == "SyncRunner.round" })
        XCTAssertEqual(failure.type, "DatabaseError")
        XCTAssertTrue(failure.code.hasPrefix("SQLite:"), failure.code)
    }

    /// A caller that goes away, as a view does, leaves its round to finish.
    func testACancelledCallerLeavesItsRoundToFinish() async throws {
        let runner = phone.runner
        let caller = Task { await runner.round() is RoundOutcome.Synced }
        caller.cancel()

        let synced = await caller.value
        XCTAssertTrue(synced)
    }
}
