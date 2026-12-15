import XCTest
@testable import SleevesUp

/// What `SyncStore` keeps and forgets: the device id outlives a sign-out, no secret does.
@MainActor
final class SyncStoreTests: XCTestCase {

    func testASignOutRemovesEverySecretAndKeepsTheDeviceId() throws {
        let store = try SyncStore.inMemory(secrets: MemorySecrets())
        let deviceId = try store.deviceId()
        store.setToken("token")
        store.setRecordKey(Data([1]))
        store.setPendingRecordKey(Data([2]))

        try store.signOut()

        XCTAssertNil(store.token)
        XCTAssertNil(store.recordKey)
        XCTAssertNil(store.pendingRecordKey)
        XCTAssertEqual(try store.deviceId(), deviceId)
    }

    func testAFreshSyncDatabaseRemovesTheSecretsTheKeychainOutlivedItWith() throws {
        let secrets = MemorySecrets()
        secrets.set(Data("token".utf8), for: "token")
        secrets.set(Data([1]), for: "record_key")
        secrets.set(Data([2]), for: "pending_record_key")

        let store = try SyncStore.inMemory(secrets: secrets)

        XCTAssertNil(store.token)
        XCTAssertNil(store.recordKey)
        XCTAssertNil(store.pendingRecordKey)
    }
}
