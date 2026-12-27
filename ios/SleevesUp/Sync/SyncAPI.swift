import Foundation
import Shared

enum APIResult<Value> {
    case ok(Value)
    /// The server said no, and why.
    case refused(SyncProblem)
    case unreachable(NoAnswer)

    var value: Value? {
        if case let .ok(value) = self { return value }
        return nil
    }

    var problem: SyncProblem? {
        if case let .refused(problem) = self { return problem }
        return nil
    }

    /// An answer turned into another; nil from `read` is an answer the app cannot read, a server failure.
    func map<T>(_ read: (Value) -> T?) -> APIResult<T> {
        switch self {
        case let .ok(value): read(value).map(APIResult<T>.ok) ?? .unreachable(.server)
        case let .refused(problem): .refused(problem)
        case let .unreachable(why): .unreachable(why)
        }
    }
}

/// The shared `SyncApi` in Swift's terms: its answers as an enum, and a failure of its own as no answer.
@MainActor
final class SyncAPI {

    private let transport: RequestSender
    private let rootURL: String
    private let store: DeviceStore

    init(transport: RequestSender, rootURL: String, store: DeviceStore) {
        self.transport = transport
        self.rootURL = rootURL
        self.store = store
    }

    /// One call and its requests. Cancelling the Swift task does not reach the Kotlin call, so it cancels
    /// the requests, whose missing answers end it.
    private func ask<T: AnyObject>(_ call: @MainActor (SyncApi) async throws -> ApiResult<T>) async -> APIResult<T?> {
        let requests = CallRequests(transport)
        let api = SyncApi(
            transport: SenderTransport(sender: requests), rootUrl: rootURL, store: store, platform: .ios,
            record: { place, failure in Diagnostics.record(place, failure.asError()) }
        )
        let result = await withTaskCancellationHandler {
            await recorded("SyncAPI.ask") { try await call(api) }
        } onCancel: {
            Task { @MainActor in requests.cancel() }
        }
        guard let result else { return .unreachable(.server) }
        if let problem = result.refusal { return .refused(problem) }
        if let why = result.noAnswer { return .unreachable(why) }
        return .ok(result.answer)
    }

    func refreshLinks() async -> APIResult<AccountRep?> { await ask { try await $0.refreshLinks() } }

    func account() async -> APIResult<AccountRep> { await ask { try await $0.account() }.map { $0 } }

    func requestCode(email: String) async -> APIResult<Void> {
        await ask { try await $0.requestCode(email: email) }.map { _ in () }
    }

    func token(email: String, code: String, model: String) async -> APIResult<TokenRep> {
        await ask { try await $0.token(email: email, code: code, model: model) }.map { $0 }
    }

    func revokeToken() async -> APIResult<Void> { await ask { try await $0.revokeToken() }.map { _ in () } }

    func devices() async -> APIResult<[DeviceRep]> {
        await ask { try await $0.devices() }.map { $0 as? [DeviceRep] }
    }

    func removeDevice(_ link: HalLink) async -> APIResult<Void> {
        await ask { try await $0.removeDevice(link: link) }.map { _ in () }
    }

    func registerPush(token: String) async -> APIResult<Void> {
        await ask { try await $0.registerPush(token: token) }.map { _ in () }
    }

    func push(_ entries: [OutgoingEntry], anchor: Anchor?) async -> APIResult<PushReplyRep> {
        await ask { try await $0.push(entries: entries, anchor: anchor) }.map { $0 }
    }

    func pull(after: Int64, anchor: Anchor?, next: HalLink?) async -> APIResult<LogPageRep> {
        await ask { try await $0.pull(after: after, anchor: anchor, next: next) }.map { $0 }
    }

    func latestSnapshot() async -> APIResult<SnapshotRep?> { await ask { try await $0.latestSnapshot() } }

    func snapshotPart(_ snapshot: SnapshotRep, _ partNo: Int) async -> APIResult<Data> {
        await ask { try await $0.snapshotPart(snapshot: snapshot, partNo: Int32(partNo)) }.map { $0?.toNSData() }
    }

    func sendPart(snapshotId: String, _ partNo: Int, _ bytes: Data) async -> APIResult<Void> {
        await ask {
            try await $0.sendPart(snapshotId: snapshotId, partNo: Int32(partNo), bytes: BytesKt.bytesOf(data: bytes))
        }.map { _ in () }
    }

    func storeSnapshot(_ body: String, anchor: Anchor?, due: HalLink?) async -> APIResult<Void> {
        await ask { try await $0.storeSnapshot(body: body, anchor: anchor, due: due) }.map { _ in () }
    }

    func takeLease(sessionId: String, expiresAtMs: Int64, ifMatch: String? = nil) async -> APIResult<LeaseRep> {
        await ask { try await $0.takeLease(sessionId: sessionId, expiresAtMs: expiresAtMs, ifMatch: ifMatch) }.map { $0 }
    }

    func releaseLease(sessionId: String) async -> APIResult<Void> {
        await ask { try await $0.releaseLease(sessionId: sessionId) }.map { _ in () }
    }

    func purchase(productId: String, proof: String) async -> APIResult<AccountRep> {
        await ask { try await $0.purchase(productId: productId, proof: proof) }.map { $0 }
    }

    func requestDeletion() async -> APIResult<Int64?> {
        await ask { try await $0.requestDeletion() }.map { .some($0?.int64Value) }
    }

    func cancelDeletion() async -> APIResult<Void> { await ask { try await $0.cancelDeletion() }.map { _ in () } }
}

/// The requests of one call, cancelled together.
@MainActor
private final class CallRequests: @preconcurrency RequestSender {
    private let transport: RequestSender
    private var sent: [any SyncCancel] = []
    private var cancelled = false

    init(_ transport: RequestSender) { self.transport = transport }

    func send(request: SyncRequest, onReply: @escaping (SyncReply) -> Void) -> any SyncCancel {
        let sending = transport.send(request: request, onReply: onReply)
        sent.append(sending)
        if cancelled { sending.cancel() }
        return sending
    }

    func cancel() {
        cancelled = true
        sent.forEach { $0.cancel() }
    }
}
