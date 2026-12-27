import XCTest
@testable import SleevesUp

/// The feedback email's draft and link, and the Licences screen's bundled texts.
final class FeedbackTests: XCTestCase {

    func testTheDraftNamesTheBuildAndDeviceBelowTheCursor() {
        let draft = Feedback.draft(version: "0.1", build: "1", model: "iPhone15,4", system: "27.2.1", problems: [])
        XCTAssertEqual(draft.subject, "Sleeves Up feedback (0.1)")
        XCTAssertTrue(draft.body.hasPrefix("\n\n---\n"))
        XCTAssertTrue(draft.body.contains("App: Sleeves Up 0.1 (1)\n"))
        XCTAssertTrue(draft.body.contains("Device: iPhone15,4\n"))
        XCTAssertTrue(draft.body.contains("iOS: 27.2.1\n"))
    }

    func testRecentProblemsCloseTheFooterAndNoneLeaveNoHeading() {
        let problems = ["2025-12-21T09:41:00Z B.write CocoaError 640", "2025-12-21T09:40:00Z A.read NSError 1 x2"]
        let with = Feedback.draft(version: "0.1", build: "1", model: "iPhone15,4", system: "27.2.1", problems: problems)
        XCTAssertTrue(with.body.hasSuffix("iOS: 27.2.1\nRecent problems:\n\(problems[0])\n\(problems[1])\n"))
        let without = Feedback.draft(version: "0.1", build: "1", model: "iPhone15,4", system: "27.2.1", problems: [])
        XCTAssertTrue(without.body.hasSuffix("iOS: 27.2.1\n"))
    }

    func testTheLinkCarriesTheDraftToTheAddress() throws {
        let draft = Feedback.draft(version: "0.1", build: "1", model: "iPhone15,4", system: "27.2.1", problems: [])
        let url = try XCTUnwrap(Feedback.link(draft))
        let components = try XCTUnwrap(URLComponents(url: url, resolvingAgainstBaseURL: false))
        XCTAssertEqual(components.scheme, "mailto")
        XCTAssertEqual(components.path, Feedback.address)
        let body = components.queryItems?.first { $0.name == "body" }?.value
        XCTAssertEqual(body?.replacingOccurrences(of: "\r\n", with: "\n"), draft.body)
        XCTAssertTrue(url.absoluteString.contains("body=%0D%0A%0D%0A---%0D%0AApp:%20"), url.absoluteString)
        XCTAssertEqual(components.queryItems?.first { $0.name == "subject" }?.value, draft.subject)
    }

    func testEveryLicenceTextShips() {
        for license in [OpenSourceLibrary.License.apache2, .mit, .ofl] {
            let url = Bundle.main.url(forResource: license.resource, withExtension: "txt")
            let text = url.flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? ""
            XCTAssertGreaterThan(text.count, 500, license.rawValue)
        }
    }

    func testALicenseReflowsItsWrappedLinesAndKeepsItsParagraphs() {
        let text = "PREAMBLE\nThe goals of the\nproject are these.\n\n   Second\n   paragraph.\n"
        XCTAssertEqual(
            LicenseReflow.reflow(text),
            "PREAMBLE\nThe goals of the project are these.\n\nSecond paragraph."
        )
    }

    func testCentredTitleLinesAndRulersKeepTheirOwnLines() {
        let title = "                              Apache License\n                        Version 2.0, January 2004"
        XCTAssertEqual(LicenseReflow.reflow(title), "Apache License\nVersion 2.0, January 2004")
        XCTAssertEqual(LicenseReflow.reflow("Text above\n-----\nText below"), "Text above\n-----\nText below")
    }
}
