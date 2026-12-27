import Foundation
import Shared
import zlib

/// A snapshot's encoding: gzip, both ways, off the main actor.
enum Gzip {

    private static let chunk = 256 * 1024
    /// zlib's window size with its flag for a gzip header.
    private static let gzipWindow: Int32 = 15 + 16

    nonisolated static func pack(_ data: Data) async -> Data? {
        var stream = z_stream()
        guard deflateInit2_(
            &stream, Z_DEFAULT_COMPRESSION, Z_DEFLATED, gzipWindow, 8, Z_DEFAULT_STRATEGY, ZLIB_VERSION,
            Int32(MemoryLayout<z_stream>.size)
        ) == Z_OK else { return nil }
        defer { deflateEnd(&stream) }
        return run(&stream, over: data, limit: .max) { deflate($0, Z_FINISH) }
    }

    /// Nil when `data` is not one whole gzip member, or unpacks past `limit` bytes.
    nonisolated static func unpack(_ data: Data, limit: Int) async -> Data? {
        var stream = z_stream()
        guard inflateInit2_(&stream, gzipWindow, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size)) == Z_OK
        else { return nil }
        defer { inflateEnd(&stream) }
        return run(&stream, over: data, limit: limit) { inflate($0, Z_NO_FLUSH) }
    }

    private nonisolated static func run(
        _ stream: inout z_stream, over data: Data, limit: Int, _ step: (UnsafeMutablePointer<z_stream>) -> Int32
    ) -> Data? {
        var input = [UInt8](data)
        var output = [UInt8](repeating: 0, count: chunk)
        var result = Data()
        return input.withUnsafeMutableBufferPointer { source in
            stream.next_in = source.baseAddress
            stream.avail_in = uInt(source.count)
            while true {
                let status = output.withUnsafeMutableBufferPointer { buffer in
                    stream.next_out = buffer.baseAddress
                    stream.avail_out = uInt(buffer.count)
                    return step(&stream)
                }
                guard status == Z_OK || status == Z_STREAM_END else { return nil }
                result.append(contentsOf: output[0..<(chunk - Int(stream.avail_out))])
                if result.count > limit { return nil }
                if status == Z_STREAM_END { return result }
            }
        }
    }
}

/// The shared `SnapshotCompressor`, by `Gzip`.
final class GzipCompressor: SnapshotCompressor {
    func pack(bytes: KotlinByteArray) async throws -> KotlinByteArray? {
        await Gzip.pack(bytes.toNSData()).map { BytesKt.bytesOf(data: $0) }
    }

    func unpack(bytes: KotlinByteArray, limit: Int32) async throws -> KotlinByteArray? {
        await Gzip.unpack(bytes.toNSData(), limit: Int(limit)).map { BytesKt.bytesOf(data: $0) }
    }
}
