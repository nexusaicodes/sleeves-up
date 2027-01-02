import XCTest
@testable import SleevesUp

/// The one-time prompts: a finished tour leaves the notification ask owed, a skip marks it asked
/// without asking, neither marks the widget page seen, and every mark survives a restart.
@MainActor
final class SeenPromptsTests: XCTestCase {

    private var file: InstallFile!

    override func setUp() async throws {
        file = .inMemory()
    }

    private func prompts() -> SeenPrompts { SeenPrompts(file: file) }

    func testAFinishedTourLeavesTheAskOwed() {
        let prompts = self.prompts()
        prompts.endWelcome(asksNotifications: true)
        XCTAssertTrue(prompts.welcomeSeen)
        XCTAssertFalse(prompts.widgetPageSeen, "the widget page waits for the first check-out")
        XCTAssertFalse(prompts.notificationsAsked)
    }

    func testASkippedTourMarksTheAskWithoutAsking() {
        let prompts = self.prompts()
        prompts.endWelcome(asksNotifications: false)
        XCTAssertTrue(prompts.notificationsAsked)
    }

    func testMarksSurviveARestartUnderAndroidsKeys() {
        let prompts = self.prompts()
        prompts.endWelcome(asksNotifications: false)
        prompts.markWidgetPageSeen()
        let restarted = self.prompts()
        XCTAssertTrue(restarted.welcomeSeen && restarted.notificationsAsked && restarted.widgetPageSeen)
        XCTAssertTrue(file.bool("welcome_seen"))
        XCTAssertTrue(file.bool("notifications_asked"))
        XCTAssertTrue(file.bool("widget_page_seen"))
    }
}
