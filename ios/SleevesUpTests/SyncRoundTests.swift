import GRDB
import Shared
import XCTest
@testable import SleevesUp

/// Two installs and one account, through the app's own stores: setup, joining, and what a round moves.
@MainActor
final class SyncRoundTests: XCTestCase {

    // 2026-06-15 09:00 UTC.
    private let clock = TestClock(1_781_514_000_000)
    private let hour: Int64 = 3_600_000
    private var server: FakeSyncServer!
    private var phone: SyncDevice!
    private var tablet: SyncDevice!

    override func setUp() async throws {
        server = FakeSyncServer(nowMs: clock.nowMs)
        phone = try SyncDevice(server, clock: clock)
        tablet = try SyncDevice(server, clock: clock)
    }

    private func session(on device: SyncDevice) throws {
        XCTAssertEqual(try device.sessions.checkIn(), .opened)
        clock.nowMs += hour
        _ = try device.sessions.checkOut()
    }

    func testTheFirstDeviceUploadsItsRecordAsTheAccountsSnapshot() async throws {
        try session(on: phone)
        await phone.turnOn()

        XCTAssertNotNil(server.snapshot)
        XCTAssertTrue(server.log.isEmpty)
        XCTAssertEqual(try phone.outboxCount(), 0)
    }

    // MARK: Writes made while the first upload is on its way

    /// A session checked in and out, and the seed habit renamed.
    private func useTheApp(_ device: SyncDevice) {
        do {
            clock.nowMs += 60_000
            try session(on: device)
            assertSaved(try device.habits.rename(try device.habits.id(nil), to: "Guitar"))
        } catch {
            XCTFail("\(error)")
        }
    }

    private func assertASecondDeviceMatchesThePhone() async throws {
        server.comeBack()
        XCTAssertEqual(try phone.outboxCount(), 0)
        await tablet.turnOn()
        XCTAssertEqual(try phone.all().count, 1)
        XCTAssertEqual(try tablet.all(), try phone.all())
        XCTAssertEqual(tablet.habits.active.map(\.name), ["Guitar"])
        XCTAssertEqual(tablet.habits.active.map(\.id), phone.habits.active.map(\.id))
    }

    func testWhatIsWrittenWhileTheFirstSnapshotUploadsReachesTheAccount() async throws {
        var written = false
        server.intercept = { [self] request in
            if !written, request.url.contains("/snapshot-parts/") {
                written = true
                useTheApp(phone)
            }
            return nil
        }
        await phone.turnOn()
        try await assertASecondDeviceMatchesThePhone()
    }

    func testWhatIsWrittenWhileARecordTooLargeForASnapshotIsPushedReachesTheAccount() async throws {
        var written = false
        server.intercept = { [self] request in
            if request.method == "POST", request.url.hasSuffix("/snapshots") {
                return FakeSyncServer.problem(413, "too_large")
            }
            if !written, request.method == "POST", request.url.contains("/log") {
                written = true
                useTheApp(phone)
            }
            return nil
        }
        await phone.turnOn()
        try await assertASecondDeviceMatchesThePhone()
    }

    func testWhatIsWrittenDuringAnUploadWhoseAnswerWasLostReachesTheAccount() async throws {
        var written = false
        server.intercept = { [self] request in
            if !written, request.url.contains("/snapshot-parts/") {
                written = true
                useTheApp(phone)
            }
            guard request.method == "POST", request.url.hasSuffix("/snapshots") else { return nil }
            _ = server.answer(request)
            return SyncReply.Unanswered(why: .timeout)
        }
        await phone.model.onAppear()
        await phone.model.submitEmail("a@example.com")
        await phone.model.submitCode(FakeSyncServer.code)
        XCTAssertNotEqual(phone.model.step, .done)
        XCTAssertNotNil(server.snapshot)
        server.comeBack()

        _ = await phone.sync.account.refresh()
        guard case let .ready(plan) = try await phone.sync.account.prepareJoin() else { return XCTFail("no download") }
        _ = try await phone.sync.account.join(plan)
        try await assertASecondDeviceMatchesThePhone()
    }

    func testAWriteMadeOnceSyncIsOnReachesTheOtherDevice() async throws {
        await phone.turnOn()
        assertSaved(try phone.habits.rename(try phone.habits.id(nil), to: "Gym"))
        await phone.round()
        await tablet.turnOn()
        XCTAssertEqual(tablet.habits.active.map(\.name), ["Gym"], "the unused seed habit became the account's")
        XCTAssertEqual(tablet.habits.active.map(\.id), phone.habits.active.map(\.id))

        try session(on: phone)
        XCTAssertGreaterThan(try phone.outboxCount(), 0)
        await phone.round()
        XCTAssertEqual(try phone.outboxCount(), 0)
        await tablet.round()

        XCTAssertEqual(try tablet.all(), try phone.all(), "whole rows, the first device's stamps included")
    }

    func testAJoiningDeviceMergesItsOwnSessions() async throws {
        assertSaved(try phone.habits.rename(try phone.habits.id(nil), to: "Gym"))
        try session(on: phone)
        await phone.turnOn()
        assertSaved(try tablet.habits.rename(try tablet.habits.id(nil), to: "Reading"))
        try session(on: tablet)

        await tablet.model.onAppear()
        await tablet.model.submitEmail("a@example.com")
        await tablet.model.submitCode(FakeSyncServer.code)
        XCTAssertEqual(tablet.model.step, .mergePreview)
        XCTAssertEqual(tablet.model.preview, JoinPreview(newSessions: 1, newHabits: 1))
        XCTAssertEqual(try tablet.all().count, 1, "nothing is applied before Merge")
        await tablet.model.confirmMerge()
        await phone.round()

        for device in [phone!, tablet!] {
            XCTAssertEqual(Set(device.habits.active.map(\.name)), ["Gym", "Reading"])
            XCTAssertEqual(try device.all().count, 2)
        }
        XCTAssertEqual(Set(tablet.habits.active.map(\.reminderMinute)).count, 2, "no two ring at one minute")
    }

    func testAnOpenSessionArrivesOpenInItsOwnZone() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        clock.zone = TimeZone(identifier: "Asia/Kolkata")!
        XCTAssertEqual(try phone.sessions.checkIn(), .opened)
        await phone.round()
        clock.zone = TimeZone(identifier: "America/New_York")!
        await tablet.round()

        XCTAssertEqual(tablet.sessions.openSession?.timeZone, "Asia/Kolkata")
        XCTAssertEqual(tablet.sessions.openSession?.id, phone.sessions.openSession?.id)
    }

    func testTwoCheckInsMadeApartHandTheEarlierOverToTheLater() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        XCTAssertEqual(try phone.sessions.checkIn(), .opened)
        clock.nowMs += hour
        XCTAssertEqual(try tablet.sessions.checkIn(), .opened)
        await phone.round()
        await tablet.round()
        await phone.round()

        for device in [phone!, tablet!] {
            let rows = try device.all()
            XCTAssertEqual(rows.map(\.closedBy), [.handover, nil])
            XCTAssertEqual(rows[0].stoppedAt, rows[1].startedAt)
        }
    }

    func testAPullFollowsEveryPage() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        for _ in 0..<3 { try session(on: phone) }
        await phone.round()
        XCTAssertGreaterThan(server.log.count, 2, "more than one page")
        await tablet.round()
        XCTAssertEqual(try tablet.all(), try phone.all())
    }

    func testAPullBehindTheTrimmedLogCatchesUpFromTheSnapshot() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        server.snapshotEvery = 1
        try session(on: phone)
        await phone.round()
        XCTAssertEqual(server.snapshot?.throughSeq, server.latestSeq, "the snapshot the server asked for")
        server.trimmedThrough = server.latestSeq

        let outcome = await tablet.round()
        XCTAssertEqual(outcome, RoundOutcome.Synced.shared)
        XCTAssertEqual(try tablet.all(), try phone.all())
    }

    /// The server lost its newest entries to a restore: the device meets the account again and sends them.
    func testALogThatDivergedIsRejoinedAndTheRecordSentAgain() async throws {
        await phone.turnOn()
        try session(on: phone)
        await phone.round()
        server.log = []

        await phone.round()
        XCTAssertFalse(server.log.isEmpty, "the round after the rejoin pushes the record again")
        await tablet.turnOn()
        XCTAssertEqual(try tablet.all(), try phone.all())
    }

    /// The restore takes the server back to the phone's snapshot, before the tablet's edit.
    func testARejoinKeepsAnEditNewerThanTheRestoredServersCopy() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        clock.nowMs += 60_000
        assertSaved(try tablet.habits.rename(try XCTUnwrap(tablet.habits.active.first?.id), to: "Guitar"))
        await tablet.round()
        server.log = []

        await tablet.round()
        XCTAssertEqual(tablet.habits.active.map(\.name), ["Guitar"])
        await phone.round()
        XCTAssertEqual(phone.habits.active.map(\.name), ["Guitar"])
    }

    func testAReminderAnsweredOnOneDeviceArrivesOnTheOther() async throws {
        await phone.turnOn()
        await tablet.turnOn()
        let habitId = try phone.habits.id(nil)
        let reminders = HabitReminders(
            stores: phone.stores, plan: try .inMemory(), center: FakeNotificationCenter(), now: clock.now, zone: clock.zoneNow
        )
        try reminders.replan()
        clock.nowMs += hour + 60_000
        try reminders.respond(.skipped, habitId: habitId, ringDay: "2026-06-15", step: 0)
        await phone.round()
        let before = tablet.applied
        await tablet.round()

        let kinds = try tablet.events(of: habitId, on: "2026-06-15").map(\.kind)
        XCTAssertEqual(kinds, [.shown, .skipped])
        XCTAssertGreaterThan(tablet.applied, before, "the other device replans")
    }

    func testAnOpenSessionTakesTheLeaseAndAClosedOneReleasesIt() async throws {
        await phone.turnOn()
        XCTAssertEqual(try phone.sessions.checkIn(), .opened)
        await phone.round()
        XCTAssertEqual(server.lease?.sessionId, phone.sessions.openSession?.id)
        _ = try phone.sessions.checkOut()
        await phone.round()
        XCTAssertNil(server.lease)
    }

    func testAnUnreachableServerKeepsWhatWaitsAndSaysWhy() async throws {
        await phone.turnOn()
        try session(on: phone)
        server.goDown()
        let outcome = await phone.round()
        XCTAssertEqual(outcome, RoundOutcome.Stopped(trouble: .noNetwork))
        XCTAssertGreaterThan(try phone.outboxCount(), 0)
        server.comeBack()
        await phone.round()
        XCTAssertEqual(try phone.outboxCount(), 0)
        XCTAssertNil(phone.stores.device.lastSyncProblem)
    }

    func testASignInTheServerDroppedForgetsTheAccountAndKeepsTheRecord() async throws {
        try session(on: phone)
        await phone.turnOn()
        server.revokeTokens()
        let outcome = await phone.round()
        XCTAssertEqual(outcome, RoundOutcome.SignedOut.shared)
        XCTAssertNil(phone.stores.device.token)
        XCTAssertEqual(phone.stores.device.lastSyncProblem, .signedOut)
        XCTAssertEqual(try phone.all().count, 1)
    }

    /// A refund pauses rounds; the account read at the next launch lifts the pause once it is paid again.
    func testAPauseIsLiftedByTheReadAtLaunch() async throws {
        await phone.turnOn()
        server.entitled = false
        var outcome = await phone.round()
        XCTAssertEqual(outcome, RoundOutcome.Stopped(trouble: .notEntitled))
        server.entitled = true
        outcome = await phone.round()
        XCTAssertEqual(outcome, RoundOutcome.Stopped(trouble: .notEntitled), "a paused round asks nothing")

        await phone.sync.account.readAtLaunch()
        outcome = await phone.round()
        XCTAssertEqual(outcome, RoundOutcome.Synced.shared)
    }

    func testAKeptLinkThatMovedIsFollowedOnceAndReplaced() async throws {
        await phone.turnOn()
        server.intercept = { request in
            request.url.hasSuffix("/account")
                ? SyncReply.Answered(status: 308, headers: ["location": "/account?moved=1"], body: KotlinByteArray(size: 0)) : nil
        }
        let read = await phone.sync.api.account()
        XCTAssertNotNil(read.value)
    }

    func testARecordPacksAndUnpacks() async {
        let text = Data(String(repeating: "one session, ", count: 100_000).utf8)
        let packed = await Gzip.pack(text)
        XCTAssertEqual(packed?.prefix(2), Data([0x1f, 0x8b]))
        let unpacked = await Gzip.unpack(packed ?? Data(), limit: text.count)
        XCTAssertEqual(unpacked, text)
        let past = await Gzip.unpack(packed ?? Data(), limit: 1000)
        XCTAssertNil(past)
        let broken = await Gzip.unpack(Data("not gzip".utf8), limit: 1000)
        XCTAssertNil(broken)
        let cut = await Gzip.unpack((packed ?? Data()).dropLast(20), limit: text.count)
        XCTAssertNil(cut)
    }
}
