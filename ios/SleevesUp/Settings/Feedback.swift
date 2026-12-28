import Foundation
import UIKit

/// The feedback email: a draft the user reads before sending, never a request the app makes. The
/// subject and footer stay English, as on Android, since they are read by the developer.
enum Feedback {

    static let address = "saksham@nexusai.world"

    struct Draft: Equatable {
        let subject: String
        let body: String
    }

    /// `problems` are the failures this device recorded lately, a line each; with none, the footer says
    /// nothing of them.
    static func draft(version: String, build: String, model: String, system: String, problems: [String]) -> Draft {
        Draft(
            subject: "Sleeves Up feedback (\(version))",
            // Leading blank lines put the cursor above the footer.
            body: "\n\n---\n"
                + "App: Sleeves Up \(version) (\(build))\n"
                + "Device: \(model)\n"
                + "iOS: \(system)\n"
                + (problems.isEmpty ? "" : "Recent problems:\n" + problems.map { $0 + "\n" }.joined())
        )
    }

    /// The `mailto:` link for this build on this device, as every Send feedback opens it.
    @MainActor static func thisDeviceLink() -> URL? {
        link(draft(
            version: AppBuild.version, build: AppBuild.build,
            model: AppBuild.model, system: UIDevice.current.systemVersion, problems: FailureStore.shared.recent()
        ))
    }

    /// The `mailto:` link (RFC 6068) opening the draft in a mail app, a line break in it `%0D%0A` as the
    /// standard asks.
    static func link(_ draft: Draft) -> URL? {
        var components = URLComponents()
        components.scheme = "mailto"
        components.path = address
        components.queryItems = [
            URLQueryItem(name: "subject", value: draft.subject),
            URLQueryItem(name: "body", value: draft.body.replacingOccurrences(of: "\n", with: "\r\n")),
        ]
        return components.url
    }
}

/// This build and device, as the feedback footer and About state them.
enum AppBuild {
    static var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    }
    static var build: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "" }

    /// The hardware model identifier ("iPhone15,4"), which names the exact device.
    static var model: String {
        var info = utsname()
        uname(&info)
        return withUnsafeBytes(of: &info.machine) { bytes in
            String(bytes: bytes.prefix { $0 != 0 }, encoding: .utf8) ?? ""
        }
    }
}
