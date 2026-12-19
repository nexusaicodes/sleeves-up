import XCTest

/// Walks every screen over a seeded record and saves a screenshot of each, for the App Store listing
/// and for checking a layout on a device class nobody has to hand. Runs only when asked, over the
/// record `release-assets` `seed-demo` writes (see `release-assets/app-store/README.md`):
///
/// - `TEST_RUNNER_STORE_SCREENSHOTS_DIR`: where the PNGs go, named `<orientation>-NN-<screen>.png`.
/// - `TEST_RUNNER_STORE_SCREENSHOTS_DAY`: the History day to select, a `yyyy-MM-dd` in the summary month.
/// - `TEST_RUNNER_STORE_SCREENSHOTS_ORIENTATIONS`: `portrait`, `landscape` or both, comma-separated.
/// - `TEST_RUNNER_STORE_SCREENSHOTS_LANGUAGE`: `en-GB` (the default) or `ar`.
final class StoreScreenshotTests: XCTestCase {

    private var directory: URL!
    private var orientation = "portrait"

    @MainActor
    func testCaptureEveryScreen() throws {
        let env = ProcessInfo.processInfo.environment
        guard let path = env["STORE_SCREENSHOTS_DIR"], let day = env["STORE_SCREENSHOTS_DAY"] else {
            throw XCTSkip("Captures only when STORE_SCREENSHOTS_DIR and STORE_SCREENSHOTS_DAY are set.")
        }
        directory = URL(fileURLWithPath: path)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let arabic = env["STORE_SCREENSHOTS_LANGUAGE"] == "ar"
        let orientations = (env["STORE_SCREENSHOTS_ORIENTATIONS"] ?? "portrait").split(separator: ",").map(String.init)

        for name in orientations {
            orientation = name
            XCUIDevice.shared.orientation = name == "landscape" ? .landscapeLeft : .portrait
            try captureTheApp(day: day, arabic: arabic)
            captureTheTour(arabic: arabic)
        }
    }

    @MainActor
    private func captureTheApp(day: String, arabic: Bool) throws {
        let app = launch(arabic: arabic, tour: false)
        let action = app.buttons["sessionAction"]
        XCTAssertTrue(action.waitForExistence(timeout: 10), "the Check-In screen")
        sleep(2)
        save(app, "01-checkin")

        let today = app.buttons["todaySessions"]
        if today.waitForExistence(timeout: 3) {
            today.tap()
            sleep(1)
            save(app, "02-checkin-sessions")
            today.tap()
        }

        tab(app, 1, arabic: arabic)
        stepBack(app)
        let dayCell = app.buttons["day-\(day)"]
        XCTAssertTrue(dayCell.waitForExistence(timeout: 5), "day-\(day) in History")
        save(app, "03-history-month")
        dayCell.tap()
        sleep(1)
        save(app, "04-history-day")

        tab(app, 2, arabic: arabic)
        sleep(1)
        stepBack(app)
        sleep(1)
        save(app, "05-reports-month")
        app.swipeUp()
        sleep(1)
        save(app, "06-reports-more")
        app.swipeUp()
        sleep(1)
        save(app, "07-reports-end")

        tab(app, 2, arabic: arabic)
        let allTime = app.buttons[arabic ? "كل الأوقات" : "All time"]
        if allTime.waitForExistence(timeout: 3) {
            allTime.tap()
            let export = app.buttons.element(matching: NSPredicate(format: "label BEGINSWITH %@", arabic ? "تصدير" : "Export"))
            for _ in 0..<4 where !export.isHittable { app.swipeUp() }
            if export.isHittable {
                export.tap()
                sleep(2)
                save(app, "15-export")
                app.buttons.matching(NSPredicate(format: "label == 'Close' OR label == 'إغلاق'")).firstMatch.tap()
                sleep(1)
            }
            app.buttons[arabic ? "الشهر" : "Month"].tap()
        }

        tab(app, 3, arabic: arabic)
        sleep(1)
        save(app, "08-settings")
        // Locked while a session is open; seeded with none, it opens the Habits screen.
        let habits = app.buttons.element(matching: NSPredicate(format: "label BEGINSWITH %@", arabic ? "إدارة العادات" : "Manage habits"))
        if habits.isEnabled {
            habits.tap()
            sleep(1)
            save(app, "09-habits")
            app.navigationBars.buttons.element(boundBy: 0).tap()
        }

        tab(app, 0, arabic: arabic)
        action.tap()
        sleep(2)
        save(app, "10-gate")
        app.terminate()
    }

    /// The playing tour at four moments, timed from Skip's appearance: the clip, then each typed line
    /// held full under its settled element (the shared `TypingTimeline`'s timings, after the clip's
    /// five seconds and the slide). The widget page is not the tour's.
    @MainActor
    private func captureTheTour(arabic: Bool) {
        let app = launch(arabic: arabic, tour: true)
        guard app.buttons["welcomeSkip"].waitForExistence(timeout: 5) else { return }
        let start = Date()
        for (at, name) in [(2.0, "11-welcome-clip"), (7.6, "12-welcome-week"),
                           (11.0, "13-welcome-reminder"), (14.4, "14-welcome-presence")] {
            Thread.sleep(forTimeInterval: max(0, at - Date().timeIntervalSince(start)))
            save(app, name)
        }
        app.terminate()
    }

    /// The tab at `index`, by its label: iPhone draws a tab bar, iPad a floating bar of buttons.
    @MainActor
    private func tab(_ app: XCUIApplication, _ index: Int, arabic: Bool) {
        let labels = arabic
            ? ["تسجيل الحضور", "السجل", "التقارير", "الإعدادات"]
            : ["Check In", "History", "Reports", "Settings"]
        let inBar = app.tabBars.buttons[labels[index]]
        if inBar.exists {
            inBar.tap()
        } else {
            app.buttons.matching(NSPredicate(format: "label == %@ AND identifier != 'sessionAction'", labels[index]))
                .firstMatch.tap()
        }
    }

    /// Steps the shown screen's month stepper back one month, to the seeded summary month.
    @MainActor
    private func stepBack(_ app: XCUIApplication) {
        // Every tab stays alive, so the stepper is matched among the ones on screen.
        let steppers = app.buttons.matching(NSPredicate(format: "label == 'Previous month' OR label == 'الشهر السابق'"))
        _ = steppers.firstMatch.waitForExistence(timeout: 3)
        steppers.allElementsBoundByIndex.first { $0.isHittable }?.tap()
    }

    @MainActor
    private func launch(arabic: Bool, tour: Bool) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-welcome_seen", tour ? "NO" : "YES",
            "-notifications_asked", "YES",
            "-widget_page_seen", "YES",
            "-AppleLanguages", arabic ? "(ar)" : "(en-GB)",
            "-AppleLocale", arabic ? "ar_AE@numbers=latn" : "en_GB",
        ]
        app.launch()
        return app
    }

    @MainActor
    private func save(_ app: XCUIApplication, _ name: String) {
        let shot = XCUIScreen.main.screenshot()
        let attachment = XCTAttachment(screenshot: shot)
        attachment.name = "\(orientation)-\(name)"
        attachment.lifetime = .keepAlways
        add(attachment)
        try? shot.pngRepresentation.write(to: directory.appendingPathComponent("\(orientation)-\(name).png"))
    }
}
