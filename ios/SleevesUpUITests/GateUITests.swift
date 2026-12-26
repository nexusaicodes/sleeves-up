import XCTest

/// The Check-In screen, History, Reports, the Habits screen and the presence gate, driven through the
/// real UI on a simulator. The simulator has no front camera, so the gate offers device unlock at once.
///
/// `testCheckInAndOutThroughDeviceUnlock` passes the gate with simulated Face ID, which only the
/// host can answer: it runs when `TEST_RUNNER_SIM_FACE_ID_HOST=1` is set on `xcodebuild`, with the
/// host sending `notifyutil -p com.apple.BiometricKit_Sim.pearl.match` to the booted simulator while
/// each prompt is up (see the iOS README), and is skipped otherwise.
final class GateUITests: XCTestCase {

    /// Launches the app on the Check-In screen with no session open, through the welcome tour and
    /// the naming step when they are owed. The widget page is marked seen for this launch, since it
    /// follows any check-out once and would cover whichever test checks out first.
    @MainActor
    private func launchBetweenSessions() throws -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-widget_page_seen", "YES"]
        app.launch()
        finishTheTourIfShown(app)
        nameTheSeedHabitIfAsked(app)
        allowNotificationsIfAsked()
        if action(app, "Check Out").waitForExistence(timeout: 3) {
            throw XCTSkip("A session is open from an earlier run; close it in the app first.")
        }
        XCTAssertTrue(action(app, "Check In").waitForExistence(timeout: 5))
        return app
    }

    /// The tour plays through by itself, Skip held throughout, and hands over to the naming step and
    /// the app.
    @MainActor
    func testTheWelcomeTourPlaysThroughToTheApp() throws {
        let app = XCUIApplication()
        // Read ahead of the stored value for this launch only, so the tour is owed.
        app.launchArguments = ["-welcome_seen", "NO", "-widget_page_seen", "YES"]
        app.launch()
        XCTAssertTrue(app.buttons["welcomeSkip"].waitForExistence(timeout: 5))
        attach(app, "clip")
        // Skip goes with the tour; what follows is the naming step, or the app where an earlier test
        // already named the seed habit.
        XCTAssertTrue(app.buttons["welcomeSkip"].waitForNonExistence(timeout: Self.tourLength))
        nameTheSeedHabitIfAsked(app)
        allowNotificationsIfAsked()
        XCTAssertTrue(app.buttons.matching(identifier: "sessionAction").firstMatch.waitForExistence(timeout: 5))
    }

    /// Sent home on the typed page and brought back after longer than the page takes, the tour picks up
    /// where it was rather than finishing while away, then plays through.
    @MainActor
    func testTheWelcomeTourHoldsWhileTheAppIsAway() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-welcome_seen", "NO", "-widget_page_seen", "YES"]
        app.launch()
        XCTAssertTrue(app.buttons["welcomeSkip"].waitForExistence(timeout: 5))
        // Past the clip and the slide, into the typed page's first line.
        Thread.sleep(forTimeInterval: Self.intoTypedPage)
        XCUIDevice.shared.press(.home)
        Thread.sleep(forTimeInterval: Self.awayLongerThanThePage)
        app.activate()
        // Still on the tour, which a clock counting time away would have finished.
        XCTAssertTrue(app.buttons["welcomeSkip"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["welcomeSkip"].waitForNonExistence(timeout: Self.tourLength))
    }

    /// The clip's five seconds, the slide, and a second of the typed page.
    private static let intoTypedPage: TimeInterval = 7
    /// Longer than the whole typed page, so a clock counting time away would have finished the tour.
    private static let awayLongerThanThePage: TimeInterval = 15

    /// Longer than the playing tour: the clip's five seconds, the slide, and the typed page's ten.
    private static let tourLength: TimeInterval = 30

    @MainActor
    func testTheGateOffersDeviceUnlockAndNotNowWritesNothing() throws {
        let app = try launchBetweenSessions()
        action(app, "Check In").tap()

        XCTAssertTrue(app.staticTexts["This camera is unsupported. Use device unlock instead."]
            .waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Use device unlock"].exists)
        attach(app, "gate")

        app.buttons["Not now"].tap()
        XCTAssertTrue(action(app, "Check In").waitForExistence(timeout: 5), "Not now must leave with nothing written")
        XCTAssertFalse(action(app, "Check Out").exists)
    }

    @MainActor
    func testCheckInAndOutThroughDeviceUnlock() throws {
        guard ProcessInfo.processInfo.environment["SIM_FACE_ID_HOST"] == "1" else {
            throw XCTSkip("Needs the host to answer simulated Face ID; see the iOS README.")
        }
        let app = try launchBetweenSessions()
        action(app, "Check In").tap()
        app.buttons["Use device unlock"].tap()
        // The host matches the Face ID prompt; the gate then passes and the session opens.
        XCTAssertTrue(action(app, "Check Out").waitForExistence(timeout: 60))
        attach(app, "checked-in")

        sleep(61)
        action(app, "Check Out").tap()
        app.buttons["Use device unlock"].tap()
        // The celebration, the same at any length, closed by a tap.
        let celebration = app.buttons["celebration"]
        XCTAssertTrue(celebration.waitForExistence(timeout: 60))
        XCTAssertTrue(celebration.label.contains("You showed up"), celebration.label)
        attach(app, "celebration")
        celebration.tap()
        XCTAssertTrue(action(app, "Check In").waitForExistence(timeout: 5))
        let today = app.buttons["todaySessions"]
        XCTAssertTrue(today.waitForExistence(timeout: 5), "the pill states today's sessions")
        today.tap()
        // Earlier sessions today may be listed too, so look for the one just closed: a row ending in
        // its one-minute duration (" 1m", which an "11m" row does not end in).
        let closed = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier == 'sessionRow' AND label ENDSWITH ' 1m'")).firstMatch
        XCTAssertTrue(closed.waitForExistence(timeout: 5), "today's list shows the closed session")
        attach(app, "checked-out")
    }

    @MainActor
    func testHabitsCreateSwitchAndArchive() throws {
        let app = try launchBetweenSessions()
        let switcher = app.buttons["habitSwitcher"]
        XCTAssertTrue(switcher.waitForExistence(timeout: 5))

        // Adding is the switcher's plus: the editor opens over Check-In.
        switcher.tap()
        let add = app.buttons["newHabit"]
        XCTAssertTrue(add.waitForExistence(timeout: 5))
        add.tap()
        let name = "UI \(Int(Date().timeIntervalSince1970) % 1_000_000)"
        let field = app.textFields["Name"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["Archive"].exists, "a new habit's bottom row holds Save alone")
        app.buttons["Save"].tap()
        XCTAssertTrue(app.staticTexts["Give it a name"].waitForExistence(timeout: 3), "an empty save shows the problem")
        XCTAssertTrue(app.switches["Reminders"].exists, "the editor sets the habit's reminder")
        XCTAssertTrue(
            app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Snooze length'")).firstMatch.exists,
            "the editor sets the habit's snooze length"
        )
        // The seed habit keeps the naming step's 10:00, so choosing it again is refused.
        setReminderTime(app, hour: "10", minute: "00")
        let taken = app.staticTexts.matching(NSPredicate(format: "label ENDSWITH 'already has this time'")).firstMatch
        XCTAssertTrue(taken.waitForExistence(timeout: 3), "a time another habit holds names the clash")
        XCTAssertFalse(app.buttons["Save"].isEnabled, "Save waits for a free time")
        setReminderTime(app, hour: "10", minute: "30")
        XCTAssertFalse(taken.exists)
        field.tap()
        field.typeText(name)
        app.buttons["Save"].tap()

        // A habit added from the switcher is the one shown, and the tab stays Check-In.
        XCTAssertTrue(action(app, "Check In").waitForExistence(timeout: 5))
        XCTAssertTrue(app.navigationBars.staticTexts[name].waitForExistence(timeout: 5), "the new habit is shown")
        attach(app, "added")

        // Picking in the switcher's sheet shows the habit picked and stays on Check-In.
        switcher.tap()
        let pick = app.buttons.matching(NSPredicate(format: "label == %@", name)).firstMatch
        XCTAssertTrue(pick.waitForExistence(timeout: 5), "the sheet lists each habit by name alone")
        pick.tap()
        XCTAssertTrue(action(app, "Check In").waitForExistence(timeout: 5))
        XCTAssertTrue(app.navigationBars.staticTexts[name].exists, "the switcher names the shown habit")

        // Editing is the habit's pencil, in creation order the second, and Archive is the editor's.
        switcher.tap()
        let pencils = app.buttons.matching(identifier: "editHabit")
        XCTAssertTrue(pencils.firstMatch.waitForExistence(timeout: 5))
        XCTAssertEqual(pencils.count, 2, "each habit has its own pencil")
        pencils.element(boundBy: 1).tap()
        let archive = app.buttons["Archive"]
        XCTAssertTrue(archive.waitForExistence(timeout: 5))
        XCTAssertTrue(app.textFields["Name"].value as? String == name, "the pencil opens that habit's editor")
        XCTAssertTrue(archive.isHittable, "Archive sits in the bottom row, beside Save")
        archive.tap()
        XCTAssertTrue(app.staticTexts["Archived \(name)"].waitForExistence(timeout: 3))
        XCTAssertTrue(action(app, "Check In").exists, "the editor closes back onto Check-In")
        XCTAssertFalse(app.navigationBars.staticTexts[name].exists, "the selection moved off the archived habit")
        attach(app, "archived")

        // The Habits screen, from Settings, states each habit's time and leads to the archived ones.
        openManageHabits(app)
        let reminderTime = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Around '")).firstMatch
        XCTAssertTrue(reminderTime.exists, "rows state each habit's reminder time")
        XCTAssertTrue(app.buttons["archivedHabits"].exists, "the Archived row leads to the archived habits")
    }

    /// Opens the Habits screen from Settings' Manage habits.
    @MainActor
    private func openManageHabits(_ app: XCUIApplication) {
        app.tabBars.buttons["Settings"].tap()
        let manage = app.buttons["Manage habits"]
        XCTAssertTrue(manage.waitForExistence(timeout: 5))
        manage.tap()
        XCTAssertTrue(app.navigationBars["Habits"].waitForExistence(timeout: 5))
    }

    /// Opens the editor's compact time picker, turns its wheels to `hour` and `minute`, and closes it.
    @MainActor
    private func setReminderTime(_ app: XCUIApplication, hour: String, minute: String) {
        app.datePickers.firstMatch.tap()
        let wheels = app.pickerWheels
        XCTAssertTrue(wheels.firstMatch.waitForExistence(timeout: 3))
        wheels.element(boundBy: 0).adjust(toPickerWheelValue: hour)
        wheels.element(boundBy: 1).adjust(toPickerWheelValue: minute)
        app.navigationBars.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
    }

    @MainActor
    func testHistoryStepsBackAndShowsATappedDay() throws {
        let app = try launchBetweenSessions()
        app.tabBars.buttons["History"].tap()
        XCTAssertTrue(app.staticTexts["No day selected"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["Next month"].isEnabled, "the stepper stops at the current month")

        app.buttons["Previous month"].tap()
        XCTAssertTrue(app.buttons["Next month"].isEnabled)
        let lastMonth = Calendar(identifier: .gregorian).date(byAdding: .month, value: -1, to: Date())!
        let parts = Calendar(identifier: .gregorian).dateComponents([.year, .month], from: lastMonth)
        let key = String(format: "%04ld-%02ld-01", parts.year!, parts.month!)
        let first = app.buttons["day-\(key)"]
        XCTAssertTrue(first.waitForExistence(timeout: 5))
        first.tap()
        XCTAssertTrue(app.staticTexts["No sessions recorded on this day."].waitForExistence(timeout: 3))
        attach(app, "history-day")

        first.tap()
        XCTAssertTrue(app.staticTexts["No day selected"].waitForExistence(timeout: 3), "a second tap clears it")
        XCTAssertTrue(app.buttons["habitSwitcher"].exists, "the switcher sits on History too")
    }

    @MainActor
    func testReportsSwitchesScopeAndStopsAtTheMonthInProgress() throws {
        let app = try launchBetweenSessions()
        app.tabBars.buttons["Reports"].tap()
        let numbers = app.staticTexts["The Numbers"]
        let empty = app.staticTexts["Nothing recorded here"]
        XCTAssertTrue(numbers.waitForExistence(timeout: 5) || empty.exists, "a window's cards or the empty state")
        XCTAssertFalse(app.buttons["Next month"].isEnabled, "the stepper stops at the month in progress")
        let month = Date().formatted(.dateTime.month(.wide).year())
        XCTAssertTrue(app.staticTexts[month].exists)

        app.buttons["Previous month"].tap()
        XCTAssertTrue(app.buttons["Next month"].isEnabled)

        app.buttons["All time"].tap()
        // The label is the span from the record's first day, or "All time" while it holds none.
        let since = app.staticTexts.element(matching: NSPredicate(format: "label BEGINSWITH 'Since '"))
        XCTAssertTrue(since.waitForExistence(timeout: 3) || app.staticTexts["All time"].exists, "the span as the label")
        XCTAssertFalse(app.buttons["Previous month"].exists, "no month to step under all time")
        XCTAssertFalse(app.buttons["Next month"].exists, "no month to step under all time")
        attach(app, "reports-all-time")

        // With a counted day, the last card exports the window and opens the share sheet.
        let export = app.buttons["Export all time"]
        if numbers.exists {
            app.swipeUp()
            app.swipeUp()
            XCTAssertTrue(export.waitForExistence(timeout: 3))
            export.tap()
            let sheet = app.otherElements["ActivityListView"]
            XCTAssertTrue(sheet.waitForExistence(timeout: 5), "the share sheet opens over the file")
            attach(app, "reports-export")
            app.buttons["Close"].firstMatch.tap()
        } else {
            XCTAssertFalse(export.exists, "an empty scope offers no export")
        }

        app.buttons["Month"].tap()
        XCTAssertTrue(app.staticTexts[month].waitForExistence(timeout: 3), "Month returns to the month in progress")
        XCTAssertTrue(app.buttons["habitSwitcher"].exists, "the switcher sits on Reports too")
    }

    /// Settings: the Manage habits and Manage notifications rows, About's rating row, and the
    /// licences with their texts.
    @MainActor
    func testSettingsShowsLicences() throws {
        let app = try launchBetweenSessions()
        app.tabBars.buttons["Settings"].tap()
        XCTAssertTrue(app.buttons["Manage habits"].waitForExistence(timeout: 3))
        XCTAssertTrue(app.buttons["Manage notifications"].exists)
        XCTAssertTrue(app.buttons["Rate on the App Store"].exists)
        let licences = app.buttons["Licences"]
        if !licences.isHittable { app.swipeUp() }
        licences.tap()
        XCTAssertTrue(app.staticTexts["GRDB.swift"].waitForExistence(timeout: 3))
        let mit = app.buttons["MIT License (GRDB.swift)"]
        if !mit.isHittable { app.swipeUp() }
        mit.tap()
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Gwendal Roué'")).firstMatch.waitForExistence(timeout: 3))
        app.navigationBars.buttons.firstMatch.tap()
        app.navigationBars.buttons.firstMatch.tap()
        attach(app, "settings")
    }

    /// Check-In's start/stop control for `label` ("Check In" or "Check Out"), told apart from the
    /// Check In tab. It names the habit ("Check in to Gym"), so its label is matched by its start.
    @MainActor
    private func action(_ app: XCUIApplication, _ label: String) -> XCUIElement {
        app.buttons.matching(identifier: "sessionAction")
            .matching(NSPredicate(format: "label BEGINSWITH[c] %@", label)).firstMatch
    }

    /// The notification prompt, raised on the first start past the naming step on a fresh simulator.
    @MainActor
    private func allowNotificationsIfAsked() {
        let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow"]
        if allow.waitForExistence(timeout: 2) { allow.tap() }
    }

    /// Waits out the welcome tour, which plays through by itself (or, still, ends at Get started).
    @MainActor
    private func finishTheTourIfShown(_ app: XCUIApplication) {
        let start = app.buttons["welcomeAction"]
        if start.waitForExistence(timeout: 3) {
            start.tap()
        } else if app.buttons["welcomeSkip"].exists {
            _ = app.staticTexts["Let's begin"].waitForExistence(timeout: Self.tourLength)
        }
    }

    @MainActor
    private func nameTheSeedHabitIfAsked(_ app: XCUIApplication) {
        guard app.staticTexts["Let's begin"].waitForExistence(timeout: 3) else { return }
        let field = app.textFields["Habit name"]
        let signIn = app.buttons["Sign in to sync"]
        field.tap()
        // The other way in steps aside while the on-screen keyboard is up (a simulator typing through
        // a hardware keyboard shows none, and keeps the door).
        if app.keyboards.firstMatch.waitForExistence(timeout: 2) {
            XCTAssertTrue(signIn.waitForNonExistence(timeout: 2), "the other way in hides while typing")
        }
        // Return puts the keyboard away and saves nothing; Continue names the habit.
        field.typeText("Gym\n")
        XCTAssertTrue(app.staticTexts["Let's begin"].exists, "Return does not name the habit")
        XCTAssertTrue(signIn.waitForExistence(timeout: 2), "the other way in returns with the keyboard away")
        app.buttons["Continue"].tap()
    }

    @MainActor
    private func attach(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
