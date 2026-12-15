import XCTest
@testable import SleevesUp

/// When the next background refresh is asked for: six hours out, or five minutes before the stored
/// plan's cut when that is sooner, never sooner than a minute out. Every `schedule()` call reads the
/// same stored cut, so the bare call made on going to the background keeps an earlier request.
final class BackgroundRefreshTests: XCTestCase {

    private let nowMs: Int64 = 1_781_514_000_000
    private let minute: Int64 = 60_000

    private func begin(cut: Int64?) -> Int64 {
        Clock.nowMs(BackgroundRefresh.earliestBegin(nowMs: nowMs, cutMs: cut))
    }

    func testNoCutAsksForSixHours() {
        XCTAssertEqual(begin(cut: nil), nowMs + 360 * minute)
    }

    func testAnEarlierCutAsksFiveMinutesBeforeIt() {
        XCTAssertEqual(begin(cut: nowMs + 90 * minute), nowMs + 85 * minute)
    }

    func testALaterCutStillAsksForSixHours() {
        XCTAssertEqual(begin(cut: nowMs + 600 * minute), nowMs + 360 * minute)
    }

    func testACutAlreadyPastAsksForOneMinuteOut() {
        XCTAssertEqual(begin(cut: nowMs - 10 * minute), nowMs + minute)
        XCTAssertEqual(begin(cut: nowMs + 3 * minute), nowMs + minute)
    }
}
