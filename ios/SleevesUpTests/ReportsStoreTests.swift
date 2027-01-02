import Shared
import XCTest
@testable import SleevesUp

/// Reports on iOS, against an in-memory record: an empty scope until a day is checked out of, the
/// window ending at yesterday until today is, figures for the shown habit alone, the Month / All
/// time steps, and the CSV export of the screen's window.
@MainActor
final class ReportsStoreTests: XCTestCase {

    // 2026-06-10 09:00 and 2026-06-15 09:00 UTC.
    private let utcJun10At0900: Int64 = 1_781_082_000_000
    private let utcJun15At0900: Int64 = 1_781_514_000_000
    private let hour: Int64 = 3_600_000

    private var nowMs: Int64 = 0

    override func setUp() async throws {
        nowMs = utcJun15At0900
    }

    private func makeStores() throws -> (ReportsStore, SessionStore, HabitStore) {
        let now = { [unowned self] in Clock.date(ms: self.nowMs) }
        let stores = try RecordStores.inMemory(now: now)
        let utc = { TimeZone(identifier: "UTC")! }
        let reports = ReportsStore(database: stores.database, now: now, zone: utc)
        let sessions = SessionStore(stores: stores, now: now, zone: utc)
        let habits = HabitStore(stores: stores, now: now)
        try habits.reload()
        let seed = try habits.id(nil)
        try reports.show(habitId: seed)
        try sessions.show(habitId: seed)
        return (reports, sessions, habits)
    }

    /// One hour on the 10th, read back on the 15th.
    private func sessionOnJune10(_ sessions: SessionStore) throws {
        nowMs = utcJun10At0900
        XCTAssertEqual(try sessions.checkIn(), .opened)
        nowMs += hour
        try sessions.checkOut()
        nowMs = utcJun15At0900
    }

    func testAFreshRecordIsAnEmptyScopeOnTheMonthInProgress() throws {
        let (reports, _, _) = try makeStores()
        XCTAssertTrue(reports.loaded)
        XCTAssertNil(reports.figures)
        XCTAssertEqual(ReportText.scopeLabel(reports.scope), "June 2026")
        XCTAssertFalse(reports.hasNextMonth)
    }

    func testTheWindowEndsAtYesterdayUntilTodayIsCheckedOutOf() throws {
        let (reports, sessions, _) = try makeStores()
        try sessionOnJune10(sessions)
        _ = try sessions.checkIn()
        try reports.reload()

        var figures = try XCTUnwrap(reports.figures)
        XCTAssertEqual(figures.totalDays, 5, "the 10th to the 14th")
        XCTAssertEqual(figures.showedUpDays, 1)
        XCTAssertEqual(figures.missedDays, 4)
        XCTAssertEqual(figures.totalDurationMs, hour)
        XCTAssertEqual(figures.startBuckets[StartBucket.morning]?.int32Value, 1)

        nowMs += 2 * hour
        try sessions.checkOut()
        try reports.reload()
        figures = try XCTUnwrap(reports.figures)
        XCTAssertEqual(figures.totalDays, 6)
        XCTAssertEqual(figures.showedUpDays, 2)
        XCTAssertEqual(figures.totalDurationMs, 3 * hour)
        XCTAssertEqual(figures.dailySeries.count, 6)
    }

    func testAnOpenFirstSessionIsStillAnEmptyScope() throws {
        let (reports, sessions, _) = try makeStores()
        _ = try sessions.checkIn()
        try reports.reload()
        XCTAssertNil(reports.figures, "today in progress is the record's only day, and it is not counted yet")
    }

    func testFiguresAreTheShownHabitsAloneAndASwitchReturnsToTheMonthInProgress() throws {
        let (reports, sessions, habits) = try makeStores()
        try sessionOnJune10(sessions)
        assertSaved(try habits.create(name: "Reading"))
        try reports.previousMonth()

        try reports.show(habitId: try habits.id("Reading"))
        XCTAssertEqual(ReportText.scopeLabel(reports.scope), "June 2026")
        XCTAssertNil(reports.figures)

        try reports.show(habitId: try habits.id(nil))
        XCTAssertEqual(reports.figures?.showedUpDays, 1)
    }

    func testAnArchivedHabitCountsNoDayAfterItsArchive() throws {
        let (reports, sessions, habits) = try makeStores()
        try sessionOnJune10(sessions)
        let id = try habits.id(nil)
        nowMs = utcJun10At0900 + 48 * hour
        XCTAssertEqual(try habits.archive(id), .archived)
        nowMs = utcJun15At0900
        try reports.reload()
        XCTAssertEqual(reports.figures?.totalDays, 2, "the 10th and 11th, not the archive's own day")
        XCTAssertEqual(reports.figures?.showedUpDays, 1)

        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: folder) }
        guard case let .file(file) = try reports.export(habitName: "Gym", into: folder) else {
            return XCTFail("the archived habit's record exports")
        }
        XCTAssertTrue(file.lastPathComponent.contains("2026-06-11"), file.lastPathComponent)

        assertSaved(try habits.restore(id))
        try reports.reload()
        XCTAssertEqual(reports.figures?.totalDays, 5, "restored, it counts to yesterday again")
    }

    func testTheMonthAndAllTimeSteps() throws {
        let (reports, sessions, _) = try makeStores()
        try sessionOnJune10(sessions)
        try reports.reload()

        try reports.previousMonth()
        XCTAssertEqual(ReportText.scopeLabel(reports.scope), "May 2026")
        XCTAssertNil(reports.figures, "a month before the record is an empty scope")
        XCTAssertTrue(reports.hasNextMonth)

        try reports.selectAllTime()
        XCTAssertTrue(reports.isAllTime)
        XCTAssertFalse(reports.hasNextMonth)
        XCTAssertEqual(reports.figures?.totalDays, 5)
        try reports.nextMonth()
        XCTAssertTrue(reports.isAllTime, "under all time the stepper moves nothing")

        try reports.selectMonth()
        XCTAssertEqual(ReportText.scopeLabel(reports.scope), "June 2026", "Month returns to the month in progress")
    }

    private func exportFolder() -> URL {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        addTeardownBlock { try? FileManager.default.removeItem(at: folder) }
        return folder
    }

    func testExportWritesTheScreensWindowAsAndroidWritesIt() throws {
        let (reports, sessions, _) = try makeStores()
        try sessionOnJune10(sessions)
        _ = try sessions.checkIn()
        try reports.reload()

        guard case let .file(url) = try reports.export(habitName: "Gym", into: exportFolder()) else {
            return XCTFail("a window with a completed day writes a file")
        }
        XCTAssertEqual(url.lastPathComponent, "checkin_gym_2026-06-10_2026-06-14.csv", "today is still in progress")
        let zeros = ",,,0.00,0,0,0,0,0,0,0\n"
        XCTAssertEqual(
            try String(contentsOf: url, encoding: .utf8),
            CsvFormatKt.csvHeader()
                + "2026-06-10,09:00 AM,10:00 AM,1.00,1,0,1,0,0,0,0\n"
                + "2026-06-11" + zeros + "2026-06-12" + zeros + "2026-06-13" + zeros + "2026-06-14" + zeros
        )
    }

    func testExportWritesNothingWithoutACompletedDayInTheWindow() throws {
        let (reports, sessions, _) = try makeStores()
        XCTAssertEqual(try reports.export(habitName: "Gym", into: exportFolder()), .nothing, "nothing recorded")

        _ = try sessions.checkIn()
        XCTAssertEqual(try reports.export(habitName: "Gym", into: exportFolder()), .nothing, "only today, in progress")

        nowMs += hour
        try sessions.checkOut()
        try reports.previousMonth()
        XCTAssertEqual(
            try reports.export(habitName: "Gym", into: exportFolder()), .nothing, "a month before the record"
        )
    }
}
