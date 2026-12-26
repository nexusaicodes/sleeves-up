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

/// The newest log entry this device holds, which the server checks its log against.
struct Anchor: Equatable {
    let seq: Int64
    let id: String
}

/// The platform's HAL API, as Android's `SyncApi`: every call is a request to a link the server gave,
/// kept in the `device` store and never built here. Only the root's address is known. A kept link that
/// answers 308 is replaced by where it points.
@MainActor
final class SyncAPI {

    static let store = "app_store"
    static let platform = "ios"

    private static let json = "application/json"
    private static let octetStream = "application/octet-stream"

    private let transport: SyncTransport
    private let rootURL: String
    private let store: DeviceStore

    init(transport: SyncTransport, rootURL: String, store: DeviceStore) {
        self.transport = transport
        self.rootURL = rootURL
        self.store = store
    }

    // MARK: Links

    /// Reads the root's links, then, signed in, the account and its links; nil when signed out.
    func refreshLinks() async -> APIResult<AccountRep?> {
        switch await get(rootURL, token: store.token) {
        case let .ok(root):
            store.links = store.links.with(document: root.doc, resolve: root.resolve, replaceAccount: false)
            guard store.token != nil, store.links.get(rel: SyncRelations.shared.ACCOUNT) != nil else { return .ok(nil) }
            return await account().map { .some($0) }
        case let .refused(problem): return .refused(problem)
        case let .unreachable(why): return .unreachable(why)
        }
    }

    func account() async -> APIResult<AccountRep> {
        await getKept(SyncRelations.shared.ACCOUNT).map(adoptAccount)
    }

    private func adoptAccount(_ located: Located) -> AccountRep? {
        guard let account = AccountRep.companion.of(doc: located.doc) else { return nil }
        store.links = store.links.with(document: located.doc, resolve: located.resolve, replaceAccount: true)
        store.deletionDueAt = account.deletionDueAt?.int64Value
        return account
    }

    private func keep(_ rel: String, at href: String) {
        var links = store.links.links
        links[rel] = StoredLink(href: href, templated: false)
        store.links = SyncLinks(links: links)
    }

    // MARK: Sign-in

    func requestCode(email: String) async -> APIResult<Void> {
        await sendKept(
            SyncRelations.shared.SIGN_IN_CODES, "POST", SyncBodies.shared.signInCode(email: email), authenticated: false
        ).map { _ in () }
    }

    func token(email: String, code: String, model: String) async -> APIResult<TokenRep> {
        let body = SyncBodies.shared.token(
            email: email, code: code, deviceId: store.deviceId, platform: Self.platform, model: model
        )
        return await sendKept(SyncRelations.shared.TOKENS, "POST", body, authenticated: false).map { located in
            guard let token = TokenRep.companion.of(doc: located.doc) else { return nil }
            let account = SyncRelations.shared.ACCOUNT
            if let embedded = located.doc.embedded(rel: account).first {
                store.links = store.links.with(document: embedded, resolve: located.resolve, replaceAccount: true)
                if let link = located.doc.link(rel: account) { keep(account, at: located.resolve(link.href)) }
            }
            return token
        }
    }

    func revokeToken() async -> APIResult<Void> {
        await sendKept(SyncRelations.shared.CURRENT_TOKEN, "DELETE", nil).map { _ in () }
    }

    // MARK: Devices

    func devices() async -> APIResult<[DeviceRep]> {
        await getKept(SyncRelations.shared.DEVICES).map { located in
            DeviceRep.companion.listOf(doc: located.doc).map { device in
                DeviceRep(
                    id: device.id, platform: device.platform, model: device.model, current: device.current,
                    lastActiveAt: device.lastActiveAt, remove: device.remove.map(located.resolved)
                )
            }
        }
    }

    func removeDevice(_ link: HalLink) async -> APIResult<Void> {
        await send(link.href, "DELETE", nil).map { _ in () }
    }

    /// Stores where the server pings this device. The link is on the current device's representation,
    /// read first.
    func registerPush(token: String) async -> APIResult<Void> {
        switch await getKept(SyncRelations.shared.CURRENT_DEVICE) {
        case let .ok(device):
            guard let link = device.doc.link(rel: SyncRelations.shared.PUSH_REGISTRATION) else { return badRequest() }
            return await send(device.resolve(link.href), "PUT", SyncBodies.shared.pushRegistration(token: token))
                .map { _ in () }
        case let .refused(problem): return .refused(problem)
        case let .unreachable(why): return .unreachable(why)
        }
    }

    // MARK: The log

    func push(_ entries: [OutgoingEntry], anchor: Anchor?) async -> APIResult<PushReplyRep> {
        guard let url = expandKept(SyncRelations.shared.LOG, values(anchor)) else { return badRequest() }
        return await send(url, "POST", SyncBodies.shared.push(entries: entries)).map { located in
            let reply = PushReplyRep.companion.of(doc: located.doc)
            return PushReplyRep(
                seqs: reply.seqs, latestSeq: reply.latestSeq, snapshotDue: reply.snapshotDue.map(located.resolved)
            )
        }
    }

    /// The entries after `after`, or the page `next` names.
    func pull(after: Int64, anchor: Anchor?, next: HalLink?) async -> APIResult<LogPageRep> {
        let url = if let next {
            expand(next, values(anchor))
        } else {
            expandKept(SyncRelations.shared.LOG, values(anchor).merging(["after": String(after)]) { $1 })
        }
        guard let url else { return badRequest() }
        return await get(url, token: store.token).map { located in
            let page = LogPageRep.companion.of(doc: located.doc)
            return LogPageRep(latestSeq: page.latestSeq, entries: page.entries, next: page.next.map(located.resolved))
        }
    }

    // MARK: Snapshots

    /// The account's latest snapshot, or nil when it holds none. The account is read just before: its
    /// link names one snapshot, and is never kept.
    func latestSnapshot() async -> APIResult<SnapshotRep?> {
        switch await getKept(SyncRelations.shared.ACCOUNT) {
        case let .ok(account):
            _ = adoptAccount(account)
            guard let link = account.doc.link(rel: SyncRelations.shared.LATEST_SNAPSHOT) else { return .ok(nil) }
            return await get(account.resolve(link.href), token: store.token).map { located in
                guard let found = SnapshotRep.companion.of(doc: located.doc) else { return nil }
                return .some(SnapshotRep(
                    snapshotId: found.snapshotId, throughSeq: found.throughSeq,
                    recordSchemaVersion: found.recordSchemaVersion, partCount: found.partCount,
                    sizeBytes: found.sizeBytes, part: found.part.map(located.resolved), deviceId: found.deviceId
                ))
            }
        case let .refused(problem): return .refused(problem)
        case let .unreachable(why): return .unreachable(why)
        }
    }

    func snapshotPart(_ snapshot: SnapshotRep, _ partNo: Int) async -> APIResult<Data> {
        guard let link = snapshot.part, let url = expand(link, ["part_no": String(partNo)]) else { return badRequest() }
        switch await transport.exchange(SyncRequest(method: "GET", url: url, token: store.token)) {
        case let .noAnswer(why): return .unreachable(why)
        case let .answered(status, _, body) where Self.isOk(status): return .ok(body)
        case let .answered(status, headers, body): return refusal(status, headers, body)
        }
    }

    func sendPart(snapshotId: String, _ partNo: Int, _ bytes: Data) async -> APIResult<Void> {
        let values = ["snapshot_id": snapshotId, "part_no": String(partNo)]
        guard let url = expandKept(SyncRelations.shared.SNAPSHOT_PART, values) else { return badRequest() }
        return located(await exchange(SyncRequest(
            method: "PUT", url: url, body: bytes, contentType: Self.octetStream, token: store.token
        ))).map { _ in () }
    }

    /// Completes the snapshot `body` describes, through the push reply's `due` link when it gave one.
    func storeSnapshot(_ body: String, anchor: Anchor?, due: HalLink?) async -> APIResult<Void> {
        let url = if let due {
            expand(due, values(anchor))
        } else {
            expandKept(SyncRelations.shared.SNAPSHOTS, values(anchor))
        }
        guard let url else { return badRequest() }
        return await send(url, "POST", body).map { _ in () }
    }

    // MARK: The lease

    func takeLease(sessionId: String, expiresAtMs: Int64, ifMatch: String? = nil) async -> APIResult<LeaseRep> {
        guard let url = keptURL(SyncRelations.shared.LEASE) else { return badRequest() }
        let body = SyncBodies.shared.lease(sessionId: sessionId, expiresAtMs: expiresAtMs)
        let request = SyncRequest(
            method: "PUT", url: url, body: Data(body.utf8), contentType: Self.json, token: store.token, ifMatch: ifMatch
        )
        switch await exchange(request).reply {
        case let .noAnswer(why): return .unreachable(why)
        case let .answered(status, headers, body) where Self.isOk(status):
            let lease = SyncBodies.shared.leaseOf(body: String(decoding: body, as: UTF8.self), etag: headers["etag"])
            return lease.map(APIResult.ok) ?? .unreachable(.server)
        case let .answered(status, headers, body): return refusal(status, headers, body)
        }
    }

    func releaseLease(sessionId: String) async -> APIResult<Void> {
        guard let url = keptURL(SyncRelations.shared.LEASE) else { return badRequest() }
        let ifMatch = LeaseRules.shared.etagOf(sessionId: sessionId)
        switch await exchange(SyncRequest(method: "DELETE", url: url, token: store.token, ifMatch: ifMatch)).reply {
        case let .noAnswer(why): return .unreachable(why)
        case let .answered(status, _, _) where Self.isOk(status): return .ok(())
        case let .answered(status, headers, body): return refusal(status, headers, body)
        }
    }

    // MARK: Purchases and deletion

    func purchase(productId: String, proof: String) async -> APIResult<AccountRep> {
        let body = SyncBodies.shared.purchase(store: Self.store, productId: productId, proof: proof)
        return await sendKept(SyncRelations.shared.PURCHASES, "POST", body).map(adoptAccount)
    }

    /// When the account will be deleted.
    func requestDeletion() async -> APIResult<Int64?> {
        await sendKept(SyncRelations.shared.DELETION_REQUEST, "PUT", nil).map { located in
            let due = located.doc.string(name: "due_at").flatMap { SyncInstants.shared.parse(text: $0)?.int64Value }
            store.deletionDueAt = due
            return .some(due)
        }
    }

    func cancelDeletion() async -> APIResult<Void> {
        await sendKept(SyncRelations.shared.DELETION_REQUEST, "DELETE", nil).map { _ in store.deletionDueAt = nil }
    }

    // MARK: Requests

    /// A document and the address it came from, which its links resolve against.
    private struct Located {
        let doc: HalDocument
        let url: String

        func resolve(_ href: String) -> String { SyncAPI.resolve(href, against: url) }

        func resolved(_ link: HalLink) -> HalLink {
            HalLink(href: resolve(link.href), templated: link.templated)
        }
    }

    /// `href` against `base`, a template's expressions left as they are.
    nonisolated static func resolve(_ href: String, against base: String) -> String {
        let head = String(href.prefix { $0 != "{" })
        let resolved = head.isEmpty ? base : URL(string: head, relativeTo: URL(string: base))?.absoluteString ?? head
        return resolved + href.dropFirst(head.count)
    }

    private func keptURL(_ rel: String) -> String? {
        store.links.get(rel: rel).flatMap { $0.templated ? nil : $0.href }
    }

    private func expandKept(_ rel: String, _ values: [String: String]) -> String? {
        store.links.get(rel: rel).flatMap { expand(HalLink(href: $0.href, templated: $0.templated), values) }
    }

    private func expand(_ link: HalLink, _ values: [String: String]) -> String? {
        link.templated ? try? UriTemplate.shared.expand(template: link.href, values: values) : link.href
    }

    private func values(_ anchor: Anchor?) -> [String: String] {
        anchor.map { ["anchor_seq": String($0.seq), "anchor_id": $0.id] } ?? [:]
    }

    private func getKept(_ rel: String) async -> APIResult<Located> {
        guard let url = keptURL(rel) else { return badRequest() }
        return await get(url, token: store.token, keptRel: rel)
    }

    private func sendKept(
        _ rel: String, _ method: String, _ body: String?, authenticated: Bool = true
    ) async -> APIResult<Located> {
        guard let url = keptURL(rel) else { return badRequest() }
        return await send(url, method, body, authenticated: authenticated, keptRel: rel)
    }

    private func get(_ url: String, token: String?, keptRel: String? = nil) async -> APIResult<Located> {
        located(await exchange(SyncRequest(method: "GET", url: url, token: token), keptRel: keptRel))
    }

    private func send(
        _ url: String, _ method: String, _ body: String?, authenticated: Bool = true, keptRel: String? = nil
    ) async -> APIResult<Located> {
        let request = SyncRequest(
            method: method, url: url, body: body.map { Data($0.utf8) }, contentType: body == nil ? nil : Self.json,
            token: authenticated ? store.token : nil
        )
        return located(await exchange(request, keptRel: keptRel))
    }

    /// One exchange, following a 308 once; the link kept under `keptRel` then points where it said.
    private func exchange(_ request: SyncRequest, keptRel: String? = nil) async -> (reply: SyncReply, url: String) {
        let first = await transport.exchange(request)
        guard case let .answered(308, headers, _) = first, let location = headers["location"] else {
            return (first, request.url)
        }
        var again = request
        again.url = Self.resolve(location, against: request.url)
        if let keptRel { keep(keptRel, at: again.url) }
        return (await transport.exchange(again), again.url)
    }

    private func located(_ exchanged: (reply: SyncReply, url: String)) -> APIResult<Located> {
        switch exchanged.reply {
        case let .noAnswer(why): return .unreachable(why)
        case let .answered(status, _, body) where Self.isOk(status):
            let text = body.isEmpty ? "{}" : String(decoding: body, as: UTF8.self)
            guard let doc = try? HalDocument.companion.parse(text: text) else { return .unreachable(.server) }
            return .ok(Located(doc: doc, url: exchanged.url))
        case let .answered(status, headers, body): return refusal(status, headers, body)
        }
    }

    private func refusal<T>(_ status: Int, _ headers: [String: String], _ body: Data) -> APIResult<T> {
        guard (400...499).contains(status) else { return .unreachable(.server) }
        return .refused(SyncProblem.companion.of(
            status: Int32(status), body: String(decoding: body, as: UTF8.self),
            retryAfterSeconds: headers["retry-after"].flatMap(Int64.init).map { KotlinLong(value: $0) }
        ))
    }

    /// A call whose link is not held: nothing was sent.
    private func badRequest<T>() -> APIResult<T> {
        .refused(SyncProblem(code: .badRequest, status: 0, held: nil, retryAfterSeconds: nil))
    }

    private nonisolated static func isOk(_ status: Int) -> Bool { (200...299).contains(status) }
}
