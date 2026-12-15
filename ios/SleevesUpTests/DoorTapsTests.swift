import XCTest
@testable import SleevesUp

/// The Control Center control's tap reaches the app's routing whether it lands before the app
/// delegate connects (a cold launch) or after.
@MainActor
final class DoorTapsTests: XCTestCase {

    func testATapAfterLaunchIsDeliveredAtOnce() {
        defer { DoorTaps.receive = nil }
        var delivered = 0
        DoorTaps.receive = { delivered += 1 }
        DoorTaps.tapped()
        XCTAssertEqual(delivered, 1)
    }

    func testATapBeforeLaunchWaitsAndIsDeliveredOnce() {
        defer { DoorTaps.receive = nil }
        DoorTaps.tapped()
        var delivered = 0
        DoorTaps.receive = { delivered += 1 }
        XCTAssertEqual(delivered, 1)
        // Connecting again delivers nothing more: the waiting tap was handed over.
        DoorTaps.receive = { delivered += 1 }
        XCTAssertEqual(delivered, 1)
    }
}
