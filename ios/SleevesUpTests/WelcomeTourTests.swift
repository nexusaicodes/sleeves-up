import Shared
import XCTest
@testable import SleevesUp

/// The tour's shape, as Android's `WelcomePagesTest` holds it: the clip then the typed page when it
/// plays, the typed page alone when it stands still, three lines in a fixed element order, the clip
/// bundled, and each line counted in graphemes.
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
        let line = TypedLine(text: "Cafe\u{301}", element: .week)
        let timeline = WelcomeTour.timeline([line])
        XCTAssertEqual(timeline.typingMs(line: 0), 4 * TypingTimeline.companion.LETTER_MS)
    }
}
