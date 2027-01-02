import Shared
import XCTest
@testable import SleevesUp

/// Sync's reads and transactions on the record, over the real schema and its triggers: one install's
/// record read as another's entries.
@MainActor
final class LocalRecordTests: XCTestCase {

    private final class Install {
        let stores: RecordStores
        let habits: HabitStore
        let sessions: SessionStore
        let record: LocalRecord

        @MainActor
        init(_ clock: TestClock) throws {
            stores = try RecordStores.inMemory(now: clock.now)
            habits = HabitStore(stores: stores, now: clock.now)
            try habits.reload()
            sessions = SessionStore(
                stores: stores, now: clock.now, zone: clock.zoneNow, habitId: habits.active.first?.id
            )
            record = LocalRecord(writer: stores.writer, now: clock.now)
        }
    }

    // 2026-06-15 09:00 UTC.
    private let clock = TestClock(1_781_514_000_000)
    private let hour: Int64 = 3_600_000
    private var phone: Install!
    private var tablet: Install!

    override func setUp() async throws {
        phone = try Install(clock)
        tablet = try Install(clock)
    }

    private func entryId(_ seq: Int64) -> String { "0197b5e0-0000-7000-8000-00000000000\(seq)" }

    private func anchor(_ seq: Int64) -> Anchor { Anchor(seq: seq, id: entryId(seq)) }

    private func session(on install: Install) throws {
        XCTAssertEqual(try install.sessions.checkIn(), .opened)
        clock.nowMs += hour
        _ = try install.sessions.checkOut()
    }

    /// The phone's whole record as one entry of the log.
    private func phonesRecord(seq: Int64 = 1) async throws -> [IncomingEntry] {
        let entry = IncomingEntry(
            seq: seq, entryId: entryId(seq), deviceId: phone.stores.device.deviceId,
            changeSet: try await phone.record.snapshot()
        )
        return [entry]
    }

    /// The tablet with the phone's record joined.
    private func join(matching: Bool = true) async throws -> AppliedChanges {
        let entries = try await phonesRecord()
        let account = Array(LocalRecord.latestHabits(entries).values)
        let matches = AccountJoin.shared.matches(local: try await tablet.record.habitsForJoin(), account: account)
        XCTAssertEqual(matches.isEmpty, !matching)
        let applied = try await tablet.record.join(
            downloaded: entries, matches: matches, appliedSeq: 1, anchor: anchor(1)
        )
        try tablet.habits.reload()
        try tablet.sessions.show(habitId: try XCTUnwrap(tablet.habits.active.first?.id))
        return applied
    }

    private func all(_ install: Install) throws -> [SleevesUp.StoredSession] {
        try install.stores.database.read(Sessions.all)
    }

    func testStartingQueuesWhatTheUploadLeftOutAndForgettingEmptiesTheOutbox() async throws {
        let sent = try await phone.record.snapshot()
        try session(on: phone)
        var waiting = try await phone.record.outboxEntries()
        XCTAssertTrue(waiting.isEmpty, "sync is off")

        try await phone.record.start(sent: sent, appliedSeq: 4, anchor: anchor(4))

        XCTAssertTrue(try phone.record.isOn())
        let position = try await phone.record.position()
        XCTAssertEqual(position, SyncPosition(appliedSeq: 4, anchor: anchor(4)))
        waiting = try await phone.record.outboxEntries()
        XCTAssertEqual(waiting.count, 1)

        try await phone.record.forget()
        waiting = try await phone.record.outboxEntries()
        XCTAssertTrue(waiting.isEmpty)
        XCTAssertFalse(try phone.record.isOn())
        XCTAssertEqual(try all(phone).count, 1, "the record stays")
    }

    func testConfirmingTakesOnlyWhatWasStoredAndTheAnchorNeverMovesBack() async throws {
        try await phone.record.start(sent: try await phone.record.snapshot(), appliedSeq: 4, anchor: anchor(4))
        try session(on: phone)
        let waiting = try await phone.record.outboxEntries()
        XCTAssertEqual(waiting.count, 2)

        try await phone.record.confirm(ids: [waiting[0].entryId], anchor: anchor(9))
        try await phone.record.confirm(ids: [], anchor: anchor(7))

        let left = try await phone.record.outboxEntries()
        XCTAssertEqual(left.map(\.entryId), [waiting[1].entryId])
        let position = try await phone.record.position()
        XCTAssertEqual(position, SyncPosition(appliedSeq: 4, anchor: anchor(9)))
    }

    func testAJoinedRecordHoldsTheAccountsSessionsAndItsHabitsId() async throws {
        assertSaved(try phone.habits.rename(try phone.habits.id(nil), to: "Gym"))
        try session(on: phone)

        let applied = try await join()

        XCTAssertEqual(try all(tablet), try all(phone))
        XCTAssertEqual(tablet.habits.active.map(\.id), phone.habits.active.map(\.id))
        XCTAssertTrue(applied.habitsChanged)
        XCTAssertFalse(applied.opened)
        XCTAssertTrue(try tablet.record.isOn())
    }

    func testAJoinPreviewsThenMergesAndQueuesThisDevicesOwn() async throws {
        assertSaved(try phone.habits.rename(try phone.habits.id(nil), to: "Gym"))
        try session(on: phone)
        assertSaved(try tablet.habits.rename(try tablet.habits.id(nil), to: "Reading"))
        try session(on: tablet)
        let preview = try await tablet.record.preview(downloaded: try await phonesRecord())
        XCTAssertEqual(preview, JoinPreview(newSessions: 1, newHabits: 1))
        XCTAssertEqual(try all(tablet).count, 1)

        _ = try await join(matching: false)

        XCTAssertEqual(try all(tablet).count, 2)
        XCTAssertEqual(Set(tablet.habits.active.map(\.reminderMinute)).count, 2, "no two ring at one minute")
        let waiting = try await tablet.record.outboxEntries()
        let queued = waiting.compactMap {
            (RecordCodec.shared.decode(text: $0.changeSet, recordSchemaVersion: $0.recordSchemaVersion)
                as? RecordCodecDecodedValid)?.changeSet
        }
        XCTAssertTrue(queued.flatMap(\.habits).contains { $0.name == "Reading" })
        XCTAssertFalse(queued.flatMap(\.habits).contains { $0.name == "Gym" }, "the account holds it")
    }

    func testAPageBringsAnotherDevicesOpenSessionInItsOwnZone() async throws {
        _ = try await join()
        clock.zone = TimeZone(identifier: "Asia/Kolkata")!
        XCTAssertEqual(try phone.sessions.checkIn(), .opened)

        let applied = try await tablet.record.applyPage(
            entries: try await phonesRecord(seq: 2), appliedSeq: 2, anchor: anchor(2)
        )

        XCTAssertTrue(applied.opened)
        let open = try await tablet.record.openSession()
        XCTAssertEqual(open?.session.timeZone, "Asia/Kolkata")
        let position = try await tablet.record.position()
        XCTAssertEqual(position, SyncPosition(appliedSeq: 2, anchor: anchor(2)))
        let waiting = try await tablet.record.outboxEntries().filter { $0.changeSet.contains("Asia/Kolkata") }
        XCTAssertTrue(waiting.isEmpty, "what a page brings is not queued again")
    }

    func testAPageHandsAnEarlierOpenSessionOverToTheLater() async throws {
        _ = try await join()
        XCTAssertEqual(try tablet.sessions.checkIn(), .opened)
        let earlier = try XCTUnwrap(tablet.sessions.openSession?.id)
        clock.nowMs += hour
        XCTAssertEqual(try phone.sessions.checkIn(), .opened)

        let applied = try await tablet.record.applyPage(
            entries: try await phonesRecord(seq: 2), appliedSeq: 2, anchor: anchor(2)
        )

        XCTAssertTrue(applied.closed)
        XCTAssertTrue(applied.opened)
        let rows = try all(tablet)
        XCTAssertEqual(rows.map(\.closedBy), [.handover, nil])
        XCTAssertEqual(rows[0].stoppedAt, rows[1].startedAt)
        XCTAssertTrue(try tablet.record.isClosed(earlier))
    }

    /// The restore took the server back to before the tablet's edit.
    func testARejoinKeepsAndQueuesAnEditNewerThanTheAccounts() async throws {
        _ = try await join()
        let restored = try await phonesRecord()
        clock.nowMs += 60_000
        assertSaved(try tablet.habits.rename(try tablet.habits.id(nil), to: "Guitar"))
        let waiting = try await tablet.record.outboxEntries()
        try await tablet.record.confirm(ids: waiting.map(\.entryId), anchor: anchor(5))

        _ = try await tablet.record.rejoin(downloaded: restored, appliedSeq: 1, anchor: anchor(1))

        try tablet.habits.reload()
        XCTAssertEqual(tablet.habits.active.map(\.name), ["Guitar"])
        let queued = try await tablet.record.outboxEntries()
        XCTAssertTrue(queued.contains { $0.changeSet.contains("Guitar") })
        let position = try await tablet.record.position()
        XCTAssertEqual(position, SyncPosition(appliedSeq: 1, anchor: anchor(1)), "the restored log's own position")
    }
}
