import XCTest
@testable import SleevesUp

/// What `SyncStore` keeps and forgets: the device id outlives a sign-out, no secret does.
@MainActor
final class SyncStoreTests: XCTestCase {

    func testASignOutRemovesEverySecretAndKeepsTheDeviceId() throws {
        let store = try SyncStore.inMemory(secrets: MemorySecrets())
        let deviceId = try store.deviceId()
        store.setToken("token")

        try store.signOut()

        XCTAssertNil(store.token)
        XCTAssertEqual(try store.deviceId(), deviceId)
    }

    func testAFreshSyncDatabaseRemovesTheSecretsTheKeychainOutlivedItWith() throws {
        let secrets = MemorySecrets()
        secrets.set(Data("token".utf8), for: "token")

        let store = try SyncStore.inMemory(secrets: secrets)

        XCTAssertNil(store.token)
    }
}
