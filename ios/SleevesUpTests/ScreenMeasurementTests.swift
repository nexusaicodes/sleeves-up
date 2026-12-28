import Shared
import SwiftUI
import UIKit
import XCTest
@testable import SleevesUp

/// Temporary, for the design audit, not to be merged: draws the app's real screens on the simulator and
/// prints each as a PNG in base64, so sizes are measured from pixels rather than read from the code.
@MainActor
final class ScreenMeasurementTests: XCTestCase {

    private let clock = TestClock(1_781_514_000_000)

    private func scene() async throws -> UIWindowScene {
        for _ in 0..<100 {
            if let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first { return scene }
            try await Task.sleep(for: .milliseconds(50))
        }
        return try XCTUnwrap(nil, "no window scene")
    }

    /// Draws `view` as the app's root styles it, `before` run once it is on screen.
    private func shoot(
        _ name: String, size: UIContentSizeCategory = .large, _ view: some View, before: (UIWindow) -> Void = { _ in }
    ) async throws {
        let window = UIWindow(windowScene: try await scene())
        window.overrideUserInterfaceStyle = .light
        window.traitOverrides.preferredContentSizeCategory = size
        window.windowLevel = .alert + 1
        window.rootViewController = UIHostingController(rootView: view
            .font(AppFont.bodyMedium)
            .foregroundStyle(Palette.ink)
            .tint(Palette.ink)
            .background(Palette.paper.ignoresSafeArea())
            .environment(\.locale, AppLocale.current))
        window.isHidden = false
        try await Task.sleep(for: .milliseconds(1_500))
        before(window)
        try await Task.sleep(for: .milliseconds(700))
        let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
            window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
        }
        let text = try XCTUnwrap(image.pngData()).base64EncodedString()
        print("@@SHOT \(name) begin \(window.bounds.width)x\(window.bounds.height)@\(image.scale) insets \(window.safeAreaInsets)")
        var rest = Substring(text)
        var index = 0
        while !rest.isEmpty {
            print("@@\(name)|\(index)|\(rest.prefix(3_000))|")
            rest = rest.dropFirst(3_000)
            index += 1
        }
        print("@@SHOT \(name) end \(index)")
        window.isHidden = true
        window.rootViewController = nil
    }

    private func scrollView(in view: UIView, where matches: (UIScrollView) -> Bool) -> UIScrollView? {
        if let scroll = view as? UIScrollView, matches(scroll) { return scroll }
        for child in view.subviews {
            if let found = scrollView(in: child, where: matches) { return found }
        }
        return nil
    }

    /// How a grouped list takes a content margin, should the gutter not land where it is asked.
    func testListMargins() async throws {
        func list() -> some View { List { Text(verbatim: "H").rowOnPaper() }.screenBackground() }
        try await shoot("margin-none", list())
        try await shoot("margin-0", list().contentMargins(.horizontal, 0, for: .scrollContent))
        try await shoot("margin-4", list().contentMargins(.horizontal, 4, for: .scrollContent))
        try await shoot("margin-20", list().contentMargins(.horizontal, 20, for: .scrollContent))
        try await shoot("viewfinder", Viewfinder(stage: .looking, face: CGRect(x: 100, y: 200, width: 200, height: 260))
            .background(Palette.paper).ignoresSafeArea())
    }

    func testTheScreens() async throws {
        let device = try SyncDevice(FakeSyncServer(nowMs: clock.nowMs), clock: clock)
        assertSaved(try device.habits.rename(try device.habits.id(nil), to: "Startup"))
        assertSaved(try device.habits.create(name: "Reading"))
        assertSaved(try device.habits.create(name: "Gym"))
        _ = try device.habits.archive(try device.habits.id("Gym"))
        let habitId = try device.habits.id("Startup")
        _ = try device.habits.select(habitId)
        try device.sessions.show(habitId: habitId)
        XCTAssertEqual(try device.sessions.checkIn(), .opened)
        clock.nowMs += 3_600_000
        _ = try device.sessions.checkOut()
        try device.habits.reload()
        try device.sessions.refresh()
        let settings = device.stores.settings

        try await shoot("settings", SettingsView(habits: device.habits, sync: device.sync).environment(settings))
        try await shoot("switcher", HabitSwitcherSheet(
            habits: device.habits, onPick: { _ in }, onEdit: { _ in }, onAdd: {}, onArchived: {}
        ))
        let habit = try XCTUnwrap(device.habits.active.first)
        try await shoot("editor", HabitEditorFor(
            target: .edit(habit), habits: device.habits, settings: settings, notice: .constant(nil)
        ))
        try await shoot("checkin", CheckInView(
            store: device.sessions, habits: device.habits, taps: NotificationTaps()
        ).environment(settings))
        try await shoot("settings-ax3", size: .accessibilityExtraLarge, SettingsView(habits: device.habits, sync: device.sync).environment(settings))
        try await shoot("picker", HabitPickerView(habits: device.habits.active, onPick: { _ in }, onDismiss: {}))
        try await shoot("licences", NavigationStack { LicensesView() })
    }

    func testTheSyncIntroductionsPages() async throws {
        for page in 0..<3 {
            try await shoot("intro-\(page)", SyncIntroView(price: "$9.99") {}, before: { window in
                let pager = self.scrollView(in: window) { $0.contentSize.width > $0.bounds.width * 2 }
                XCTAssertNotNil(pager)
                pager?.setContentOffset(CGPoint(x: CGFloat(page) * window.bounds.width, y: pager?.contentOffset.y ?? 0), animated: false)
            })
        }
    }

    func testSyncsDevices() async throws {
        let server = FakeSyncServer(nowMs: clock.nowMs)
        let device = try SyncDevice(server, clock: clock)
        await device.turnOn()
        let other = try SyncDevice(server, clock: clock)
        await other.turnOn()
        await device.model.syncNow()
        try await shoot("sync-on", NavigationStack { SyncView(model: device.model) })
    }

    func testTheDownloadPageAtTheLargestText() async throws {
        let server = FakeSyncServer(nowMs: clock.nowMs)
        let phone = try SyncDevice(server, clock: clock)
        assertSaved(try phone.habits.rename(try phone.habits.id(nil), to: "Gym"))
        XCTAssertEqual(try phone.sessions.checkIn(), .opened)
        clock.nowMs += 3_600_000
        _ = try phone.sessions.checkOut()
        await phone.turnOn()
        let fresh = try SyncDevice(server, clock: clock)
        await fresh.model.startJoin()
        server.intercept = { $0.url.contains("/log") || $0.url.contains("/snapshots") ? SyncReply.Unanswered(why: .offline) : nil }
        await fresh.model.submitEmail("a@example.com")
        await fresh.model.submitCode(FakeSyncServer.code)
        for _ in 0..<4 { await fresh.model.retryDownload() }
        XCTAssertTrue(fresh.model.downloading)
        try await shoot("download-default", JoinAccountView(model: fresh.model))
        try await shoot("download-ax5", size: .accessibilityExtraExtraExtraLarge, JoinAccountView(model: fresh.model))
    }
}
