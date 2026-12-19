import Foundation
import Shared
import UserNotifications

/// `SessionSync` while sync may be on, as Android's `SyncSessions`: the lease around a check-in and
/// the route of a check-out (the shared `SessionLeases`), then a sync round after each write. Every
/// server call is bounded by `serverWait`, so an unreachable server costs a check-in a few seconds at
/// most, never the check-in itself. A failure of sync's own answers as an unreachable server would.
/// A refusal is said by `SyncRefusals`.
@MainActor
final class SyncSessions: SessionSync {
    private let api: SyncAPI
    private let store: SyncStore
    private let runner: SyncRunner
    private let sessions: SessionStore
    private let refusals: SyncRefusals
    private let now: () -> Date
    private let zone: () -> TimeZone
    private let serverWait: Duration

    init(
        api: SyncAPI, store: SyncStore, runner: SyncRunner, sessions: SessionStore, refusals: SyncRefusals,
        now: @escaping () -> Date = Date.init, zone: @escaping () -> TimeZone = { .current },
        serverWait: Duration = .seconds(5)
    ) {
        self.api = api
        self.store = store
        self.runner = runner
        self.sessions = sessions
        self.refusals = refusals
        self.now = now
        self.zone = zone
        self.serverWait = serverWait
    }

    func beforeCheckIn() async -> String? {
        let uuid = UUID().uuidString.lowercased()
        guard (try? store.isOn()) == true, let token = store.token, let deviceId = try? store.deviceId()
        else { return uuid }
        let nowDate = now()
        let nowMs = Clock.nowMs(nowDate)
        let currentZone = zone()
        let lease = SessionLease(
            sessionUuid: uuid,
            holder: deviceId,
            expiresAt: SessionRules.shared.dayBoundaryFor(
                dateKey: Clock.dateKey(nowDate, in: currentZone), startedAtMs: nowMs, zone: Clock.kotlinZone(currentZone)
            )
        )
        var answer = await askLease(token: token, lease: lease, replacing: nil)
        // A lease whose session this device already knows closed is stale: its release was lost.
        if let held = answer as? SessionLeasesLeaseAnswerHeld, isClosedHere(held.lease.sessionUuid) {
            answer = await askLease(token: token, lease: lease, replacing: held.lease.sessionUuid)
        }
        // Without a grant (the server unreachable) the next round that reaches it claims the lease.
        if answer is SessionLeasesLeaseAnswerFree { try? store.setLeasedSession(uuid) }
        let route = SessionLeases.shared.checkInRoute(answer: answer, deviceId: deviceId, nowMs: nowMs)
        guard !(route is SessionLeasesCheckInRouteOpenElsewhere) else {
            refusals.show(.openElsewhere)
            return nil
        }
        return uuid
    }

    func afterCheckIn(uuid: String, opened: Bool) {
        if opened { refusals.clear() }
        Task {
            guard (try? store.isOn()) == true else { return }
            if !opened, let token = store.token { _ = await api.releaseLease(token: token, sessionUuid: uuid) }
            await runner.sync()
        }
    }

    func beforeCheckOut(_ session: SessionRow, closedBy: ClosedBy) async -> CheckOutPermit {
        guard (try? store.isOn()) == true, let deviceId = try? store.deviceId(),
              let known = (try? store.synced())?.sessions.first(where: { $0.uuid == session.uuid })
        else { return .now }
        // A session the server has never seen was checked in here.
        if known.startedOn == deviceId { return .now }
        let atMs = Clock.nowMs(now())
        let closed = known.doCopy(
            uuid: known.uuid, habitUuid: known.habitUuid, startedAt: known.startedAt, dateKey: known.dateKey,
            zone: known.zone(), startedOn: known.startedOn, stoppedAt: KotlinLong(value: atMs),
            closedBy: closedBy.storedValue, closedOn: deviceId
        )
        let answered = await bounded { await self.runner.pushNow(SyncRecord(sessions: [closed], habits: [])) } ?? false
        // The server revoked this device's token: sync is off, and the record here is all there is.
        if !answered, (try? store.isOn()) != true { return .now }
        // A push with no answer may have landed all the same, and the next round would then close the
        // session after the user was told it could not be. Ask once before refusing.
        var pushed = answered
        if !pushed { pushed = await bounded { await self.runner.serverHolds(closed) } ?? false }
        switch SessionLeases.shared.checkOutRoute(session: known, deviceId: deviceId, serverReachable: pushed) {
        case .local: return .now
        case .throughServer: return .at(atMs)
        default:
            refusals.show(.checkOutOnOtherDevice)
            return .refused
        }
    }

    func afterCheckOut(_ closed: SessionRow) {
        refusals.clear()
        Task {
            guard (try? store.isOn()) == true else { return }
            if let token = store.token { _ = await api.releaseLease(token: token, sessionUuid: closed.uuid) }
            await runner.sync()
        }
    }

    /// A sync round in the background, for an app returning to the foreground.
    func syncSoon() {
        Task { await runner.sync() }
    }

    private func askLease(token: String, lease: SessionLease, replacing: String?) async -> SessionLeasesLeaseAnswer {
        let result = await bounded { await self.api.acquireLease(token: token, lease: lease, replacing: replacing) }
        return SessionLeases.shared.answerOf(reply: result?.value)
    }

    private func isClosedHere(_ sessionUuid: String) -> Bool {
        (try? sessions.allSessions())?.contains { $0.uuid == sessionUuid && $0.stoppedAt != nil } ?? false
    }

    /// `work`'s answer, or nil when it takes longer than `serverWait`, which cancels it. Both sides
    /// of the race run on the main actor, so the first to finish answers and the other is ignored.
    private func bounded<T>(_ work: @escaping @MainActor () async -> T) async -> T? {
        let race = Race<T>()
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            race.continuation = continuation
            let running = Task { @MainActor in race.finish(await work()) }
            Task { @MainActor [serverWait] in
                try? await Task.sleep(for: serverWait)
                running.cancel()
                race.finish(nil)
            }
        }
        return race.value
    }
}

/// One answer for `SyncSessions.bounded`, held on the main actor: the first `finish` answers and
/// resumes the caller, later ones are dropped.
@MainActor
private final class Race<T> {
    var continuation: CheckedContinuation<Void, Never>?
    private(set) var value: T?

    func finish(_ answer: T?) {
        guard let continuation else { return }
        value = answer
        self.continuation = nil
        continuation.resume()
    }
}

/// Says why sync refused a check-in or check-out, as a notification, as Android's `SyncRefusals`:
/// the write it answers is often a widget or Live Activity tap with no screen left to show it, and
/// the answer comes seconds after the gate passed. Each replaces the last under one identifier; a
/// write that goes through takes it away.
final class SyncRefusals {
    enum Refusal {
        case openElsewhere
        case checkOutOnOtherDevice
    }

    /// Frozen: a delivered refusal carries it across an update, and `clear` finds it by it.
    static let identifier = "sync-refusal"

    private let center: NotificationScheduling

    init(center: NotificationScheduling = UNUserNotificationCenter.current()) {
        self.center = center
    }

    func show(_ refusal: Refusal) {
        let content = UNMutableNotificationContent()
        switch refusal {
        case .openElsewhere:
            content.title = String(app: "Not checked in")
            content.body = String(app: "You're checked in on another device. Check out there first.")
        case .checkOutOnOtherDevice:
            content.title = String(app: "Still checked in")
            content.body = String(app: "Can't reach sync. Check out on the device you checked in on, or try again.")
        }
        content.sound = .default
        center.add(UNNotificationRequest(identifier: Self.identifier, content: content, trigger: nil))
    }

    func clear() {
        center.removePending([Self.identifier])
        center.removeDelivered([Self.identifier])
    }
}
