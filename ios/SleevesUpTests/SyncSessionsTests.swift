import GRDB
import os
import Shared
import XCTest
@testable import SleevesUp

/// A check-in and a check-out through `SessionStore`, asking sync first. The lease's own cases are
/// `:shared`'s `LeasedSessionSyncTest`; these hold what this app writes and says of its answers, and that
/// the wait on the server ends here too.
@MainActor
final class SyncSessionsTests: XCTestCase {

    // 2026-06-15 09:00 UTC.
    private let clock = TestClock(1_781_514_000_000)
    private let hour: Int64 = 3_600_000
    private var server: FakeSyncServer!
    private var phone: SyncDevice!
    private var tablet: SyncDevice!

    override func setUp() async throws {
        server = FakeSyncServer(nowMs: clock.nowMs)
        phone = try SyncDevice(server, clock: clock)
        tablet = try SyncDevice(server, clock: clock)
    }

    private func checkIn(_ device: SyncDevice) async throws -> SessionStore.CheckInOutcome {
        try await device.sessions.checkIn(from: .inApp, asking: device.sync.sessions)
    }

    private func checkOut(_ device: SyncDevice) async throws -> SleevesUp.StoredSession? {
        try await device.sessions.checkOut(closedBy: .inApp, asking: device.sync.sessions)
    }

    func testWithSyncOffACheckInAsksNothing() async throws {
        let outcome = try await checkIn(phone)
        XCTAssertEqual(outcome, .opened)
        XCTAssertTrue(server.requests.isEmpty)
    }

    func testAnotherDevicesLiveLeaseRefusesTheCheckInAndWritesNothing() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        _ = try await checkIn(phone)
        let outcome = try await checkIn(tablet)
        XCTAssertEqual(outcome, .openElsewhere)
        XCTAssertTrue(try tablet.all().isEmpty)
        XCTAssertNotNil(tablet.center.pending[RefusalNotices.identifier])
    }

    func testARefusalIsSaidInTheServersWordsWhenTheyAreInTheAppsLanguage() {
        let notices = RefusalNotices(center: tablet.center)
        let body = { self.tablet.center.pending[RefusalNotices.identifier]?.content.body }
        notices.show(refusal: .openElsewhere, message: ServerMessage(text: "From the server", language: "en"))
        XCTAssertEqual(body(), "From the server")
        notices.show(refusal: .openElsewhere, message: ServerMessage(text: "Del servidor", language: "es"))
        XCTAssertEqual(body(), "You're checked in on another device. Check out there first.")
    }

    /// The wait is Kotlin's, over this app's own transport, whose request it cancels.
    func testASlowServerCostsACheckInTheWaitAndItsRequestIsCancelled() async throws {
        await phone.turnOn()
        var cancelled = false
        server.intercept = { _ in
            do { try await Task.sleep(for: .seconds(30)) } catch { cancelled = true }
            return SyncReply.Unanswered(why: .timeout)
        }
        let started = ContinuousClock.now
        let outcome = try await checkIn(phone)

        XCTAssertEqual(outcome, .opened)
        XCTAssertLessThan(ContinuousClock.now - started, .seconds(5))
        XCTAssertTrue(cancelled)
    }

    func testADatabaseFailureLetsTheWriteGoAheadAndIsRecordedAsItself() async throws {
        await phone.turnOn()
        let kept = OSAllocatedUnfairLock(initialState: [Diagnostics.Failure]())
        Diagnostics.install { failure in kept.withLock { $0.append(failure) } }
        defer { Diagnostics.install(FailureStore.shared.keep) }
        try await phone.stores.database.write { db in try db.execute(sql: "DROP TABLE sync_position") }

        let id = await phone.sync.sessions.beforeCheckIn(newId: "new")

        XCTAssertEqual(id, "new")
        let failure = try XCTUnwrap(kept.withLock { $0 }.first { $0.place == "LeasedSessionSync.beforeCheckIn" })
        XCTAssertEqual(failure.type, "DatabaseError")
    }

    func testAnotherDevicesSessionClosesThroughTheServerOrNotAtAll() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        _ = try await checkIn(phone)
        await phone.round()
        await tablet.round()
        clock.nowMs += hour

        server.goDown()
        let refused = try await checkOut(tablet)
        XCTAssertNil(refused)
        XCTAssertNotNil(tablet.sessions.openSession)
        XCTAssertNotNil(tablet.center.pending[RefusalNotices.identifier])

        server.comeBack()
        let closed = try await checkOut(tablet)
        XCTAssertEqual(closed?.stoppedAt, clock.nowMs)
        XCTAssertNil(tablet.center.pending[RefusalNotices.identifier])
        await phone.round()
        XCTAssertNil(phone.sessions.openSession)
        XCTAssertEqual(try phone.all().first?.endDeviceId, tablet.stores.device.deviceId)
    }

}
