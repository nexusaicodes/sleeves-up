// swiftlint:disable force_cast force_try - a malformed request is a defect in the client, and stops the test here.

import Foundation
import Shared
@testable import SleevesUp

/// One account on the platform, in memory, as Android's `FakeSyncServer`: it answers the platform's
/// `docs/api.md` as far as the client's tests reach. Every device of a test talks to the same instance
/// through its own transport. `intercept` answers a request first when it returns a reply. Paths are the
/// server's own business: the client finds every one through links.
@MainActor
final class FakeSyncServer {

    struct Entry { let seq: Int64, id: String, deviceId: String, schema: Int, changeSet: String }
    struct Snapshot {
        let id: String, throughSeq: Int64, schema: Int, size: Int64, deviceId: String, parts: [Int: Data]
    }
    struct Lease { let sessionId: String, deviceId: String, expiresAt: String }

    static let root = "https://sync.test/"
    static let code = "123456"
    static let accountId = "0197a000-0000-7000-8000-000000000001"

    var nowMs: Int64
    var log: [Entry] = []
    var snapshot: Snapshot?
    var lease: Lease?
    var entitled = true
    var deletionDueAt: Int64?
    /// Entries at or below this seq are gone from the log.
    var trimmedThrough: Int64 = 0
    /// Asks for a snapshot in every push reply once the log holds this many entries past the last.
    var snapshotEvery = Int64.max
    var intercept: @MainActor (SyncRequest) async -> SyncReply? = { _ in nil }
    private(set) var requests: [SyncRequest] = []
    private(set) var pushTokens: [String] = []
    private(set) var tokens: [String: String] = [:]

    private let pageSize = 2
    private var devices: [(id: String, platform: String, model: String)] = []
    private var parts: [String: [Int: Data]] = [:]
    private var snapshotIds: [String: Int64] = [:]
    private var tokenCount = 0

    init(nowMs: Int64) { self.nowMs = nowMs }

    var hasRecord: Bool { snapshot != nil || !log.isEmpty }
    var latestSeq: Int64 { log.last?.seq ?? snapshot?.throughSeq ?? 0 }

    /// The server stops answering, until `intercept` is set again.
    func goDown(_ why: NoAnswer = .offline) { intercept = { _ in SyncReply.Unanswered(why: why) } }
    func comeBack() { intercept = { _ in nil } }

    func revokeTokens() { tokens = [:] }

    @MainActor
    final class Transport: @preconcurrency RequestSender {
        private let server: FakeSyncServer
        init(server: FakeSyncServer) { self.server = server }

        func send(request: SyncRequest, onReply: @escaping (SyncReply) -> Void) -> any SyncCancel {
            SendingTask { [server] in onReply(await server.exchange(request)) }
        }
    }

    fileprivate func exchange(_ request: SyncRequest) async -> SyncReply {
        requests.append(request)
        return await intercept(request) ?? answer(request)
    }

    /// The server's own answer; an `intercept` calls it to have a request land and its reply lost.
    /// One flat table of the platform's routes, so its length is theirs.
    func answer(_ request: SyncRequest) -> SyncReply { // swiftlint:disable:this cyclomatic_complexity
        let url = URLComponents(string: request.url)!
        let query = Dictionary(uniqueKeysWithValues: (url.queryItems ?? []).map { ($0.name, $0.value ?? "") })
        let path = url.path.split(separator: "/").map(String.init)
        let body = request.body.flatMap { try? JSONSerialization.jsonObject(with: $0.toNSData()) }
            as? [String: Any] ?? [:]
        let device = request.token.flatMap { tokens[$0] }
        let method = request.method
        switch path.first {
        case nil: return ok(rootDoc(signedIn: device != nil))
        case "sign-in-codes": return reply(202)
        case "tokens" where path.count == 1: return token(body)
        default: break
        }
        guard let device else { return Self.problem(401, "signed_out") }
        switch (path.first ?? "", method) {
        case ("account", "GET"): return ok(accountDoc())
        case ("account", "PUT"):
            deletionDueAt = nowMs + 7 * 24 * 3_600_000
            return ok(["due_at": SyncInstants.shared.format(ms: deletionDueAt!)])
        case ("account", _):
            guard deletionDueAt != nil else { return Self.problem(404, "not_found") }
            deletionDueAt = nil
            return reply(204)
        case ("tokens", _):
            tokens[request.token!] = nil
            return reply(204)
        case ("devices", "GET") where path.count == 1: return ok(devicesDoc(me: device))
        case ("devices", "GET"):
            return ok(["id": device, "_links": [rel("push-registration"): ["href": "/devices/current/push"]]])
        case ("devices", "PUT"):
            pushTokens.append(body["token"] as? String ?? "")
            return reply(204)
        case ("devices", _):
            devices.removeAll { $0.id == path[1] }
            tokens = tokens.filter { $0.value != path[1] }
            return reply(204)
        case ("purchases", _):
            entitled = true
            return ok(accountDoc())
        default: break
        }
        guard entitled else { return Self.problem(403, "not_entitled") }
        switch (path.first ?? "", method) {
        case ("log", "POST"): return push(device, query, body)
        case ("log", _): return pull(query)
        case ("snapshot-parts", "PUT"):
            parts[path[1], default: [:]][Int(path[2])!] = request.body?.toNSData() ?? Data()
            return reply(204)
        case ("snapshot-parts", _):
            guard let bytes = snapshot?.parts[Int(path[2])!] else { return Self.problem(404, "not_found") }
            return SyncReply.Answered(status: 200, headers: [:], body: BytesKt.bytesOf(data: bytes))
        case ("snapshots", "POST"): return storeSnapshot(device, query, body)
        case ("snapshots", _): return snapshot.map { ok(snapshotDoc($0)) } ?? Self.problem(404, "not_found")
        case ("lease", "PUT"): return takeLease(device, body, request.ifMatch)
        case ("lease", _): return releaseLease(request.ifMatch)
        default: return Self.problem(404, "not_found")
        }
    }

    // MARK: Documents

    private func rel(_ name: String) -> String { SyncRelations.shared.BASE + name }

    private func rootDoc(signedIn: Bool) -> [String: Any] {
        var links: [String: Any] = [
            "curies": [["name": "sync", "href": SyncRelations.shared.BASE + "{rel}", "templated": true]],
            "sync:sign-in-codes": ["href": "/sign-in-codes"], "sync:tokens": ["href": "/tokens"],
        ]
        if signedIn { links["sync:account"] = ["href": "/account"] }
        return ["_links": links]
    }

    private func accountDoc() -> [String: Any] {
        var links: [String: Any] = [
            "self": ["href": "account"], rel("devices"): ["href": "devices"],
            rel("current-device"): ["href": "devices/current"], rel("current-token"): ["href": "tokens/current"],
            rel("deletion-request"): ["href": "account/deletion-request"],
        ]
        if !entitled { links[rel("purchases")] = ["href": "purchases"] }
        if entitled {
            links[rel("log")] = ["href": "log{?after,anchor_seq,anchor_id,limit}", "templated": true]
            links[rel("snapshots")] = ["href": "snapshots{?anchor_seq,anchor_id}", "templated": true]
            links[rel("snapshot-part")] = ["href": "snapshot-parts/{snapshot_id}/{part_no}", "templated": true]
            links[rel("lease")] = ["href": "lease"]
            if let snapshot { links[rel("latest-snapshot")] = ["href": "snapshots/\(snapshot.id)"] }
        }
        var doc: [String: Any] = [
            "id": Self.accountId, "entitlement": entitled ? "lifetime" : "none", "has_record": hasRecord,
            "latest_seq": latestSeq, "_links": links,
        ]
        if let due = deletionDueAt {
            doc["_embedded"] = [rel("deletion-request"): ["due_at": SyncInstants.shared.format(ms: due)]]
        }
        return doc
    }

    private func token(_ body: [String: Any]) -> SyncReply {
        guard body["code"] as? String == Self.code else { return Self.problem(400, "bad_code") }
        let device = body["device"] as! [String: Any]
        let id = device["id"] as! String
        devices.removeAll { $0.id == id }
        devices.append((id, device["platform"] as? String ?? "", device["model"] as? String ?? ""))
        tokenCount += 1
        tokens["token-\(tokenCount)"] = id
        return reply(201, [
            "token": "token-\(tokenCount)", "_links": [rel("account"): ["href": "/account"]],
            "_embedded": [rel("account"): accountDoc()],
        ])
    }

    private func devicesDoc(me: String) -> [String: Any] {
        let docs = devices.map { device -> [String: Any] in
            var doc: [String: Any] = [
                "id": device.id, "platform": device.platform, "model": device.model, "current": device.id == me,
                "last_active_at": SyncInstants.shared.format(ms: nowMs),
            ]
            if device.id != me { doc["_links"] = [rel("remove"): ["href": "/devices/\(device.id)"]] }
            return doc
        }
        return ["_embedded": [rel("devices"): docs]]
    }

    private func snapshotDoc(_ held: Snapshot) -> [String: Any] {
        [
            "snapshot_id": held.id, "through_seq": held.throughSeq, "record_schema_version": held.schema,
            "part_count": held.parts.count, "size_bytes": held.size, "device_id": held.deviceId,
            "_links": [rel("snapshot-part"): ["href": "/snapshot-parts/\(held.id)/{part_no}", "templated": true]],
        ]
    }

    // MARK: The log

    /// The restore check: an anchor names an entry or snapshot the server holds at that seq. Nil when
    /// the request carries none.
    private func anchorHolds(_ query: [String: String]) -> Bool? {
        guard let seq = query["anchor_seq"].flatMap(Int64.init) else { return nil }
        guard let id = query["anchor_id"] else { return false }
        return log.contains { $0.seq == seq && $0.id == id } || snapshotIds[id] == seq
    }

    private func refusedAnchor(_ query: [String: String]) -> SyncReply? {
        switch anchorHolds(query) {
        case nil: hasRecord ? Self.problem(409, "account_has_record") : nil
        case false?: Self.problem(409, "log_diverged")
        case true?: nil
        }
    }

    private func push(_ device: String, _ query: [String: String], _ body: [String: Any]) -> SyncReply {
        if let refused = refusedAnchor(query) { return refused }
        var seqs: [[String: Any]] = []
        for entry in body["entries"] as! [[String: Any]] {
            let id = entry["entry_id"] as! String
            if let held = log.first(where: { $0.id == id }) {
                seqs.append(["entry_id": id, "seq": held.seq])
                continue
            }
            let seq = latestSeq + 1
            log.append(Entry(
                seq: seq, id: id, deviceId: device, schema: entry["record_schema_version"] as! Int,
                changeSet: entry["change_set"] as! String
            ))
            seqs.append(["entry_id": id, "seq": seq])
        }
        var doc: [String: Any] = ["entries": seqs, "latest_seq": latestSeq]
        if latestSeq - (snapshot?.throughSeq ?? 0) >= snapshotEvery {
            doc["_links"] = [rel("snapshot-due"): ["href": "/snapshots{?anchor_seq,anchor_id}", "templated": true]]
        }
        return ok(doc)
    }

    private func pull(_ query: [String: String]) -> SyncReply {
        if anchorHolds(query) == false { return Self.problem(409, "log_diverged") }
        let after = query["after"].flatMap(Int64.init) ?? 0
        if after < trimmedThrough { return Self.problem(410, "log_trimmed") }
        let page = log.filter { $0.seq > after }.prefix(pageSize)
        let entries = page.map {
            [
                "seq": $0.seq, "entry_id": $0.id, "device_id": $0.deviceId, "record_schema_version": $0.schema,
                "change_set": $0.changeSet,
            ] as [String: Any]
        }
        var doc: [String: Any] = ["latest_seq": latestSeq, "_embedded": [rel("entries"): entries]]
        if let last = page.last, last.seq < latestSeq {
            doc["_links"] = ["next": ["href": "/log?after=\(last.seq){&anchor_seq,anchor_id}", "templated": true]]
        }
        return ok(doc)
    }

    private func storeSnapshot(_ device: String, _ query: [String: String], _ body: [String: Any]) -> SyncReply {
        if let refused = refusedAnchor(query) { return refused }
        let id = body["snapshot_id"] as! String
        let sent = parts[id] ?? [:]
        guard sent.count == body["part_count"] as! Int else { return Self.problem(409, "upload_incomplete") }
        let throughSeq = (body["through_seq"] as! NSNumber).int64Value
        snapshotIds[id] = throughSeq
        snapshot = Snapshot(
            id: id, throughSeq: throughSeq, schema: body["record_schema_version"] as! Int,
            size: (body["size_bytes"] as! NSNumber).int64Value, deviceId: device, parts: sent
        )
        return reply(201)
    }

    // MARK: The lease

    private func takeLease(_ device: String, _ body: [String: Any], _ ifMatch: String?) -> SyncReply {
        if let held = lease, held.deviceId != device, ifMatch != "\"\(held.sessionId)\"" {
            return reply(409, [
                "code": "lease_held",
                "held": ["session_id": held.sessionId, "device_id": held.deviceId, "expires_at": held.expiresAt],
            ])
        }
        let granted = Lease(
            sessionId: body["session_id"] as! String, deviceId: device, expiresAt: body["expires_at"] as! String
        )
        lease = granted
        return reply(
            200, ["session_id": granted.sessionId, "device_id": granted.deviceId, "expires_at": granted.expiresAt],
            headers: ["etag": "\"\(granted.sessionId)\""]
        )
    }

    private func releaseLease(_ ifMatch: String?) -> SyncReply {
        guard let held = lease else { return reply(204) }
        guard ifMatch == "\"\(held.sessionId)\"" else { return Self.problem(412, "lease_changed") }
        lease = nil
        return reply(204)
    }

    // MARK: Plumbing

    private func ok(_ doc: [String: Any]) -> SyncReply { reply(200, doc) }

    private func reply(_ status: Int, _ doc: [String: Any]? = nil, headers: [String: String] = [:]) -> SyncReply {
        SyncReply.Answered(
            status: Int32(status), headers: headers, body: BytesKt.bytesOf(data: doc.map(Self.data) ?? Data())
        )
    }

    private static func data(_ doc: [String: Any]) -> Data { try! JSONSerialization.data(withJSONObject: doc) }

    /// A refusal, with a message in its own language or a `Retry-After` when a test plants one.
    static func problem(
        _ status: Int, _ code: String, message: ServerMessage? = nil, retryAfter: Int? = nil
    ) -> SyncReply {
        var body = ["code": code]
        body["detail"] = message?.text
        var headers: [String: String] = [:]
        headers["content-language"] = message?.language
        headers["retry-after"] = retryAfter.map(String.init)
        return SyncReply.Answered(status: Int32(status), headers: headers, body: BytesKt.bytesOf(data: data(body)))
    }
}

// swiftlint:enable force_cast force_try
