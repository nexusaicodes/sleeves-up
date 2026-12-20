import Shared
import XCTest
@testable import SleevesUp

/// Two devices on one account, through one fake server: what each ends up holding, as Android's
/// `SyncDevicesTest` asks of the same rules.
@MainActor
final class SyncDevicesTests: XCTestCase {

    // 2026-06-15 09:00 UTC, and an hour.
    private let nine: Int64 = 1_781_514_000_000
    private let hour: Int64 = 3_600_000
    private var server: FakeSyncServer!

    override func setUp() async throws {
        server = FakeSyncServer()
    }

    private func device(_ name: String, at nowMs: Int64, zone: String = "UTC") throws -> SyncDevice {
        let device = try SyncDevice(name, server: server, nowMs: nowMs, zone: TimeZone(identifier: zone)!)
        try device.turnOn()
        return device
    }

    func testASessionClosedOnOneDeviceArrivesOnTheOtherStillTheFirstDevices() async throws {
        let a = try device("a", at: nine)
        let b = try device("b", at: nine + hour)
        let s = try a.checkIn()
        try a.sessions.checkOut(closedBy: .inApp, at: nine + hour)

        let round = await a.runner.sync()
        XCTAssertEqual(round, .synced)
        let round2 = await b.runner.sync()
        XCTAssertEqual(round2, .synced)

        let arrived = try XCTUnwrap(b.session(s.uuid))
        XCTAssertEqual(arrived.startedAt, nine)
        XCTAssertEqual(arrived.duration, hour)
        XCTAssertEqual(arrived.closedBy, ClosedBy.inApp.storedValue)
        XCTAssertEqual(try b.store.synced().sessions.first { $0.uuid == s.uuid }?.startedOn, a.deviceId)
    }

    func testTheServerHoldsTheRecordAsTheCodecWroteIt() async throws {
        let a = try device("a", at: nine)
        try a.renameHabit("Morning run")
        await a.runner.sync()

        let stored = server.batches.compactMap { SyncCodec.shared.decode(text: $0) as? SyncCodecDecodedRecord }
        XCTAssertEqual(stored.count, server.batches.count)
        let habit = try XCTUnwrap(stored.flatMap(\.record.habits).first)
        XCTAssertEqual(habit.name, "Morning run")
        XCTAssertEqual(habit.uuid, try a.habitUuid())
    }

    func testAFirstDeviceThatFindsARecordOnceItHasPaidMergesIntoIt() async throws {
        let b = try SyncDevice("b", server: server, nowMs: nine)
        b.store.setToken(FakeSyncServer.token)
        let signedIn = SyncSetup.shared.next(
            progress: SetupProgress(step: .code, email: "a@b.c", accountHasRecord: false),
            event: SetupEventSignedIn(entitled: false, accountHasRecord: false)
        )
        XCTAssertEqual(signedIn.step, .purchase)
        let before = await b.runner.accountHasRecord()
        XCTAssertEqual(before, false)
        // While b pays, a sets up and pushes the account's first record.
        let a = try device("a", at: nine)
        _ = try a.checkIn()
        await a.runner.sync()

        let asked = await b.runner.accountHasRecord()
        let found = try XCTUnwrap(asked)

        XCTAssertTrue(found)
        let next = SyncSetup.shared.next(progress: signedIn, event: SetupEventEntitled(accountHasRecord: found))
        XCTAssertEqual(next.step, .mergePreview)
    }

    func testAnOpenSessionArrivesOpenInItsOwnZone() async throws {
        let a = try device("a", at: nine, zone: "Asia/Kolkata")
        let b = try device("b", at: nine + hour)
        let s = try a.checkIn()
        await a.runner.sync()

        await b.runner.sync()

        let arrived = try XCTUnwrap(b.session(s.uuid))
        XCTAssertNil(arrived.stoppedAt)
        XCTAssertEqual(arrived.id.flatMap(b.zones.zone(of:)), TimeZone(identifier: "Asia/Kolkata"))
        XCTAssertEqual(b.sessions.openSession?.uuid, s.uuid, "the screen shows it running")
        XCTAssertTrue(b.applied.last?.opened == true)
    }

    func testTwoCheckInsMadeApartHandTheEarlierOverToTheLaterOnBothDevices() async throws {
        let a = try device("a", at: nine)
        let b = try device("b", at: nine + hour)
        // Each checks in while the server was out of reach of both: A at nine, B an hour later.
        let first = try a.checkIn()
        let second = try b.checkIn()

        await a.runner.sync()
        await b.runner.sync()
        await a.runner.sync()

        for device in [a, b] {
            let handedOver = try XCTUnwrap(device.session(first.uuid))
            XCTAssertEqual(handedOver.closedBy, ClosedBy.handover.storedValue)
            XCTAssertEqual(handedOver.stoppedAt, second.startedAt)
            XCTAssertNil(device.session(second.uuid)?.stoppedAt)
        }
        XCTAssertTrue(a.applied.contains { $0.closed && $0.opened })
    }

    func testTheDeviceThatCheckedInKeepsItsCloseOverOneMadeElsewhere() async throws {
        let a = try device("a", at: nine)
        let b = try device("b", at: nine)
        let s = try a.checkIn()
        await a.runner.sync()
        await b.runner.sync()
        // B closes through the server; A, offline, closes later on its own.
        try b.sessions.closeSynced(uuid: s.uuid, at: nine + hour, closedBy: .inApp)
        await b.runner.sync()
        try a.sessions.checkOut(closedBy: .widget, at: nine + 2 * hour)

        await a.runner.sync()
        await b.runner.sync()

        for device in [a, b] {
            let kept = try XCTUnwrap(device.session(s.uuid))
            XCTAssertEqual(kept.closedBy, ClosedBy.widget.storedValue)
            XCTAssertEqual(kept.stoppedAt, nine + 2 * hour)
            XCTAssertEqual(kept.duration, 2 * hour)
        }
    }

    func testAHabitsNameAndReminderTimeFollowTheLatestEdit() async throws {
        let a = try device("a", at: nine)
        let b = try device("b", at: nine + hour)
        await a.runner.sync()
        await b.runner.sync()
        // A's habit, arrived on B, edited there.
        let habit = try a.habitUuid()
        try b.renameHabit("Piano", uuid: habit)
        b.settings.setMinute(7 * 60, for: habit)
        await b.runner.sync()

        await a.runner.sync()

        XCTAssertEqual(try a.habitName(habit), "Piano")
        XCTAssertEqual(a.settings.minute(habit), 7 * 60)
        XCTAssertTrue(a.applied.last?.habitsChanged == true)
    }

    func testAJoiningDevicesUnusedSeedHabitBecomesTheAccountsHabit() async throws {
        let a = try device("a", at: nine)
        let habit = try a.habitUuid()
        try a.renameHabit("Gym")
        a.settings.setMinute(7 * 60, for: habit)
        _ = try a.checkIn()
        try a.sessions.checkOut(closedBy: .inApp, at: nine + hour)
        await a.runner.sync()
        let b = try device("b", at: nine + hour)

        let preview = await b.runner.preview()
        XCTAssertEqual(preview, SyncRunner.Preview(newSessions: 1, newHabits: 0))
        let joined = await b.runner.join()
        await b.runner.sync()

        XCTAssertEqual(joined, .synced)
        XCTAssertEqual(try b.habitUuids(), [habit])
        XCTAssertEqual(try b.habitName(), "Gym")
        XCTAssertEqual(b.settings.minute(habit), 7 * 60)
        XCTAssertEqual(try b.sessions.allSessions().map(\.habitId), [RecordDatabase.seedHabitId])
        await a.runner.sync()
        XCTAssertEqual(try a.habitUuids(), [habit])
    }

    func testAJoiningDevicesSeedHabitWithASessionJoinsAsAHabitOfItsOwn() async throws {
        let a = try device("a", at: nine)
        await a.runner.sync()
        let b = try device("b", at: nine + hour)
        _ = try b.checkIn()
        try b.sessions.checkOut(closedBy: .inApp, at: nine + 2 * hour)

        let joined = await b.runner.join()
        await b.runner.sync()

        XCTAssertEqual(joined, .synced)
        XCTAssertEqual(Set(try b.habitUuids()), [try a.habitUuid(), try b.habitUuid()])
    }

    func testSyncingAgainChangesNothingAndPushesNothing() async throws {
        let a = try device("a", at: nine)
        _ = try a.checkIn()
        await a.runner.sync()
        let pushed = server.batches.count
        let appliedBefore = a.applied.count

        await a.runner.sync()

        XCTAssertEqual(server.batches.count, pushed)
        XCTAssertEqual(a.applied.count, appliedBefore, "nothing written, so nothing to follow up")
    }

    func testARecordOverManyPagesIsPulledWhole() async throws {
        server.pageSize = 1
        let a = try device("a", at: nine)
        let b = try device("b", at: nine)
        for index in 0..<3 {
            _ = try a.checkIn()
            try a.sessions.checkOut(closedBy: .inApp, at: nine + Int64(index) + 1)
            await a.runner.sync()
        }

        await b.runner.sync()

        XCTAssertEqual(try b.sessions.allSessions().count, 3)
    }

    func testSyncIsOffUntilSetupFinishesAndAnUnreachableServerChangesNothingHere() async throws {
        let a = try SyncDevice("a", server: server, nowMs: nine)
        a.store.setToken(FakeSyncServer.token)
        let round = await a.runner.sync()
        XCTAssertEqual(round, .off)

        try a.turnOn()
        server.reachable = false
        _ = try a.checkIn()
        let round2 = await a.runner.sync()
        XCTAssertEqual(round2, .unreachable(.offline))
        XCTAssertTrue(server.batches.isEmpty)
    }

    func testAnEditMadeElsewhereSurvivesTheNextDeviceToSync() async throws {
        let a = try device("a", at: nine)
        let b = try device("b", at: nine + hour)
        await a.runner.sync()
        await b.runner.sync()
        await a.runner.sync()
        let habit = try a.habitUuid()

        b.nowMs = nine + 2 * hour
        try b.renameHabit("Piano", uuid: habit)
        await b.runner.sync()
        // Later than the rename: a stale copy read as an edit now would win the merge.
        a.nowMs = nine + 3 * hour
        await a.runner.sync()
        await b.runner.sync()

        XCTAssertEqual(try a.habitName(habit), "Piano")
        XCTAssertEqual(try b.habitName(habit), "Piano")
    }

    func testABatchThatIsNotARecordIsSkippedAndTheRestStillArrives() async throws {
        let a = try device("a", at: nine)
        server.batches.append("not a record")
        _ = try a.checkIn()
        let round = await a.runner.sync()
        XCTAssertEqual(round, .synced)

        let b = try device("b", at: nine)
        let round2 = await b.runner.sync()
        XCTAssertEqual(round2, .synced)
        XCTAssertEqual(try b.sessions.allSessions().count, 1)
    }

    /// Nothing is restored: both devices owe the setup page, as archiving the last habit does locally.
    func testTwoDevicesArchivingEveryHabitBetweenThemApartLeaveNoneActive() async throws {
        let a = try device("a", at: nine)
        let b = try device("b", at: nine + hour)
        await a.runner.sync()
        await b.runner.sync()
        await a.runner.sync()
        XCTAssertEqual(try a.habitUuids().count, 2)

        // Both archives come after either habit was made: edits merge by each device's own clock.
        a.nowMs = nine + 2 * hour
        b.nowMs = nine + 2 * hour
        try a.archiveHabit(try b.habitUuid())
        try b.archiveHabit(try a.habitUuid())
        await a.runner.sync()
        await b.runner.sync()
        await a.runner.sync()

        XCTAssertEqual(try a.activeHabitUuids(), [])
        XCTAssertEqual(try b.activeHabitUuids(), [])
    }

    func testASessionCheckedInOfflineTakesTheLeaseOnceTheServerAnswers() async throws {
        let a = try device("a", at: nine)
        server.reachable = false
        let s = try a.checkIn()
        let offline = await a.runner.sync()
        XCTAssertEqual(offline, .unreachable(.offline))

        server.reachable = true
        await a.runner.sync()
        XCTAssertEqual(server.lease?.sessionUuid, s.uuid)
        XCTAssertEqual(server.lease?.holder, a.deviceId)

        let asked = server.leaseRequests
        await a.runner.sync()
        XCTAssertEqual(server.leaseRequests, asked)
    }

    func testARevokedTokenTurnsSyncOffHere() async throws {
        let a = try device("a", at: nine)
        server.revoked = true
        let round = await a.runner.sync()
        XCTAssertEqual(round, .signedOut)
        XCTAssertFalse(try a.store.isOn())
    }

    func testAJoinTheServerCannotAnswerAdoptsNothing() async throws {
        let a = try device("a", at: nine)
        await a.runner.sync()
        let b = try device("b", at: nine + hour)
        let seed = try b.habitUuid()
        server.reachable = false

        let joined = await b.runner.join()
        XCTAssertEqual(joined, .unreachable(.offline))
        XCTAssertEqual(try b.habitUuids(), [seed])
    }

    func testALongHistoryPushesInBatchesTheServerTakesAndArrivesWhole() async throws {
        let a = try device("a", at: nine)
        for index in 0..<1_500 {
            _ = try a.checkIn()
            try a.sessions.checkOut(closedBy: .inApp, at: nine + Int64(index) + 1)
        }
        let round = await a.runner.sync()
        XCTAssertEqual(round, .synced)
        XCTAssertGreaterThan(server.batches.count, 1)
        XCTAssertTrue(server.batches.allSatisfy {
            SyncCodec.shared.escapedSize(text: $0) <= Int(SyncCodec.shared.MAX_BATCH_BYTES)
        })

        let b = try device("b", at: nine)
        await b.runner.sync()
        XCTAssertEqual(try b.sessions.allSessions().count, 1_500)
    }

    func testOnceSyncIsOnASetupCanNoLongerBeAbandoned() async throws {
        let a = try device("a", at: nine)
        let s = try a.checkIn()
        await a.runner.sync()

        let abandoned = await a.runner.abandonSetup()

        XCTAssertFalse(abandoned)
        XCTAssertTrue(try a.store.isOn())
        XCTAssertEqual(server.lease?.sessionUuid, s.uuid)
    }

    func testAbandoningAnUnfinishedSetupSignsOutHereAndOnTheServer() async throws {
        let a = try SyncDevice("a", server: server, nowMs: nine)
        a.store.setToken(FakeSyncServer.token)

        let abandoned = await a.runner.abandonSetup()

        XCTAssertTrue(abandoned)
        XCTAssertNil(a.store.token)
        XCTAssertEqual(server.signOuts, 1)
    }

    func testARoundKeepsWhenItSyncedOrWhyItFailedUntilTheNextOneSyncs() async throws {
        let a = try device("a", at: nine)
        await a.runner.sync()
        XCTAssertEqual(a.runner.status()?.lastSyncedAt, nine)

        server.reachable = false
        server.unreachableAs = .server
        _ = try a.checkIn()
        await a.runner.sync()
        let failed = try XCTUnwrap(a.runner.status())
        XCTAssertEqual(failed.problem, .unreachable(.server))
        XCTAssertEqual(failed.lastSyncedAt, nine)
        XCTAssertTrue(failed.owesPush)

        server.reachable = true
        await a.runner.sync()
        let recovered = try XCTUnwrap(a.runner.status())
        XCTAssertNil(recovered.problem)
        XCTAssertFalse(recovered.owesPush)
    }
}
