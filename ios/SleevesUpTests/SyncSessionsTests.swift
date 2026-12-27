import Shared
import XCTest
@testable import SleevesUp

/// What sync says before a check-in and a check-out: the lease on another device's open session, and the
/// close that reaches the server first or not at all.
@MainActor
final class SyncSessionsTests: XCTestCase {

    // 2026-06-15 09:00 UTC, and that day's midnight.
    private let clock = TestClock(1_781_514_000_000)
    private let midnight: Int64 = 1_781_568_000_000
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

    func testACheckInTakesTheLeaseUntilItsSessionsMidnight() async throws {
        await phone.turnOn()
        let outcome = try await checkIn(phone)
        XCTAssertEqual(outcome, .opened)
        XCTAssertEqual(server.lease?.sessionId, phone.sessions.openSession?.id)
        XCTAssertEqual(server.lease.flatMap { SyncInstants.shared.parse(text: $0.expiresAt)?.int64Value }, midnight)
    }

    func testAnotherDevicesLiveLeaseRefusesTheCheckInAndWritesNothing() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        _ = try await checkIn(phone)
        let outcome = try await checkIn(tablet)
        XCTAssertEqual(outcome, .openElsewhere)
        XCTAssertTrue(try tablet.all().isEmpty)
        XCTAssertNotNil(tablet.center.pending[SyncRefusals.identifier])
    }

    func testALeaseWhoseSessionIsClosedHereIsTakenOver() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        _ = try await checkIn(phone)
        await phone.round()
        await tablet.round()
        let id = try XCTUnwrap(tablet.sessions.openSession?.id)
        clock.nowMs += hour
        let closed = try await checkOut(tablet)
        XCTAssertEqual(closed?.id, id)
        XCTAssertEqual(server.lease?.sessionId, id, "the phone still holds it")

        let outcome = try await checkIn(tablet)
        XCTAssertEqual(outcome, .opened)
        XCTAssertEqual(server.lease?.sessionId, tablet.sessions.openSession?.id)
    }

    func testAnUnreachableOrSlowServerLetsTheCheckInThrough() async throws {
        await phone.turnOn()
        server.goDown()
        var outcome = try await checkIn(phone)
        XCTAssertEqual(outcome, .opened)
        _ = try await checkOut(phone)

        server.intercept = { _ in
            try? await Task.sleep(for: .seconds(30))
            return .noAnswer(.timeout)
        }
        outcome = try await checkIn(phone)
        XCTAssertEqual(outcome, .opened)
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
        XCTAssertNotNil(tablet.center.pending[SyncRefusals.identifier])

        server.comeBack()
        let closed = try await checkOut(tablet)
        XCTAssertEqual(closed?.stoppedAt, clock.nowMs)
        XCTAssertNil(tablet.center.pending[SyncRefusals.identifier])
        await phone.round()
        XCTAssertNil(phone.sessions.openSession)
        XCTAssertEqual(try phone.all().first?.endDeviceId, tablet.stores.device.deviceId)
    }

    /// The push stored the close but its answer was lost: the second try, under the same entry id, says so.
    func testACloseThatReachedTheServerUnansweredIsNotRefused() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        _ = try await checkIn(phone)
        await phone.round()
        await tablet.round()
        clock.nowMs += hour
        var lost = false
        let server = server!
        server.intercept = { request in
            guard request.method == "POST", request.url.contains("/log"), !lost else { return nil }
            lost = true
            server.intercept = { _ in nil }
            _ = await FakeSyncServer.Transport(server: server).exchange(request)
            return .noAnswer(.timeout)
        }
        let closed = try await checkOut(tablet)
        XCTAssertNotNil(closed)
    }

    func testARevokedTokenSignsOutHereAndLetsTheSessionClose() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        _ = try await checkIn(phone)
        await phone.round()
        await tablet.round()
        server.revokeTokens()
        let closed = try await checkOut(tablet)
        XCTAssertNotNil(closed)
        XCTAssertNil(tablet.stores.device.token)
    }
}
