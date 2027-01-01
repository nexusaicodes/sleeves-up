import Foundation
import GRDB
import Shared
import XCTest
@testable import SleevesUp

/// The store as a test sets it: what it sells and what this Apple Account holds.
@MainActor
final class FakePurchases: SyncPurchases {
    var bought = Bought.cancelled
    var ownedProof: String?
    var unfinishedProof: String?
    var priced: String? = "$9.99"
    var refund = RefundRequest.cancelled
    private(set) var finished: [String] = []
    /// The account each purchase was tied to, in order; nil for one bought signed out.
    private(set) var ties: [String?] = []
    private var heard: (@MainActor (String) async -> Void)?

    func price() async -> String? { priced }
    func buy(accountId: String?) async -> Bought {
        ties.append(accountId)
        if case let .purchased(proof) = bought { ownedProof = proof }
        return bought
    }
    func requestRefund() async -> RefundRequest { refund }
    func owned() async -> String? { ownedProof }
    func unfinished() async -> String? { unfinishedProof }
    func finish(_ proof: String) async {
        finished.append(proof)
        if unfinishedProof == proof { unfinishedProof = nil }
    }
    func listen(_ onPurchase: @escaping @MainActor (String) async -> Void) { heard = onPurchase }
    /// A purchase completed outside `buy`.
    func complete(_ proof: String) async { await heard?(proof) }
}

/// One install talking to `server`: the app's own stores over a record in memory, and the real
/// `AppSync` over them.
@MainActor
final class SyncDevice {
    let server: FakeSyncServer
    let stores: RecordStores
    let habits: HabitStore
    let sessions: SessionStore
    let purchases = FakePurchases()
    let center = FakeNotificationCenter()
    let sync: AppSync
    private(set) var applied = 0

    var runner: SyncRunner { sync.runner }
    var model: SyncModel { sync.model }

    init(
        _ server: FakeSyncServer, clock: TestClock, serverWaitMs: Int64 = 200,
        tick: @escaping () async -> Void = { try? await Task.sleep(for: .seconds(60)) }
    ) throws {
        self.server = server
        stores = try RecordStores.inMemory(now: clock.now)
        let habits = HabitStore(stores: stores, now: clock.now)
        try habits.reload()
        let sessions = SessionStore(
            stores: stores, now: clock.now, zone: clock.zoneNow, habitId: habits.active.first?.id
        )
        self.habits = habits
        self.sessions = sessions
        sync = AppSync(
            transport: FakeSyncServer.Transport(server: server), rootURL: FakeSyncServer.root, stores: stores,
            purchases: purchases, refusals: RefusalNotices(center: center), deviceModel: "Test iPhone", now: clock.now,
            zone: clock.zoneNow, serverWaitMs: serverWaitMs, tick: tick
        )
        // As the app's own refresh.
        sync.onApplied = { [weak self] in
            self?.applied += 1
            try? sessions.refresh()
            try? habits.reload()
            if let id = habits.selected?.id { try? sessions.show(habitId: id) }
        }
    }

    /// Signs in and sets sync up, joining the account when it holds a record.
    func turnOn(file: StaticString = #filePath, line: UInt = #line) async {
        await model.onAppear()
        await model.submitEmail("a@example.com")
        await model.submitCode(FakeSyncServer.code)
        if model.step == .mergePreview { await model.confirmMerge() }
        XCTAssertEqual(model.step, .done, "\(String(describing: model.problem))", file: file, line: line)
    }

    @discardableResult
    func round() async -> RoundOutcome { await runner.round() }

    func all() throws -> [SleevesUp.StoredSession] { try stores.database.read(Sessions.all) }

    func events(of habitId: String, on day: String) throws -> [NudgeEventRow] {
        try stores.database.read { try Nudges.events($0, habitId: habitId, day: day) }
    }

    func outboxCount() throws -> Int {
        try stores.database.read { try Int.fetchOne($0, sql: "SELECT COUNT(*) FROM outbox") ?? 0 }
    }
}
