import Foundation

/// One request to the sync server, as `SyncAPI` builds it.
struct SyncRequest: Sendable {
    let method: String
    var url: String
    var body: Data?
    var contentType: String?
    var token: String?
    var ifMatch: String?
}

/// Why no usable answer came.
enum NoAnswer: Equatable, Sendable {
    /// No network, or the server's name did not resolve.
    case offline
    case timeout
    /// The server failed, or answered with something unreadable.
    case server
}

enum SyncReply: Sendable {
    /// Any status, with lowercase header names.
    case answered(status: Int, headers: [String: String], body: Data)
    case noAnswer(NoAnswer)
}

/// The one door to the network, as Android's `SyncTransport`; tests put a server of their own behind it.
protocol SyncTransport: Sendable {
    func exchange(_ request: SyncRequest) async -> SyncReply
}

/// The transport over `URLSession`, as Android's `HttpSyncTransport`: nothing cached and no cookie kept, no
/// redirect followed by itself (`SyncAPI` follows a 308 by hand, keeping the new link), and a body past
/// 64 MiB refused.
struct HTTPSyncTransport: SyncTransport {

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

    func exchange(_ request: SyncRequest) async -> SyncReply {
        guard let url = URL(string: request.url), url.scheme == "https" else { return .noAnswer(.offline) }
        var http = URLRequest(url: url)
        http.httpMethod = request.method
        http.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        http.setValue(language(), forHTTPHeaderField: "Accept-Language")
        http.setValue("application/hal+json, application/problem+json, */*", forHTTPHeaderField: "Accept")
        if let token = request.token { http.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let ifMatch = request.ifMatch { http.setValue(ifMatch, forHTTPHeaderField: "If-Match") }
        if let body = request.body {
            http.setValue(request.contentType ?? "application/json", forHTTPHeaderField: "Content-Type")
            http.httpBody = body
        }
        do {
            let (data, response) = try await session.data(for: http, delegate: NoRedirects())
            guard let answer = response as? HTTPURLResponse, data.count <= Self.maxBodyBytes else {
                return .noAnswer(.server)
            }
            var headers: [String: String] = [:]
            for (name, value) in answer.allHeaderFields {
                if let name = name as? String, let value = value as? String { headers[name.lowercased()] = value }
            }
            return .answered(status: answer.statusCode, headers: headers, body: data)
        } catch {
            return .noAnswer((error as? URLError)?.code == .timedOut ? .timeout : .offline)
        }
    }

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(
            _ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest
        ) async -> URLRequest? { nil }
    }
}
