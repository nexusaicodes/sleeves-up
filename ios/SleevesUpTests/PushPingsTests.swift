import Shared
import XCTest
@testable import SleevesUp

/// The server's ping: a round through the app's sync, and the device token handed over.
@MainActor
final class PushPingsTests: XCTestCase {

    private var server: FakeSyncServer!
    private var device: SyncDevice!
    private var asked = 0
    private let clock = TestClock(1_781_514_000_000)

    override func setUp() async throws {
        server = FakeSyncServer(nowMs: clock.nowMs)
        device = try SyncDevice(server, clock: clock)
        PushPings.register = { [unowned self] in asked += 1 }
        PushPings.roundEnded(RoundOutcome.Off.shared)
    }

    override func tearDown() async throws {
        PushPings.register = {}
        PushPings.roundEnded(RoundOutcome.Off.shared)
    }

    func testAPingIsOneRoundOnceSyncIsOn() async throws {
        let off = await PushPings.ping(device.sync)
        XCTAssertEqual(off, .noData)
        await device.turnOn()
        let on = await PushPings.ping(device.sync)
        XCTAssertEqual(on, .newData)
        server.goDown()
        let failed = await PushPings.ping(device.sync)
        XCTAssertEqual(failed, .failed)
    }

    func testTheDeviceTokenGoesToTheServerAsHexOnlyWhileSignedIn() async throws {
        await PushPings.received(deviceToken: Data([0x01]), sync: device.sync)
        XCTAssertEqual(server.pushTokens, [])
        await device.turnOn()
        await PushPings.received(deviceToken: Data([0x0a, 0xff, 0x01]), sync: device.sync)
        XCTAssertEqual(server.pushTokens, ["0aff01"])
    }

    func testTheRegistrationIsAskedForOnceALaunchAndAgainAfterASignOut() {
        PushPings.roundEnded(RoundOutcome.Synced.shared)
        PushPings.roundEnded(RoundOutcome.Synced.shared)
        XCTAssertEqual(asked, 1)
        PushPings.roundEnded(RoundOutcome.SignedOut.shared)
        PushPings.roundEnded(RoundOutcome.Synced.shared)
        XCTAssertEqual(asked, 2)
    }
}
