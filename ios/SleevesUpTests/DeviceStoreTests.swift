import Shared
import XCTest
@testable import SleevesUp

/// What the `device` store keeps and forgets: the device id outlives a sign-out, no secret does.
@MainActor
final class DeviceStoreTests: XCTestCase {

    func testForgettingAnAccountRemovesItsSecretAndKeepsTheDeviceId() {
        let file = InstallFile.inMemory()
        let secrets = MemorySecrets()
        let store = DeviceStore(file: file, secrets: secrets, nowMs: 1)
        store.token = "token"
        store.accountId = "account"
        store.leaseSessionId = "session"

        store.forgetAccount(note: .signedOut)

        XCTAssertNil(store.token)
        XCTAssertNil(store.accountId)
        XCTAssertNil(store.leaseSessionId)
        XCTAssertEqual(store.lastSyncProblem, .signedOut)
        XCTAssertEqual(DeviceStore(file: file, secrets: secrets, nowMs: 2).deviceId, store.deviceId)
    }

    func testAFreshInstallRemovesTheTokenTheKeychainOutlivedItWith() {
        let secrets = MemorySecrets()
        DeviceStore(file: .inMemory(), secrets: secrets, nowMs: 1).token = "token"
        XCTAssertNotNil(secrets.get("auth_token"))

        XCTAssertNil(DeviceStore(file: .inMemory(), secrets: secrets, nowMs: 1).token)
    }
}
