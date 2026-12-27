import XCTest
@testable import SleevesUp

/// A snapshot's gzip, which the server and the other app read.
final class GzipTests: XCTestCase {

    func testARecordPacksAndUnpacks() async {
        let text = Data(String(repeating: "one session, ", count: 100_000).utf8)
        let packed = await Gzip.pack(text)
        XCTAssertEqual(packed?.prefix(2), Data([0x1f, 0x8b]))
        let unpacked = await Gzip.unpack(packed ?? Data(), limit: text.count)
        XCTAssertEqual(unpacked, text)
        let past = await Gzip.unpack(packed ?? Data(), limit: 1000)
        XCTAssertNil(past)
        let broken = await Gzip.unpack(Data("not gzip".utf8), limit: 1000)
        XCTAssertNil(broken)
        let cut = await Gzip.unpack((packed ?? Data()).dropLast(20), limit: text.count)
        XCTAssertNil(cut)
    }
}
