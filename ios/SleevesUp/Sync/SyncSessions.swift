import Foundation
import Shared
import UserNotifications

/// `SessionSync` while sync may be on, as Android's `SyncSessions`: the lease around a check-in (the
/// shared `LeaseRules`), the push-first route of a check-out of a session begun on another device, then
/// a sync round after each write. Every server call is bounded by `serverWait`, so an unreachable
/// server costs a check-in a few seconds at most, never the check-in itself. A failure of sync's own
/// answers as an unreachable server would. A refusal is said by `SyncRefusals`.
@MainActor
final class SyncSessions: SessionSync {
    private static let leaseAttempts = 3
    private static let pushAttempts = 2

    private let api: SyncAPI
    private let store: DeviceStore
    private let local: LocalRecord
    private let runner: SyncRunner
    private let refusals: SyncRefusals
    private let newId: () -> String
    private let now: () -> Date
    private let zone: () -> TimeZone
    private let serverWait: Duration

    init(
        api: SyncAPI, store: DeviceStore, local: LocalRecord, runner: SyncRunner, refusals: SyncRefusals,
        newId: @escaping () -> String, now: @escaping () -> Date = Date.init,
        zone: @escaping () -> TimeZone = { .current }, serverWait: Duration = .seconds(5)
    ) {
        self.api = api
        self.store = store
        self.local = local
        self.runner = runner
        self.refusals = refusals
        self.newId = newId
        self.now = now
        self.zone = zone
        self.serverWait = serverWait
    }

    func beforeCheckIn(newId id: String) async -> String? {
        guard recorded("SyncSessions.isOn", { try local.isOn() }) == true, store.token != nil else { return id }
        let session = Shared.SessionRow(
            id: id, habitId: "", startedAt: Clock.nowMs(now()), endedAt: nil, timeZone: zone().identifier
        )
        let expiresAt = LeaseRules.shared.expiresAt(session: session)
        var ifMatch: String?
        for _ in 0..<Self.leaseAttempts {
            let asked = ifMatch
            switch await bounded({ await self.api.takeLease(sessionId: id, expiresAtMs: expiresAt, ifMatch: asked) }) {
            case .ok:
                store.leaseSessionId = id
                return id
            case nil, .unreachable:
                return id
            case let .refused(problem):
                if problem.code == .signedOut {
                    await recorded("SyncSessions.forgetAccount") { try await runner.forgetAccount(signedOut: true) }
                    return id
                }
                let decision = LeaseRules.shared.onRefusal(
                    problem: problem,
                    heldSessionClosedHere: { [local] held in
                        KotlinBoolean(bool: recorded("SyncSessions.isClosedHere") { try local.isClosed(held) } ?? false)
                    },
                    afterTakeover: ifMatch != nil
                )
                switch decision {
                case is LeaseRulesCheckInDecisionRefuse:
                    refusals.show(.openElsewhere)
                    return nil
                case let takeOver as LeaseRulesCheckInDecisionTakeOver:
                    ifMatch = LeaseRules.shared.etagOf(sessionId: takeOver.held.sessionId)
                case is LeaseRulesCheckInDecisionAskAgain:
                    ifMatch = nil
                default:
                    return id
                }
            }
        }
        return id
    }

    /// A lease taken for a check-in that did not open is released by the round, which sees no open
    /// session of that id.
    func afterCheckIn(opened: Bool) {
        if opened { refusals.clear() }
        runner.requestRound()
    }

    /// A session checked in here, or before sync was set up (no device stamped), closes at once. One
    /// begun on another device closes only once the server has the close, so the two cannot disagree.
    func beforeCheckOut(_ session: StoredSession, closedBy: ClosedBy) async -> CheckOutPermit {
        guard recorded("SyncSessions.isOn", { try local.isOn() }) == true,
              let startedOn = session.startDeviceId, startedOn != store.deviceId
        else { return .now }
        let atMs = max(Clock.nowMs(now()), session.startedAt)
        let close = ChangeSet.of(session: session.closed(by: closedBy, at: atMs, deviceId: store.deviceId))
        let entryId = newId()
        // Sent again under the same entry id, a push whose answer was lost returns the stored seq.
        for _ in 0..<Self.pushAttempts {
            let sent = await bounded { () -> ApiResult<KotlinLong>? in
                await recorded("SyncSessions.pushNow") { try await self.runner.pushNow(entryId: entryId, changeSet: close) }
            }
            // This device's own failure answers as sync being off would.
            if case .some(.none) = sent { return .now }
            guard let answer = sent ?? nil else { continue }
            if answer.isOk { return .at(atMs) }
            if let problem = answer.refusal {
                guard problem.code == .signedOut else { return refuseCheckOut() }
                await recorded("SyncSessions.forgetAccount") { try await runner.forgetAccount(signedOut: true) }
                return .now
            }
        }
        return refuseCheckOut()
    }

    private func refuseCheckOut() -> CheckOutPermit {
        refusals.show(.checkOutOnOtherDevice)
        runner.requestRound()
        return .refused
    }

    func afterCheckOut(_ closed: StoredSession) {
        refusals.clear()
        runner.requestRound()
    }

    /// `work`'s answer, or nil once `serverWait` has passed, `work` then cancelled. Both sides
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
