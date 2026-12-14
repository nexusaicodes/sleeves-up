import XCTest
@testable import SleevesUp

/// The record's encryption, and that it is Android's: a batch sealed there opens here.
final class RecordCipherTests: XCTestCase {

    private let key = Data((0..<32).map { UInt8($0) })

    func testASealedRecordOpensUnderItsKeyAndNoOther() throws {
        let sealed = try RecordCipher.seal(Data("record".utf8), key: key)
        XCTAssertEqual(RecordCipher.open(sealed, key: key), Data("record".utf8))
        XCTAssertNil(RecordCipher.open(sealed, key: RecordCipher.newKey()))
    }

    func testATamperedOrTruncatedBatchDoesNotOpen() throws {
        var sealed = try RecordCipher.seal(Data("record".utf8), key: key)
        sealed[sealed.count - 1] &+= 1
        XCTAssertNil(RecordCipher.open(sealed, key: key))
        XCTAssertNil(RecordCipher.open(Data(count: 5), key: key))
    }

    /// Sealed by Android's `RecordCipher` (javax.crypto) under key bytes 0…31.
    func testABatchSealedOnAndroidOpensHere() throws {
        let sealed = try XCTUnwrap(Data(base64Encoded: "C8GFpi2JqEgvTDad79L2BAV252kk7cxbsyAfy7ENCPSZTcVgvdSFb9lOtrbu"))
        XCTAssertEqual(RecordCipher.open(sealed, key: key).map { String(decoding: $0, as: UTF8.self) }, "sealed on Android")
    }

    func testTheRecoveryKeyIsTheSharedOneBothWays() {
        let shown = RecordCipher.recoveryKey(of: key)
        XCTAssertEqual(shown, "000G-40R4-0M30-E209-185G-R38E-1W81-24GK-2GAH-C5RR-34D1-P70X-3RFG")
        XCTAssertEqual(RecordCipher.key(ofRecovery: shown.lowercased()), key)
        XCTAssertNil(RecordCipher.key(ofRecovery: "ABCD-EFGH"))
    }
}
