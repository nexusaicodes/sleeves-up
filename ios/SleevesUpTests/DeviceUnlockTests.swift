import LocalAuthentication
import XCTest
@testable import SleevesUp

/// What an unlock that was not given is taken for: the user's own Cancel says nothing, all else failed.
final class DeviceUnlockTests: XCTestCase {

    func testOnlyTheUsersOwnCancelIsACancel() {
        XCTAssertEqual(DeviceUnlock.answer(for: LAError(.userCancel)), .cancelled)
        for code in [LAError.authenticationFailed, .biometryLockout, .passcodeNotSet, .systemCancel, .notInteractive] {
            XCTAssertEqual(DeviceUnlock.answer(for: LAError(code)), .failed, "\(code.rawValue)")
        }
        XCTAssertEqual(DeviceUnlock.answer(for: CocoaError(.featureUnsupported)), .failed)
    }
}
