import Foundation
import Shared

/// The sync server as this app sees it, as Android's `SyncApi`; `docs/sync-api.md` is the
/// contract. `HTTPSyncAPI` is the one implementation, and tests stand up a fake. Every call answers
/// with an `APIResult` and never throws: a device that cannot reach the server keeps working on its
/// own record.
protocol SyncAPI: Sendable {
    func sendCode(email: String) async -> APIResult<Void>
    func signIn(email: String, code: String, deviceId: String) async -> APIResult<SyncWire.SignInReply>
    /// Hands a store purchase to the server, which verifies it with the store; true when entitled.
    func verifyPurchase(token: String, productId: String, proof: String) async -> APIResult<Bool>
    /// Whether the account holds the purchase: "Restore purchase".
    func entitlement(token: String) async -> APIResult<Bool>
    func pull(token: String, after: Int64) async -> APIResult<SyncWire.BatchesReply>
    /// Stores one batch, `record` as `SyncCodec.encode` wrote it; answers its sequence number.
    func push(token: String, record: String) async -> APIResult<Int64>
    func acquireLease(token: String, lease: SessionLease, replacing: String?) async -> APIResult<SyncWire.LeaseReply>
    func releaseLease(token: String, sessionUuid: String) async -> APIResult<Void>
    func signOut(token: String) async -> APIResult<Void>
    /// Every device signed in to the account, this one included.
    func devices(token: String) async -> APIResult<[SyncWire.Device]>
    /// Where the server pings this device to sync now: its APNs device token, as hex.
    func registerPushToken(token: String, pushToken: String) async -> APIResult<Void>
}

/// Why a call got no answer, as Android's `NoAnswer`. Every reason means the same to sync's rules
/// (no answer is not a refusal); only the words the user reads differ.
enum NoAnswer: Equatable {
    /// The request never reached the server: no network, or its name did not resolve.
    case offline
    /// The server did not answer in time.
    case timeout
    /// The server failed: a 5xx, or a reply it should never send.
    case server
}

enum APIResult<Value> {
    case ok(Value)
    /// No answer, for the reason given. Worth trying again later.
    case unreachable(NoAnswer)
    /// The server answered no, with one of `docs/sync-api.md`'s error codes.
    case refused(String)

    var value: Value? {
        if case let .ok(value) = self { return value }
        return nil
    }
}

/// The error codes this app acts on; any other is shown as a general failure.
enum APIErrors {
    static let badCode = "bad_code"
    static let codeExpired = "code_expired"
    static let signedOut = "signed_out"
    static let notEntitled = "not_entitled"
    static let purchaseInvalid = "purchase_invalid"
    /// Too many codes asked for, by this email or this network; any 429 reads as this too.
    static let rateLimited = "rate_limited"
}

/// `SyncAPI` over HTTPS with `URLSession`. Bodies are the shared `SyncWire`'s, so both apps send the
/// same JSON. A timeout is `.unreachable(.timeout)`, any other network failure `.unreachable(.offline)`,
/// and a 5xx or a 2xx whose body does not parse `.unreachable(.server)`; a 4xx is `.refused` with the
/// body's error code (a 429 without one is `APIErrors.rateLimited`). Sign-in names the device to the
/// account's device list by `deviceName`, its model, and the platform `ios`.
struct HTTPSyncAPI: SyncAPI {
    let baseURL: URL
    let deviceName: String?
    var session: URLSession = .shared

    private static let store = "app_store"
    private static let platform = "ios"
    private static let timeout: TimeInterval = 10

    func sendCode(email: String) async -> APIResult<Void> {
        await call("POST", "/v1/code", body: encode(SyncWire.CodeRequest(email: email), SyncWire.CodeRequest.companion.serializer())) { _ in () }
    }

    func signIn(email: String, code: String, deviceId: String) async -> APIResult<SyncWire.SignInReply> {
        let body = encode(
            SyncWire.SignInRequest(
                email: email, code: code, deviceId: deviceId, name: deviceName, platform: Self.platform
            ),
            SyncWire.SignInRequest.companion.serializer()
        )
        return await call("POST", "/v1/sign-in", body: body) {
            decode($0, SyncWire.SignInReply.companion.serializer())
        }
    }

    func verifyPurchase(token: String, productId: String, proof: String) async -> APIResult<Bool> {
        let body = encode(
            SyncWire.PurchaseRequest(store: Self.store, productId: productId, proof: proof),
            SyncWire.PurchaseRequest.companion.serializer()
        )
        return await call("POST", "/v1/purchase", token: token, body: body) {
            (decode($0, SyncWire.EntitlementReply.companion.serializer()) as SyncWire.EntitlementReply?)?.entitled
        }
    }

    func entitlement(token: String) async -> APIResult<Bool> {
        await call("GET", "/v1/entitlement", token: token) {
            (decode($0, SyncWire.EntitlementReply.companion.serializer()) as SyncWire.EntitlementReply?)?.entitled
        }
    }

    func pull(token: String, after: Int64) async -> APIResult<SyncWire.BatchesReply> {
        await call("GET", "/v1/batches?after=\(after)", token: token) {
            decode($0, SyncWire.BatchesReply.companion.serializer())
        }
    }

    func push(token: String, record: String) async -> APIResult<Int64> {
        let body = encode(SyncWire.PushRequest(record: record), SyncWire.PushRequest.companion.serializer())
        return await call("POST", "/v1/batches", token: token, body: body) {
            (decode($0, SyncWire.PushReply.companion.serializer()) as SyncWire.PushReply?)?.seq
        }
    }

    func acquireLease(token: String, lease: SessionLease, replacing: String?) async -> APIResult<SyncWire.LeaseReply> {
        let body = encode(
            SyncWire.LeaseRequest(lease: SyncWire.LeaseCompanion.shared.of(lease: lease), replacing: replacing),
            SyncWire.LeaseRequest.companion.serializer()
        )
        return await call("POST", "/v1/lease", token: token, body: body) {
            decode($0, SyncWire.LeaseReply.companion.serializer())
        }
    }

    func releaseLease(token: String, sessionUuid: String) async -> APIResult<Void> {
        await call("DELETE", "/v1/lease/\(sessionUuid)", token: token) { _ in () }
    }

    func signOut(token: String) async -> APIResult<Void> {
        await call("POST", "/v1/sign-out", token: token) { _ in () }
    }

    func devices(token: String) async -> APIResult<[SyncWire.Device]> {
        await call("GET", "/v1/devices", token: token) {
            (decode($0, SyncWire.DevicesReply.companion.serializer()) as SyncWire.DevicesReply?)?.devices
        }
    }

    func registerPushToken(token: String, pushToken: String) async -> APIResult<Void> {
        let body = encode(
            SyncWire.PushTokenRequest(platform: "apns", token: pushToken),
            SyncWire.PushTokenRequest.companion.serializer()
        )
        return await call("PUT", "/v1/push-token", token: token, body: body) { _ in () }
    }

    private func call<T>(
        _ method: String, _ path: String, token: String? = nil, body: String? = nil, read: (String) -> T?
    ) async -> APIResult<T> {
        guard let url = URL(string: baseURL.absoluteString.trimmingSuffix("/") + path) else {
            return .unreachable(.offline)
        }
        var request = URLRequest(url: url, timeoutInterval: Self.timeout)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let body {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = Data(body.utf8)
        }
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch {
            return .unreachable((error as? URLError)?.code == .timedOut ? .timeout : .offline)
        }
        guard let status = (response as? HTTPURLResponse)?.statusCode else { return .unreachable(.server) }
        let text = String(decoding: data, as: UTF8.self)
        switch status {
        case 200..<300:
            return read(text).map(APIResult.ok) ?? .unreachable(.server)
        case 400..<500:
            let error = (decode(text, SyncWire.ErrorReply.companion.serializer()) as SyncWire.ErrorReply?)?.error
            return .refused(error ?? (status == 429 ? APIErrors.rateLimited : "http_\(status)"))
        default:
            return .unreachable(.server)
        }
    }
}

/// A request body as the shared `SyncWire` writes it.
func encode(_ value: Any, _ serializer: Kotlinx_serialization_coreKSerializer) -> String {
    SyncWire.shared.encodeWith(serializer: serializer, value: value)
}

/// A reply body as `T`, or nil when it is not that shape.
func decode<T>(_ body: String, _ serializer: Kotlinx_serialization_coreKSerializer) -> T? {
    SyncWire.shared.decodeWith(serializer: serializer, body: body) as? T
}

private extension String {
    func trimmingSuffix(_ suffix: Character) -> String {
        var trimmed = self
        while trimmed.last == suffix { trimmed.removeLast() }
        return trimmed
    }
}
