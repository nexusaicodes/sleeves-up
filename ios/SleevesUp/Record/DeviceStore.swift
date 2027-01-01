import Foundation
import Shared

/// The `device` store, as Android's `DeviceStore`: what never leaves this install. Its file is
/// excluded from backup, so a restored install mints a new `deviceId`, and the record's open check
/// then drops the sync position the old install wrote.
///
/// Only the token is secret, and it is a Keychain item for this device only. The Keychain outlives a
/// deletion of the app, so a store without a device id is a fresh install, and any token found then is
/// removed before anything reads it.
@MainActor
final class DeviceStore: @preconcurrency SyncStore {

    static let name = "device"

    private static let deviceIdKey = "device_id"
    private static let accountIdKey = "account_id"
    private static let tokenName = "auth_token"
    private static let pendingEmailKey = "pending_sign_in_email"
    private static let signedInEmailKey = "signed_in_email"
    private static let leaseKey = "lease_session_id"
    private static let linksKey = "sync_links"
    private static let deletionKey = "deletion_due_at"
    private static let lastSyncedKey = "last_synced_at"
    private static let problemKey = "last_sync_problem"
    private static let guestPurchaseStatusKey = "guest_purchase_status"

    private let file: InstallFile
    private let secrets: SyncSecrets

    /// This install's identity: minted at first launch, kept through sign-out, never across a reinstall.
    let deviceId: String

    init(file: InstallFile, secrets: SyncSecrets, nowMs: Int64) {
        self.file = file
        self.secrets = secrets
        if let held = file.string(Self.deviceIdKey) {
            deviceId = held
        } else {
            secrets.remove(Self.tokenName)
            deviceId = Uuid7.shared.at(ms: max(nowMs, 0))
            file.set(deviceId, for: Self.deviceIdKey)
        }
    }

    var token: String? {
        get { secrets.get(Self.tokenName).flatMap { String(bytes: $0, encoding: .utf8) } }
        set {
            if let newValue {
                secrets.set(Data(newValue.utf8), for: Self.tokenName)
            } else {
                secrets.remove(Self.tokenName)
            }
        }
    }

    var accountId: String? {
        get { file.string(Self.accountIdKey) }
        set { file.set(newValue, for: Self.accountIdKey) }
    }

    /// The address a sign-in code was last sent to, so the code step survives the app being closed.
    var pendingSignInEmail: String? {
        get { file.string(Self.pendingEmailKey) }
        set { file.set(newValue, for: Self.pendingEmailKey) }
    }

    /// The address this device signed in with, for the Sync screen: the server never says it.
    var signedInEmail: String? {
        get { file.string(Self.signedInEmailKey) }
        set { file.set(newValue, for: Self.signedInEmailKey) }
    }

    /// The session this device was last granted the lease for.
    var leaseSessionId: String? {
        get { file.string(Self.leaseKey) }
        set { file.set(newValue, for: Self.leaseKey) }
    }

    var links: SyncLinks {
        get { SyncLinks.companion.decode(text: file.string(Self.linksKey)) }
        set { file.set(newValue.encode(), for: Self.linksKey) }
    }

    var deletionDueAt: KotlinLong? {
        get { file.int64(Self.deletionKey).map { KotlinLong(value: $0) } }
        set { file.set(newValue?.int64Value, for: Self.deletionKey) }
    }

    var lastSyncedAt: KotlinLong? {
        get { file.int64(Self.lastSyncedKey).map { KotlinLong(value: $0) } }
        set { file.set(newValue?.int64Value, for: Self.lastSyncedKey) }
    }

    var lastSyncProblem: SyncTrouble? {
        get { SyncTrouble.companion.of(key: file.string(Self.problemKey)) }
        set { file.set(newValue?.key, for: Self.problemKey) }
    }

    /// How a purchase made here while signed out stands; nil when none is followed, which is no proof that
    /// the store holds none.
    var guestPurchaseStatus: GuestPurchaseStatus? {
        get { file.string(Self.guestPurchaseStatusKey).flatMap(GuestPurchaseStatus.init) }
        set { file.set(newValue?.rawValue, for: Self.guestPurchaseStatusKey) }
    }

    /// Leaving the account: everything that names it goes; `note` (`signed_out` or `account_deleted`)
    /// stays as the last problem, the one that outlives the account. The device id stays, and so does
    /// `guestPurchaseStatus`, which is the Apple Account's.
    func forgetAccount(note: SyncTrouble?) {
        token = nil
        file.remove([
            Self.accountIdKey, Self.pendingEmailKey, Self.signedInEmailKey,
            Self.leaseKey, Self.linksKey, Self.deletionKey,
            Self.lastSyncedKey,
        ])
        lastSyncProblem = note
    }
}

/// How a purchase made while signed out stands, until an account is asked to take it, as Android's.
enum GuestPurchaseStatus: String {
    /// Bought with an approval or payment still to come, and not known to be paid yet.
    case pending
    /// Paid, and sent to no account yet.
    case paid
    /// The account signed in to had already paid, so this one is owed back once it is paid.
    case duplicate
}

/// Where the sign-in token is kept: `KeychainSecrets` on a device, memory in tests.
protocol SyncSecrets: AnyObject {
    func get(_ name: String) -> Data?
    func set(_ value: Data, for name: String)
    func remove(_ name: String)
}

/// Keychain items readable after the first unlock (so a background refresh can sync) and on this
/// device only: they never travel in a backup or to another device.
final class KeychainSecrets: SyncSecrets {
    private let service = "com.nexusai.sleevesup.sync"

    private func query(_ name: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: name,
        ]
    }

    func get(_ name: String) -> Data? {
        var query = query(name)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess else { return nil }
        return result as? Data
    }

    func set(_ value: Data, for name: String) {
        remove(name)
        var item = query(name)
        item[kSecValueData as String] = value
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let status = SecItemAdd(item as CFDictionary, nil)
        if status != errSecSuccess {
            Diagnostics.record("KeychainSecrets.set", NSError(domain: NSOSStatusErrorDomain, code: Int(status)))
        }
    }

    func remove(_ name: String) {
        SecItemDelete(query(name) as CFDictionary)
    }
}
