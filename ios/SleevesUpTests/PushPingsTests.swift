import Shared
import XCTest
@testable import SleevesUp

/// The server's ping: a round through the app's sync, and the device token handed over once.
@MainActor
final class PushPingsTests: XCTestCase {

    private final class NoPurchases: SyncPurchases {
        func price() async -> String? { nil }
        func buy(accountId: String) async -> Bought { .cancelled }
        func owned() async -> String? { nil }
        func finish(_ proof: String) async {}
        func listen(_ onPurchase: @escaping @MainActor (String) async -> Void) {}
    }

    private var server: FakeSyncServer!
    private var device: SyncDevice!
    private var sync: AppSync!

    override func setUp() async throws {
        server = FakeSyncServer()
        device = try SyncDevice("ping", server: server, nowMs: 1_781_514_000_000)
        sync = AppSync(
            api: server, store: device.store, purchases: NoPurchases(), database: device.database,
            sessions: device.sessions, settings: device.settings, onApplied: {}
        )
        PushPings.live = sync
        PushPings.register = {}
        PushPings.roundEnded(.off)
    }

    override func tearDown() async throws {
        PushPings.live = nil
        PushPings.roundEnded(.off)
    }

    func testAPingIsOneRoundOnceSyncIsOn() async throws {
        let off = await PushPings.ping()
        XCTAssertEqual(off, .noData)

        try device.turnOn(key: RecordCipher.newKey())
        let on = await PushPings.ping()

        XCTAssertEqual(on, .newData)
    }

    func testTheDeviceTokenGoesToTheServerOnceAsHex() async throws {
        try device.turnOn(key: RecordCipher.newKey())

        await PushPings.received(deviceToken: Data([0x0a, 0xff, 0x01]))
        await PushPings.received(deviceToken: Data([0x0a, 0xff, 0x01]))

        XCTAssertEqual(server.pushTokens, ["0aff01"])
    }

    func testASignOutLetsTheNextSignInHandTheTokenOverAgain() async throws {
        try device.turnOn(key: RecordCipher.newKey())
        await PushPings.received(deviceToken: Data([0x01]))

        PushPings.roundEnded(.signedOut)
        await PushPings.received(deviceToken: Data([0x01]))

        XCTAssertEqual(server.pushTokens, ["01", "01"])
    }
}
