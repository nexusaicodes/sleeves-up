import Shared
import XCTest
@testable import SleevesUp

/// The tour's shape, as Android's `WelcomePagesTest` holds it: the clip then the typed page when it
/// plays, the typed page alone when it stands still, three lines in a fixed element order, the clip
/// bundled, each line counted in graphemes, and the stage timed by the app's own motion tokens; and
/// the typed page's clock, which counts only while it runs.
@MainActor
final class WelcomeTourTests: XCTestCase {

    func testAPlayingTourIsTheClipThenTheTypedPage() {
        XCTAssertEqual(WelcomeTour.pages(playing: true), [.clip, .typed])
    }

    func testAStillTourLeavesTheClipOut() {
        XCTAssertEqual(WelcomeTour.pages(playing: false), [.typed])
    }

    func testTheLinesCarryTheWeekTheReminderAndThePresenceCheckInOrder() {
        XCTAssertEqual(WelcomeTour.lines.map(\.element), [.week, .reminder, .presence])
    }

    func testTheClipIsBundled() {
        XCTAssertNotNil(Bundle(for: VideoPlayback.self).url(forResource: "welcome_intro", withExtension: "mp4"))
    }

    func testALineIsTimedByItsGraphemes() {
        // An accented letter written as a letter and a combining mark is one grapheme, typed as one.
        let lines = [
            TypedLine(text: "Cafe\u{301}", element: .week),
            TypedLine(text: "b", element: .reminder),
            TypedLine(text: "c", element: .presence),
        ]
        let timeline = WelcomeTour.stage(lines).timeline
        XCTAssertEqual(timeline.typingMs(line: 0), 4 * TypingTimeline.companion.LETTER_MS)
    }

    /// The shared stage restates three of the app's motion tokens; each must stay equal to its token.
    func testTheStageTimesItselfByTheAppsOwnTokens() {
        XCTAssertEqual(Double(GlimpseStage.companion.QUICK_MS), MotionCurve.quickMs)
        XCTAssertEqual(Double(GlimpseStage.companion.CROSSFADE_MS), MotionCurve.crossfadeMs)
        XCTAssertEqual(Double(GlimpseStage.companion.BREATH_MS), Viewfinder.breath * 1000, accuracy: 0.001)
    }

    private let start = Date(timeIntervalSinceReferenceDate: 1_000)

    func testAnIdleClockReadsNothing() {
        XCTAssertFalse(TypedClock.idle.isRunning)
        XCTAssertEqual(TypedClock.idle.elapsedMs(at: start.addingTimeInterval(60)), 0)
    }

    func testARunningClockCountsFromItsResume() {
        let clock = TypedClock.idle.resumed(at: start)
        XCTAssertTrue(clock.isRunning)
        XCTAssertEqual(clock.elapsedMs(at: start.addingTimeInterval(2.5)), 2_500, accuracy: 0.001)
    }

    func testTimeWhilePausedDoesNotCount() {
        // Two seconds played, fifteen away, one more played.
        let paused = TypedClock.idle.resumed(at: start).paused(at: start.addingTimeInterval(2))
        XCTAssertFalse(paused.isRunning)
        XCTAssertEqual(paused.elapsedMs(at: start.addingTimeInterval(17)), 2_000, accuracy: 0.001)
        let resumed = paused.resumed(at: start.addingTimeInterval(17))
        XCTAssertEqual(resumed.elapsedMs(at: start.addingTimeInterval(18)), 3_000, accuracy: 0.001)
    }

    func testRepeatedResumesAndPausesChangeNothing() {
        let running = TypedClock.idle.resumed(at: start)
        XCTAssertEqual(running.resumed(at: start.addingTimeInterval(5)), running)
        let paused = running.paused(at: start.addingTimeInterval(1))
        XCTAssertEqual(paused.paused(at: start.addingTimeInterval(9)), paused)
    }
}
