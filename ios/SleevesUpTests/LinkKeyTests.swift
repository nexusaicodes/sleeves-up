import Foundation
import XCTest
@testable import SleevesUp

/// The app acts only on a link carrying this install's key, and on an unanswered tap only within
/// the shared `REQUEST_EXPIRY_MS`.
@MainActor
final class LinkKeyTests: XCTestCase {

    func testASignedLinkVerifiesAsTheLinkItNames() throws {
        LinkKey.ensure()
        let signed = LinkKey.signed(WidgetFace.tap)
        XCTAssertNotEqual(signed, WidgetFace.tap)
        XCTAssertEqual(LinkKey.verified(signed), WidgetFace.tap)
    }

    func testALinkWithoutThisInstallsKeyIsRefused() {
        LinkKey.ensure()
        XCTAssertNil(LinkKey.verified(WidgetFace.tap))
        XCTAssertNil(LinkKey.verified(URL(string: "sleevesup://widget/tap?k=guess")!))
        XCTAssertNil(LinkKey.verified(URL(string: "sleevesup://session/check-out?k=guess")!))
    }

    func testAnUnansweredTapExpiresAfterTenMinutes() {
        let taps = NotificationTaps()
        taps.receive(.widget, nowMs: 1_000_000)
        taps.expireIfStale(nowMs: 1_600_000)
        XCTAssertEqual(taps.pending, .widget)
        taps.expireIfStale(nowMs: 1_600_001)
        XCTAssertNil(taps.pending)
    }
}
