import Shared
import XCTest
@testable import SleevesUp

/// The lease around a check-in and the route of a check-out, as Android's `SyncSessionsTest`, and
/// the gated writes in `SessionStore` that ask them.
@MainActor
final class SyncSessionsTests: XCTestCase {

    // 2026-06-15 09:00 UTC, and that day's midnight.
    private let nine: Int64 = 1_781_514_000_000
    private let midnight: Int64 = 1_781_568_000_000
    private var server: FakeSyncServer!

    override func setUp() async throws {
        server = FakeSyncServer()
        server.nowMs = nine
    }

    private func rig(on: Bool = true) throws -> (SyncDevice, SyncSessions) {
        let device = try SyncDevice("b", server: server, nowMs: nine)
        if on { try device.turnOn(key: RecordCipher.newKey()) }
        let sync = SyncSessions(
            api: server, store: device.store, runner: device.runner, sessions: device.sessions,
            now: { [unowned device] in Clock.date(ms: device.nowMs) }, zone: { [unowned device] in device.zone },
            serverWait: .milliseconds(500)
        )
        return (device, sync)
    }

    func testWithSyncOffACheckInAsksNothing() async throws {
        server.reachable = false
        let (_, sync) = try rig(on: false)
        let uuid = await sync.beforeCheckIn()
        XCTAssertNotNil(uuid)
        XCTAssertNil(server.lease)
    }

    func testACheckInTakesTheLeaseUntilItsSessionsMidnight() async throws {
        let (device, sync) = try rig()
        let asked = await sync.beforeCheckIn()
        let uuid = try XCTUnwrap(asked)
        XCTAssertEqual(server.lease, SessionLease(sessionUuid: uuid, holder: device.deviceId, expiresAt: midnight))
    }

    func testAnotherDevicesLiveLeaseRefusesTheCheckInAndWritesNothing() async throws {
        server.lease = SessionLease(sessionUuid: "s-a", holder: "a", expiresAt: nine + 1)
        let (device, sync) = try rig()

        let outcome = try await device.sessions.checkIn(asking: sync)
        XCTAssertEqual(outcome, .openElsewhere)
        XCTAssertTrue(try device.sessions.allSessions().isEmpty)
    }

    func testALeaseWhoseSessionIsClosedHereIsReplaced() async throws {
        let (device, sync) = try rig()
        let closed = SessionRow(
            id: nil, startedAt: nine - 10, stoppedAt: nine - 5, duration: 5, dateKey: "2026-06-15",
            closedBy: ClosedBy.inApp.storedValue, habitId: RecordDatabase.seedHabitId, uuid: "s-a"
        )
        try device.sessions.adoptSynced(closed, zone: device.zone)
        server.lease = SessionLease(sessionUuid: "s-a", holder: "a", expiresAt: nine + 1)

        let uuid = await sync.beforeCheckIn()
        XCTAssertNotNil(uuid)
    }

    func testAnUnreachableServerLetsTheCheckInThrough() async throws {
        let (device, sync) = try rig()
        server.reachable = false
        let outcome = try await device.sessions.checkIn(asking: sync)
        XCTAssertEqual(outcome, .opened)
    }

    func testACheckInThatDidNotOpenGivesItsLeaseBack() async throws {
        let (device, sync) = try rig()
        let open = try device.checkIn()
        let asked = await sync.beforeCheckIn()
        let uuid = try XCTUnwrap(asked)
        sync.afterCheckIn(uuid: uuid, opened: false)
        // The round after it claims the lease for the session open here, checked in with none.
        try await waitUntil { self.server.released == [uuid] && self.server.lease?.sessionUuid == open.uuid }
    }

    func testThisDevicesOwnSessionClosesHereOnlineOrNot() async throws {
        let (device, sync) = try rig()
        let open = try device.checkIn()
        server.reachable = false
        let permit = await sync.beforeCheckOut(open, closedBy: .inApp)
        XCTAssertEqual(permit, .now)
    }

    func testAnotherDevicesSessionClosesThroughTheServerOrNotAtAll() async throws {
        let (device, sync) = try rig()
        let open = try device.checkIn()
        let theirs = SyncSession(
            uuid: open.uuid, habitUuid: try device.habitUuid(), startedAt: open.startedAt, dateKey: open.dateKey,
            zone: "UTC", startedOn: "a", stoppedAt: nil, closedBy: nil, closedOn: nil
        )
        try device.store.saveSynced(SyncRecord(sessions: [theirs], habits: []), cursor: 0)

        let permit = await sync.beforeCheckOut(open, closedBy: .inApp)
        XCTAssertEqual(permit, .at(nine))
        XCTAssertEqual(server.batches.count, 1)

        server.reachable = false
        let closed = try await device.sessions.checkOut(closedBy: .inApp, asking: sync)
        XCTAssertNil(closed)
        XCTAssertNotNil(device.sessions.openSession, "a refused check-out writes nothing")
    }

    func testARevokedTokenSignsOutHereAndLetsAnotherDevicesSessionClose() async throws {
        let (device, sync) = try rig()
        let open = try device.checkIn()
        let theirs = SyncSession(
            uuid: open.uuid, habitUuid: try device.habitUuid(), startedAt: open.startedAt, dateKey: open.dateKey,
            zone: "UTC", startedOn: "a", stoppedAt: nil, closedBy: nil, closedOn: nil
        )
        try device.store.saveSynced(SyncRecord(sessions: [theirs], habits: []), cursor: 0)
        server.revoked = true

        let closed = try await device.sessions.checkOut(closedBy: .inApp, asking: sync)
        XCTAssertEqual(closed?.uuid, open.uuid)
        XCTAssertFalse(try device.store.isOn())
    }

    func testACloseThatReachedTheServerUnansweredIsNotRefused() async throws {
        let (device, sync) = try rig()
        let open = try device.checkIn()
        let theirs = SyncSession(
            uuid: open.uuid, habitUuid: try device.habitUuid(), startedAt: open.startedAt, dateKey: open.dateKey,
            zone: "UTC", startedOn: "a", stoppedAt: nil, closedBy: nil, closedOn: nil
        )
        try device.store.saveSynced(SyncRecord(sessions: [theirs], habits: []), cursor: 0)
        server.pushAnswersLost = true

        let permit = await sync.beforeCheckOut(open, closedBy: .inApp)
        XCTAssertEqual(permit, .at(nine))
    }

    func testAGrantedCheckInIsRememberedAsLeased() async throws {
        let (device, sync) = try rig()
        let uuid = await sync.beforeCheckIn()
        XCTAssertEqual(try device.store.leasedSession(), uuid)
    }

    /// Polls the main actor until `condition` holds, for work `afterCheckIn` starts in a task.
    private func waitUntil(_ condition: @escaping () -> Bool) async throws {
        for _ in 0..<100 where !condition() {
            try await Task.sleep(for: .milliseconds(10))
        }
        XCTAssertTrue(condition())
    }
}
