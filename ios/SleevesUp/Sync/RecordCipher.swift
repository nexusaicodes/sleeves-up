import CryptoKit
import Foundation
import Shared

/// End-to-end encryption of the record: AES-256-GCM under the account's record key, which only the
/// user's devices hold, as Android's `RecordCipher`. A sealed batch is the nonce, then the
/// ciphertext and tag (`AES.GCM.SealedBox.combined`), which is the form Android seals and opens, so
/// either app opens the other's batches. The key is shown as the shared `RecoveryKey`.
enum RecordCipher {
    static let keyBytes = Int(RecoveryKey.shared.KEY_BYTES)

    /// Binds every sealed batch to this use, so no other ciphertext under the key opens as one.
    private static let aad = Data("sleeves-up-sync-v1".utf8)

    static func newKey() -> Data {
        SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) }
    }

    static func seal(_ plaintext: Data, key: Data) throws -> Data {
        let box = try AES.GCM.seal(plaintext, using: SymmetricKey(data: key), authenticating: aad)
        guard let combined = box.combined else { throw CryptoKitError.incorrectParameterSize }
        return combined
    }

    /// The plaintext, or nil when `sealed` was not sealed under `key`.
    static func open(_ sealed: Data, key: Data) -> Data? {
        guard let box = try? AES.GCM.SealedBox(combined: sealed) else { return nil }
        return try? AES.GCM.open(box, using: SymmetricKey(data: key), authenticating: aad)
    }

    /// `key` as the recovery key the user writes down.
    static func recoveryKey(of key: Data) -> String {
        RecoveryKey.shared.of(key: KotlinBytes.array(key))
    }

    /// The key a typed recovery key names, or nil when it is not one.
    static func key(ofRecovery typed: String) -> Data? {
        RecoveryKey.shared.keyOf(typed: typed).map(KotlinBytes.data)
    }
}

/// Bytes across the boundary with `Shared`, which takes a Kotlin `ByteArray`.
enum KotlinBytes {
    static func array(_ data: Data) -> KotlinByteArray {
        let bytes = [UInt8](data)
        let array = KotlinByteArray(size: Int32(bytes.count))
        for (index, byte) in bytes.enumerated() { array.set(index: Int32(index), value: Int8(bitPattern: byte)) }
        return array
    }

    static func data(_ array: KotlinByteArray) -> Data {
        Data((0..<array.size).map { UInt8(bitPattern: array.get(index: $0)) })
    }
}
