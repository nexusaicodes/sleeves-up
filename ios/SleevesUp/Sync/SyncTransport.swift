import Foundation
import Shared

/// Sync's requests over `URLSession`, as Android's `HttpSyncTransport`: nothing cached and no cookie kept, no
/// redirect followed by itself (`SyncApi` follows a 308 by hand, keeping the new link), and a body past
/// 64 MiB refused. Shared code calls it, and hears back, on the main actor.
@MainActor
final class HTTPSyncTransport: @preconcurrency RequestSender {

    private static let timeout: TimeInterval = 20
    private static let maxBodyBytes = 64 * 1024 * 1024

    private let session: URLSession
    private let userAgent: String
    private let language: @Sendable () -> String

    init(build: String, language: @escaping @Sendable () -> String) {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.urlCache = nil
        configuration.httpCookieStorage = nil
        configuration.timeoutIntervalForRequest = Self.timeout
        session = URLSession(configuration: configuration)
        userAgent = "SleevesUp-iOS/\(build)"
        self.language = language
    }

    func send(request: SyncRequest, onReply: @escaping (SyncReply) -> Void) -> any SyncCancel {
        SendingTask { onReply(await self.exchange(request)) }
    }

    private func exchange(_ request: SyncRequest) async -> SyncReply {
        guard let url = URL(string: request.url), url.scheme == "https"
        else { return SyncReply.Unanswered(why: .offline) }
        var http = URLRequest(url: url)
        http.httpMethod = request.method
        http.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        http.setValue(language(), forHTTPHeaderField: "Accept-Language")
        http.setValue("application/hal+json, application/problem+json, */*", forHTTPHeaderField: "Accept")
        if let token = request.token { http.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let ifMatch = request.ifMatch { http.setValue(ifMatch, forHTTPHeaderField: "If-Match") }
        if let body = request.body {
            http.setValue(request.contentType ?? "application/json", forHTTPHeaderField: "Content-Type")
            http.httpBody = body.toNSData()
        }
        do {
            let (data, response) = try await session.data(for: http, delegate: NoRedirects())
            guard let answer = response as? HTTPURLResponse, data.count <= Self.maxBodyBytes else {
                return SyncReply.Unanswered(why: .server)
            }
            var headers: [String: String] = [:]
            for (name, value) in answer.allHeaderFields {
                if let name = name as? String, let value = value as? String { headers[name.lowercased()] = value }
            }
            return SyncReply.Answered(
                status: Int32(answer.statusCode), headers: headers, body: BytesKt.bytesOf(data: data)
            )
        } catch {
            return SyncReply.Unanswered(why: (error as? URLError)?.code == .timedOut ? .timeout : .offline)
        }
    }

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(
            _ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest
        ) async -> URLRequest? { nil }
    }
}

/// A request under way, on the main actor; cancelling it cancels its `URLSession` task.
final class SendingTask: SyncCancel {
    private let task: Task<Void, Never>

    init(_ work: @escaping @MainActor () async -> Void) { task = Task { await work() } }

    func cancel() { task.cancel() }
}
