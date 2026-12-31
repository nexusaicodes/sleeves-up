import SwiftUI
import UIKit
import XCTest
@testable import SleevesUp

/// iOS publishes no corner for a list's row to SwiftUI, so the outline's is a number of the app's own.
@MainActor
final class PaidEdgeTests: XCTestCase {

    func testTheOutlinesCornerIsTheOneTheSystemGivesARow() async throws {
        guard #available(iOS 26, *) else { throw XCTSkip("A view tells its corner from iOS 26") }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: List { Text(verbatim: "Row").rowOnPaper() }
            .screenBackground())
        window.isHidden = false
        defer { window.isHidden = true }

        var row: UICollectionViewCell?
        for _ in 0..<200 where row == nil {
            try await Task.sleep(for: .milliseconds(5))
            window.layoutIfNeeded()
            row = Self.row(in: window)
        }
        XCTAssertEqual(try XCTUnwrap(row).effectiveRadius(corner: .topLeft), PaidEdge.corner)
    }

    private static func row(in view: UIView) -> UICollectionViewCell? {
        if let cell = view as? UICollectionViewCell { return cell }
        return view.subviews.lazy.compactMap { row(in: $0) }.first
    }
}
